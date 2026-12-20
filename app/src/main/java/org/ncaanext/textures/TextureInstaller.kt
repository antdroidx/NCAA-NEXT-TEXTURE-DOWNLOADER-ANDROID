// SPDX-License-Identifier: MIT
package org.ncaanext.textures

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Stages verified texture bytes under the chosen root, then commits them into
 * the NEXT replacements folder. Existing files are never overwritten silently:
 * differing local files require the explicit replace choice and move to a
 * retained backup first. Failures during the copy phase touch nothing live, and
 * an interrupted commit restores the previous files on Recover.
 */
class TextureInstaller(private val progress: (Progress) -> Unit, private val cancelled: () -> Boolean) {
    data class Progress(val phase: String, val done: Long = 0, val total: Long = 0, val detail: String = "")

    data class Plan(val root: File, val manifest: TextureManifest, val additions: List<TextureEntry>, val conflicts: List<TextureEntry>, val identical: Int) {
        val changes: List<TextureEntry> get() = additions + conflicts
        fun selected(replace: Boolean): List<TextureEntry> = if (replace) additions + conflicts else additions
        fun needed(replace: Boolean): Long = selected(replace).sumOf { it.bytes } + SPACE_MARGIN
    }

    data class Result(val added: Int, val replaced: Int, val preserved: Int, val backupKept: Boolean)

    fun plan(root: File, manifest: TextureManifest): Plan {
        require(root.isDirectory && root.canRead()) { "The selected storage folder is unavailable." }
        val replacements = File(root, DESTINATION)
        if (!replacements.exists()) {
            progress(Progress("Checking existing textures", 0, 0, "New installation"))
            return Plan(root.canonicalFile, manifest, manifest.entries, emptyList(), 0)
        }
        require(replacements.isDirectory) { "A file occupies the textures folder." }
        val additions = ArrayList<TextureEntry>()
        val conflicts = ArrayList<TextureEntry>()
        var identical = 0
        for ((index, entry) in manifest.entries.withIndex()) {
            if (cancelled()) throw InterruptedIOException()
            val target = File(replacements, entry.path)
            if (target.exists() && !target.isFile) throw IOException("A folder occupies texture path: ${entry.path}")
            when (val blob = if (target.isFile) TextureManifest.blobHash(target) else null) {
                entry.blob -> identical++
                null -> additions += entry
                else -> conflicts += entry
            }
            if (index % 32 == 0 || index == manifest.entries.lastIndex) {
                progress(Progress("Checking existing textures", (index + 1).toLong(), manifest.entries.size.toLong(), entry.path))
            }
        }
        return Plan(root.canonicalFile, manifest, additions, conflicts, identical)
    }

    fun install(plan: Plan, replace: Boolean): Result {
        val selected = plan.selected(replace)
        require(selected.isNotEmpty()) { "Nothing to download with this choice." }
        require(plan.root.usableSpace >= plan.needed(replace)) { "Not enough free space for staging and the safety margin." }
        val metadata = File(plan.root, METADATA)
        check(metadata.isDirectory || metadata.mkdirs()) { "Cannot create installer metadata folder." }
        val job = File(metadata, "job-${UUID.randomUUID()}")
        check(job.mkdirs()) { "Cannot create installation staging folder." }
        val stage = File(job, "staged")
        check(stage.mkdir())
        val journal = File(job, "operations.tsv")
        try {
            downloadSelected(plan.manifest, selected, stage)
            journal.writeText(selected.joinToString("\n") { "${it.blob}\t${it.path}" })
            val result = commit(plan.root, selected, stage, keepBackups = replace && plan.conflicts.isNotEmpty())
            if (result.backupKept) {
                val state = Properties()
                state.setProperty("added", result.added.toString())
                state.setProperty("replaced", result.replaced.toString())
                state.setProperty("phase", "complete")
                val output = java.io.StringWriter()
                state.store(output, "NCAA NEXT texture installer")
                File(job, "state.properties").writeText(output.toString())
                File(job, "staged").deleteRecursively()
            } else {
                job.deleteRecursively()
            }
            return result
        } catch (error: Exception) {
            if (journal.isFile && journal.readText().isNotBlank()) {
                // The commit may have partially run; keep the journal for Recover.
                File(job, "interrupted").createNewFile()
                throw IOException("Installation stopped before finishing. Use Recover before trying again. (${error.message})", error)
            }
            job.deleteRecursively()
            throw error
        }
    }

    private fun downloadSelected(manifest: TextureManifest, selected: List<TextureEntry>, stage: File) {
        val wanted = selected.associateBy { it.path }
        val seen = HashSet<String>()
        var ignored = 0L
        val buffer = ByteArray(256 * 1024)
        val url = "https://codeload.github.com/${GitHubRelease.REPO}/zip/${manifest.revision}"
        progress(Progress("Downloading Source ZIP", 0, 0))
        GitHubRelease.openDownload(url).inputStream.use { source ->
            ZipInputStream(BufferedInputStream(source, 256 * 1024)).use { zip ->
                while (true) {
                    if (cancelled()) throw InterruptedIOException()
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    require(name.none { it in "\\:\u0000\t\r\n" } && !name.startsWith('/') &&
                        name.split('/').none { it == ".." || it == "." }) { "Unsafe archive path: $name" }
                    val relative = name.substringAfter("/${GitHubRelease.DESTINATION}/", "")
                    val expected = if (relative.isNotEmpty()) wanted[relative] else null
                    if (relative.isNotEmpty() && TextureManifest.validPath(relative)) {
                        require(expected != null) { "Archive texture is not part of the selected release: $relative" }
                    }
                    if (expected != null) require(seen.add(expected.path)) { "Duplicate archive texture: ${expected.path}" }
                    val limit = expected?.bytes ?: NON_TEXTURE_LIMIT
                    if (entry.size >= 0) require(entry.size <= limit) { "Archive entry exceeds expected size: $name" }
                    val digest = expected?.let {
                        MessageDigest.getInstance("SHA-1").apply { update("blob ${it.bytes}\u0000".toByteArray()) }
                    }
                    val output: FileOutputStream? = if (expected == null) null else run {
                        val target: File = File(stage, expected.path)
                        check(target.parentFile.mkdirs() || target.parentFile.isDirectory)
                        FileOutputStream(target)
                    }
                    var size = 0L
                    output?.use { stream ->
                        while (true) {
                            if (cancelled()) throw InterruptedIOException()
                            val read = zip.read(buffer)
                            if (read < 0) break
                            size += read
                            require(size <= limit) { "Archive entry exceeds expected size: ${expected?.path}" }
                            if (expected == null) {
                                ignored += read
                                require(ignored <= IGNORED_LIMIT) { "Source ZIP carries too much non-texture content." }
                            }
                            digest?.update(buffer, 0, read)
                            stream.write(buffer, 0, read)
                        }
                    }
                    if (output == null) {
                        while (true) {
                            if (cancelled()) throw InterruptedIOException()
                            val read = zip.read(buffer)
                            if (read < 0) break
                            ignored += read
                            require(ignored <= IGNORED_LIMIT) { "Source ZIP carries too much non-texture content." }
                        }
                    }
                    zip.closeEntry()
                    if (expected != null) {
                        require(size == expected.bytes && TextureManifest.hex(digest!!.digest()) == expected.blob) {
                            "Texture integrity check failed: ${expected.path}"
                        }
                        if (seen.size % 32 == 0 || seen.size == manifest.entries.size) {
                            progress(Progress("Verifying Source ZIP", seen.size.toLong(), manifest.entries.size.toLong(), expected.path))
                        }
                    }
                }
            }
        }
        require(seen.size == manifest.entries.size) {
            "Incomplete Source ZIP: verified ${seen.size} of ${manifest.entries.size} textures."
        }
    }

    private fun commit(root: File, selected: List<TextureEntry>, stage: File, keepBackups: Boolean): Result {
        progress(Progress("Installing textures", 0, selected.size.toLong(), "Cancellation is disabled while changes commit"))
        val backup = File(stage.parentFile, "backup")
        var added = 0
        var replaced = 0
        var preserved = 0
        for ((index, entry) in selected.withIndex()) {
            val target = File(root, "${DESTINATION}/${entry.path}")
            val staged = File(stage, entry.path)
            require(staged.isFile) { "Staged texture is missing: ${entry.path}" }
            if (target.exists()) {
                require(target.isFile) { "A folder appeared at texture path: ${entry.path}" }
                val current = TextureManifest.blobHash(target)
                if (current == entry.blob) { preserved++; continue } // Updated since review; keep it.
                require(keepBackups) { "Conflicting texture changed after review: ${entry.path}" }
                val backupTarget = File(backup, entry.path)
                check(backupTarget.parentFile.mkdirs() || backupTarget.parentFile.isDirectory)
                check(target.renameTo(backupTarget)) { "Could not back up: ${entry.path}" }
                check(staged.renameTo(target)) { "Could not install: ${entry.path}" }
                replaced++
            } else {
                check(target.parentFile.mkdirs() || target.parentFile.isDirectory)
                check(staged.renameTo(target)) { "Could not install: ${entry.path}" }
                added++
            }
            if (index % 32 == 0 || index == selected.lastIndex) {
                progress(Progress("Installing textures", (index + 1).toLong(), selected.size.toLong(), entry.path))
            }
        }
        return Result(added, replaced, preserved, keepBackups)
    }

    /**
     * Reverse-rollbacks an interrupted commit, newest row first, then discards
     * the job. Files the user or other apps changed meanwhile are left untouched
     * and reported.
     */
    fun recover(root: File): String {
        val metadata = File(root, METADATA)
        if (!metadata.isDirectory) return "No texture installation history on this folder."
        val jobs = metadata.listFiles().orEmpty()
            .filter { it.isDirectory && it.name.matches(Regex("job-[0-9a-f-]{36}")) }
        var recovered = 0
        var retained = 0
        for (job in jobs) {
            val interruptMark = File(job, "interrupted")
            val journal = File(job, "operations.tsv")
            if (!interruptMark.isFile) {
                if (!journal.isFile || journal.readText().isBlank()) { job.deleteRecursively(); continue }
                retained++; continue // Completed install with retained backups.
            }
            val rows = journal.readLines().filter { it.isNotBlank() }
                .map { line -> line.split('\t', limit = 2) }
                .filter { it.size == 2 && it[0].matches(Regex("[0-9a-f]{40}")) && TextureManifest.validPath(it[1]) }
            for (row in rows.asReversed()) {
                val (blob, path) = row
                val target = File(root, "${DESTINATION}/$path")
                val backup = File(File(job, "backup"), path)
                if (backup.isFile) {
                    if (target.isFile) check(target.delete()) { "Could not restore: $path" }
                    check(backup.renameTo(target)) { "Could not restore: $path" }
                } else if (!File(job, "staged").exists() || !File(File(job, "staged"), path).exists()) {
                    // Commit reached this row: remove the installed copy unless it changed on disk.
                    if (target.isFile) {
                        val current = runCatching { TextureManifest.blobHash(target) }
                        if (current.getOrNull() == blob) check(target.delete()) { "Could not remove: $path" }
                    }
                }
            }
            job.deleteRecursively()
            recovered++
        }
        return "Recovery complete: $recovered interrupted jobs rolled back, $retained completed installs with backups retained."
    }

    companion object {
        const val DESTINATION = "textures/SLUS-21214/replacements"
        const val METADATA = ".ncaa-next-textures"
        const val SPACE_MARGIN = 512L * 1024 * 1024
        private const val NON_TEXTURE_LIMIT = 64L * 1024 * 1024
        private const val IGNORED_LIMIT = 512L * 1024 * 1024
    }
}




