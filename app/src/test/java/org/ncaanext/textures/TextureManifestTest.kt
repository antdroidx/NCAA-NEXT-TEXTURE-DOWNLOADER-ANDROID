// SPDX-License-Identifier: MIT
package org.ncaanext.textures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextureManifestTest {
    @Test
    fun `accepts official texture paths and rejects protected or unsafe paths`() {
        assertTrue(TextureManifest.validPath("teams/michigan/helmet.png"))
        assertTrue(TextureManifest.validPath("LOGOS/CONF/BIG_TEN.PNG"))
        assertFalse(TextureManifest.validPath("user-customs/x.png"))
        assertFalse(TextureManifest.validPath(".hidden/a.png"))
        assertFalse(TextureManifest.validPath("../escape.png"))
        assertFalse(TextureManifest.validPath("teams/field.dds.txt"))
        assertFalse(TextureManifest.validPath("teams/marker.tga.txt"))
    }

    @Test
    fun `blob hash matches git blob identity`() {
        val file = kotlin.io.path.createTempFile("blob", ".bin").toFile()
        try {
            file.writeBytes("hello".toByteArray())
            assertEquals("b6fc4c620b67d95f953a5c1c1230aaab5db5a1b0", TextureManifest.blobHash(file))
        } finally {
            file.delete()
        }
    }

    @Test
    fun `manifest rejects duplicate paths and invalid entries`() {
        val entry = TextureEntry("a/valid.png", "0123456789abcdef0123456789abcdef01234567", 16L)
        val entries = listOf(entry, entry)
        try {
            TextureManifest("0123456789abcdef0123456789abcdef01234567", entries)
            throw AssertionError("duplicate accepted")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("Duplicate"))
        }
    }
}





