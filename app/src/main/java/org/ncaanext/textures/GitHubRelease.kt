// SPDX-License-Identifier: MIT
package org.ncaanext.textures

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the official NCAA NEXT 27 texture inventory straight from GitHub for a
 * chosen release tag. Nothing is pinned by archive size: the release listing and
 * per-file Git blob IDs are authoritative, so future releases with different
 * file counts and sizes keep working without an app update.
 */
object GitHubRelease {
    const val REPO = "ncaanext/ncaa-next-27"
    const val DESTINATION = "textures/SLUS-21214/replacements"
    private const val API = "https://api.github.com/repos/$REPO"
    private const val USER_AGENT = "NCAA-NEXT-Texture-Downloader-Android"
    private const val MAX_ENTRIES = 200_000
    private const val MAX_DEPTH = 24

    /** Cached by tag so one review can cover later download attempts. */
    private val manifests = HashMap<String, TextureManifest>()

    @Synchronized
    fun manifest(tag: String): TextureManifest = manifests.getOrPut(tag) {
        val commit = resolve(tag)
        TextureManifest(commit, entries(commit))
    }

    @Synchronized
    fun forget(tag: String) { manifests.remove(tag) }

    /** Texture release tags, newest first. */
    fun list(limit: Int = 10): List<String> {
        val releases = get("$API/releases?per_page=$limit")
        val array = JSONArray(releases)
        val tags = (0 until array.length()).map { array.getJSONObject(it).optString("tag_name") }
            .filter { it.matches(Regex("v[0-9]+\\.[0-9]+.*")) }
        require(tags.isNotEmpty()) { "No published releases found for $REPO." }
        return tags
    }

    /**
     * "latest" resolves through the releases listing; an explicit tag resolves
     * directly. Both return an immutable commit SHA that binds every download.
     */
    fun resolve(choice: String): String = when (choice) {
        "latest" -> commitOf(list().first())
        else -> commitOf(choice)
    }

    /** The immutable commit a release tag points to; downloads bind to this revision. */
    private fun commitOf(tag: String): String {
        require(tag.matches(Regex("v[0-9]+\\.[0-9]+.*"))) { "Unsupported release tag: $tag" }
        val json = get("$API/commits/$tag")
        val sha = JSONObject(json).optString("sha")
        require(sha.matches(Regex("[0-9a-f]{40}"))) { "Could not resolve release tag: $tag" }
        return sha
    }

    private fun entries(revision: String): List<TextureEntry> {
        var sha = revision
        for (part in DESTINATION.split('/')) {
            val level = tree(sha, false)
            var found: String? = null
            for (row in rows(level)) {
                if (row.optString("path") == part && row.optString("type") == "tree") { found = row.optString("sha"); break }
            }
            sha = found ?: error("Release $revision is missing the official textures folder: $part")
        }
        val collected = ArrayList<TextureEntry>()
        collect(sha, "", collected, 0)
        require(collected.isNotEmpty()) { "No texture files found in the selected release." }
        return collected.sortedBy { it.path }
    }

    /**
     * GitHub truncates large recursive tree responses, so results are never
     * trusted blindly: an untruncated response is flattened directly, and a
     * truncated one is re-walked one directory at a time until every leaf is a
     * non-truncated listing. This mirrors the NCAA NEXT Android installer.
     */
    private fun collect(sha: String, prefix: String, out: ArrayList<TextureEntry>, depth: Int) {
        require(depth <= MAX_DEPTH) { "Texture folders are nested too deeply." }
        val recursive = tree(sha, true)
        if (!recursive.optBoolean("truncated")) {
            for (row in rows(recursive)) {
                if (row.optString("type") != "blob") continue
                add(prefix + row.optString("path"), row.optString("sha"), row.optLong("size", -1L), out)
            }
            return
        }
        val directory = tree(sha, false)
        require(!directory.optBoolean("truncated")) { "Incomplete GitHub directory listing. Retry later." }
        for (row in rows(directory)) {
            val name = row.optString("path")
            val type = row.optString("type")
            val child = "$prefix$name"
            when (type) {
                "tree" -> walkFolder(row.optString("sha"), "$child/", out, depth + 1)
                "blob" -> {
                    val size = row.optLong("size", -1L)
                    if (size >= 0) add(child, row.optString("sha"), size, out)
                    else add(child, row.optString("sha"), blobSize(row.optString("sha"), child), out)
                }
                else -> error("Unsupported texture repository entry: $child")
            }
        }
    }

    /** One directory at a time; no recursive trust required for correctness. */
    private fun walkFolder(sha: String, prefix: String, out: ArrayList<TextureEntry>, depth: Int) {
        require(depth <= MAX_DEPTH) { "Texture folders are nested too deeply." }
        val directory = tree(sha, false)
        require(!directory.optBoolean("truncated")) { "Incomplete GitHub directory listing. Retry later." }
        for (row in rows(directory)) {
            val name = row.optString("path")
            val type = row.optString("type")
            val child = "$prefix$name"
            when (type) {
                "tree" -> walkFolder(row.optString("sha"), "$child/", out, depth + 1)
                "blob" -> add(child, row.optString("sha"), row.optLong("size", -1L), out)
                else -> error("Unsupported texture repository entry: $child")
            }
        }
    }

    private fun add(path: String, blob: String, size: Long, out: ArrayList<TextureEntry>) {
        if (!TextureManifest.validPath(path)) return
        require(size > 0) { "GitHub did not report a size for $path" }
        require(out.size < MAX_ENTRIES) { "The texture release has too many files." }
        out += TextureEntry(path, blob, size)
    }

    private fun blobSize(sha: String, path: String): Long {
        val json = get("$API/git/blobs/$sha", limit = 1024 * 1024)
        val size = JSONObject(json).optLong("size", -1L)
        require(size > 0) { "GitHub did not report a size for $path" }
        return size
    }

    private fun rows(json: JSONObject): List<JSONObject> {
        val array = json.optJSONArray("tree") ?: error("GitHub returned an unreadable directory listing.")
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun tree(sha: String, recursive: Boolean = false): JSONObject {
        require(sha.matches(Regex("[0-9a-f]{40}"))) { "Invalid tree reference." }
        return JSONObject(get("$API/git/trees/$sha" + if (recursive) "?recursive=1" else "", limit = 128 * 1024 * 1024))
    }

    fun get(url: String, limit: Int = 32 * 1024 * 1024): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            when (connection.responseCode) {
                200 -> {}
                403 -> error("GitHub rate limit reached. Retry in a few minutes.")
                404 -> error("Not found on GitHub: ${url.substringAfterLast('/')}")
                else -> error("GitHub returned HTTP ${connection.responseCode}.")
            }
            val output = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= limit) { "GitHub response is too large." }
                    output.write(buffer, 0, count)
                }
            }
            return output.toString("UTF-8")
        } finally {
            connection.disconnect()
        }
    }

    fun openDownload(url: String): HttpURLConnection {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", USER_AGENT)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) error("Download failed with HTTP $code.")
            return connection
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    }
}
