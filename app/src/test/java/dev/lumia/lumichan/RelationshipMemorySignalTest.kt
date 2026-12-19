package dev.lumia.lumichan

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationshipMemorySignalTest {

    @Test
    fun messageVolumeAloneNeverCountsAsMeaningful() {
        assertFalse(RelationshipEngine.isMeaningfulInteraction(""))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("  "))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("oke"))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("halo halo halo halo halo"))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("pesan biasa tanpa sinyal khusus"))
    }

    @Test
    fun explicitEmotionalAppreciativeAchievementAndMemorySignalsCount() {
        assertTrue(RelationshipEngine.isMeaningfulInteraction("terima kasih ya Lumi"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("makasih banyak"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("aku nyaman ngobrol sama kamu"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("aku capek sekali hari ini"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("akhirnya bisa juga rilis!"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("Ingat: aku suka kopi"))
        assertTrue(RelationshipEngine.isMeaningfulInteraction("ingat bahwa: aku suka teh"))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("aku belum berhasil lulus"))
        assertFalse(RelationshipEngine.isMeaningfulInteraction("kemarin gagal menang lomba"))
    }
}
