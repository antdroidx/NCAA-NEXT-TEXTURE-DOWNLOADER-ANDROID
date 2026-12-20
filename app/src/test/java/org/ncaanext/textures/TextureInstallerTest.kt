// SPDX-License-Identifier: MIT
package org.ncaanext.textures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextureInstallerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun installer() = TextureInstaller({ }, { false })

    @Test
    fun `new root treats every entry as addition`() {
        val manifest = TextureManifest("0123456789abcdef0123456789abcdef01234567", listOf(
            TextureEntry("teams/alpha.png", "0123456789abcdef0123456789abcdef01234567", 12L),
            TextureEntry("teams/omega.dds", "abcdef0123456789abcdef0123456789abcdef01", 20L)))
        val plan = installer().plan(folder.root, manifest)
        assertEquals(2, plan.additions.size)
        assertEquals(0, plan.conflicts.size)
        assertEquals(0, plan.identical)
        assertEquals(manifest.bytes + TextureInstaller.SPACE_MARGIN, plan.needed(false))
    }

    @Test
    fun `plan separates identical missing and conflicting files`() {
        val root = folder.newFolder("data")
        val destination = java.io.File(root, TextureInstaller.DESTINATION)
        assertTrue(java.io.File(destination, "teams").mkdirs())
        java.io.File(destination, "teams/keep.png").writeBytes("keep".toByteArray())
        java.io.File(destination, "teams/change.png").writeBytes("old".toByteArray())
        val manifest = TextureManifest("0123456789abcdef0123456789abcdef01234567", listOf(
            TextureEntry("teams/keep.png", TextureManifest.blobHash(java.io.File(destination, "teams/keep.png")), 4L),
            TextureEntry("teams/change.png", "0123456789abcdef0123456789abcdef01234567", 4L),
            TextureEntry("teams/new.png", "1234567890123456789012345678901234567890", 7L)))
        val plan = installer().plan(root, manifest)
        assertEquals(1, plan.additions.size)
        assertEquals(1, plan.conflicts.size)
        assertEquals(1, plan.identical)
    }

    @Test
    fun `recover reports folders without touching unrelated files`() {
        val root = folder.newFolder("data2")
        val message = installer().recover(root)
        assertTrue(message.contains("No texture installation history"))
    }
}
