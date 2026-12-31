package dev.lumia.lumichan.gguf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ModelMemoryGuardTest {
    private val gib = 1024L * 1024L * 1024L
    private val mib = 1024L * 1024L

    // Redmi Note 13 Pro 5G / POCO-class 8 GB device measured on 2026-12-19.
    private val totalRam8Gb = (7354340L * 1024L)

    @Test
    fun allowsQwen35FourBOnEightGbDevice() {
        assertNull(
            ModelMemoryGuard.warningReason(
                modelSizeBytes = 2707513696L,
                totalRamBytes = totalRam8Gb,
                availableRamBytes = 3200L * mib,
            )
        )
    }

    @Test
    fun allowsGemma3FourBOnEightGbDevice() {
        assertNull(
            ModelMemoryGuard.warningReason(
                modelSizeBytes = 2829699008L,
                totalRamBytes = totalRam8Gb,
                availableRamBytes = 3200L * mib,
            )
        )
    }

    @Test
    fun warnsAboutSevenBModelOnEightGbDevice() {
        val reason = ModelMemoryGuard.warningReason(
            modelSizeBytes = 4081005728L,
            totalRamBytes = totalRam8Gb,
            availableRamBytes = 4500L * mib,
        )
        assertNotNull(reason)
        assertEquals(true, reason!!.contains("cukup besar"))
        assertEquals(true, reason.contains("Cloud API"))
    }

    @Test
    fun warnsWhenAvailableRamIsLow() {
        val reason = ModelMemoryGuard.warningReason(
            modelSizeBytes = 1500L * mib,
            totalRamBytes = totalRam8Gb,
            availableRamBytes = 700L * mib,
        )
        assertEquals(true, reason!!.contains("RAM tersedia"))
    }

    @Test
    fun allowsSmallModelWhenAvailableRamIsJustEnough() {
        assertNull(
            ModelMemoryGuard.warningReason(
                modelSizeBytes = 1024L * mib,
                totalRamBytes = totalRam8Gb,
                availableRamBytes = ModelMemoryGuard.MIN_AVAILABLE_RAM_BYTES,
            )
        )
    }

    @Test
    fun allowsModelUpToFortyFivePercentOfTotalRam() {
        val limit = totalRam8Gb * 45L / 100L
        assertNull(ModelMemoryGuard.warningReason(limit, totalRam8Gb, 2L * gib))
        assertNotNull(ModelMemoryGuard.warningReason(limit + 1L, totalRam8Gb, 2L * gib))
    }

    @Test
    fun formatsSizesForUserMessages() {
        assertEquals("2.5 GB", ModelMemoryGuard.formatBytes(2707513696L))
        assertEquals("0 B", ModelMemoryGuard.formatBytes(0L))
    }
}
