// SPDX-License-Identifier: MIT
package org.ncaanext.textures

/**
 * One verified texture entry from the official GitHub tree. Sizes and blob IDs
 * always come from the live Git data, never a bundled snapshot, so new releases
 * with different files and sizes work without changing this app.
 */
data class TextureEntry(val path: String, val blob: String, val bytes: Long)

class TextureManifest(val revision: String, val entries: List<TextureEntry>) {
    val byPath = entries.associateBy { it.path }
    val bytes = entries.sumOf { it.bytes }

    init {
        require(revision.matches(Regex("[0-9a-f]{40}")))
        require(entries.isNotEmpty())
        require(entries.size <= 200_000)
        val seen = HashSet<String>()
        for (entry in entries) {
            require(TextureManifest.validPath(entry.path)) { "Unsafe texture path: ${entry.path}" }
            require(entry.blob.matches(Regex("[0-9a-f]{40}"))) { "Invalid blob ID: ${entry.path}" }
            require(entry.bytes in 1..(128L * 1024 * 1024)) { "Invalid texture size: ${entry.path}" }
            require(seen.add(TextureManifest.key(entry.path))) { "Duplicate texture path: ${entry.path}" }
        }
    }

    companion object {
        /** Same protected-path policy as the NCAA NEXT Android installer. */
        fun validPath(path: String): Boolean = path.isNotEmpty() &&
            path.none { it in "\\:\u0000\t\r\n" } &&
            !path.split('/').any { it.isEmpty() || it == "." || it == ".." || it.startsWith(".") || it.equals("user-customs", true) } &&
            TextureManifest.isTextureFile(path) &&
            path.none { it.code < 32 || it.code == 127 } &&
            TextureManifest.normalize(path) == path

        /** Git blob identity: SHA-1 of "blob <size>\u0000" plus the content. */
        fun blobHash(file: java.io.File): String {
            val digest = java.security.MessageDigest.getInstance("SHA-1")
            digest.update("blob ${file.length()}\u0000".toByteArray())
            file.inputStream().buffered(256 * 1024).use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return hex(digest.digest())
        }

        fun hex(bytes: ByteArray): String {
            val digits = "0123456789abcdef"
            val text = StringBuilder(bytes.size * 2)
            for (byte in bytes) {
                text.append(digits[(byte.toInt() shr 4) and 15])
                text.append(digits[byte.toInt() and 15])
            }
            return text.toString()
        }

        fun normalize(path: String): String = java.text.Normalizer.normalize(path, java.text.Normalizer.Form.NFC)

        /** Collisions differing only by Unicode normalization or case are rejected. */
        fun key(path: String): String = normalize(path).lowercase()

        fun isTextureFile(path: String): Boolean = when (path.substringAfterLast('/').substringBeforeLast(';').substringAfterLast('.').lowercase()) {
            "png", "dds", "astc", "ktx", "tga", "jpg", "jpeg" -> true
            else -> false
        }

        fun fileUrl(revision: String, entry: TextureEntry): String {
            val path = "${GitHubRelease.DESTINATION}/${entry.path}".split('/').joinToString("/") { part ->
                java.net.URLEncoder.encode(part, "UTF-8").replace("+", "%20")
            }
            return "https://raw.githubusercontent.com/ncaanext/ncaa-next-27/$revision/$path"
        }
    }
}

