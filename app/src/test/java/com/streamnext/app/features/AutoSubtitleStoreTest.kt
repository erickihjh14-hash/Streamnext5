package com.streamnext.app.features

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Poda de la caché de subtítulos automáticos (plan de pulido final):
 * fuera los .srt/.vtt de más de 7 días y tope duro de 50 MB borrando los
 * más viejos primero.
 */
class AutoSubtitleStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun subtitlesDir(): File = File(temp.root, "auto_subtitles").apply { mkdirs() }

    @Test
    fun `pruneOld deletes subtitle files older than 7 days`() {
        val dir = subtitlesDir()
        val old = File(dir, "viejo.srt").apply { writeText("x") }
        val recent = File(dir, "reciente.srt").apply { writeText("x") }
        val eightDaysAgo = System.currentTimeMillis() - 8L * 24 * 60 * 60 * 1000
        assertTrue(old.setLastModified(eightDaysAgo))

        AutoSubtitleStore.pruneOld(temp.root)

        assertFalse(old.exists())
        assertTrue(recent.exists())
    }

    @Test
    fun `pruneOld enforces the 50 MB cap oldest first`() {
        val dir = subtitlesDir()
        val mb = 1024L * 1024L
        // 30 MB viejos + 30 MB nuevos: al superar 50 MB cae primero el viejo.
        val oldest = File(dir, "a.srt")
        val newest = File(dir, "b.srt")
        java.io.RandomAccessFile(oldest, "rw").use { it.setLength(30 * mb) }
        java.io.RandomAccessFile(newest, "rw").use { it.setLength(30 * mb) }
        assertTrue(oldest.setLastModified(System.currentTimeMillis() - 3_600_000L))
        assertTrue(newest.setLastModified(System.currentTimeMillis()))

        AutoSubtitleStore.pruneOld(temp.root)

        assertFalse(oldest.exists())
        assertTrue(newest.exists())
        assertEquals(30 * mb, dir.listFiles().orEmpty().sumOf { it.length() })
    }

    @Test
    fun `pruneOld leaves other files alone`() {
        val dir = subtitlesDir()
        val other = File(dir, "nota.txt").apply { writeText("no tocar") }
        assertTrue(other.setLastModified(System.currentTimeMillis() - 365L * 24 * 60 * 60 * 1000))

        AutoSubtitleStore.pruneOld(temp.root)

        assertTrue(other.exists())
    }
}
