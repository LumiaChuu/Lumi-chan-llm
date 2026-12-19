package dev.lumia.lumichan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiMemoryStorePureTest {

    private fun memory(
        id: String,
        category: String,
        content: String,
        updatedAt: Long,
    ): LumiMemory = LumiMemory(id, category, content, updatedAt)

    @Test
    fun legacyAndCanonicalCategoriesMapToTheFourCanonicalCategories() {
        assertEquals(LumiMemoryCategory.PERSONAL, LumiMemoryCategory.fromStored("Preferensi"))
        assertEquals(LumiMemoryCategory.PERSONAL, LumiMemoryCategory.fromStored("Personal"))
        assertEquals(LumiMemoryCategory.CONTEXTUAL, LumiMemoryCategory.fromStored("Proyek"))
        assertEquals(LumiMemoryCategory.CONTEXTUAL, LumiMemoryCategory.fromStored("Contextual"))
        assertEquals(LumiMemoryCategory.EPISODIC, LumiMemoryCategory.fromStored("Episodic"))
        assertEquals(LumiMemoryCategory.RELATIONSHIP, LumiMemoryCategory.fromStored("relationship"))
        assertEquals(LumiMemoryCategory.PERSONAL, LumiMemoryCategory.fromStored(null))

        assertEquals(LumiMemoryCategory.EPISODIC, LumiMemoryCategory.preferredForQuery("Ceritakan pencapaianku dong"))
        assertEquals(LumiMemoryCategory.RELATIONSHIP, LumiMemoryCategory.preferredForQuery("Cerita tentang hubungan kita"))
        assertEquals(LumiMemoryCategory.CONTEXTUAL, LumiMemoryCategory.preferredForQuery("Gimana progres proyek?"))
        assertNull(LumiMemoryCategory.preferredForQuery("Aku suka warna apa?"))
    }

    @Test
    fun explicitMemoryRequestsAreClassifiedIntoFourCategories() {
        assertEquals(
            LumiMemoryCategory.PERSONAL,
            LumiMemoryClassifier.classify("Aku suka kopi tanpa gula"),
        )
        assertEquals(
            LumiMemoryCategory.EPISODIC,
            LumiMemoryClassifier.classify("Aku berhasil lulus sidang skripsi"),
        )
        assertEquals(
            LumiMemoryCategory.RELATIONSHIP,
            LumiMemoryClassifier.classify("Aku nyaman ngobrol sama kamu"),
        )
        assertEquals(
            LumiMemoryCategory.CONTEXTUAL,
            LumiMemoryClassifier.classify("Aku sedang mengerjakan proyek aplikasi Android"),
        )
        assertEquals(
            LumiMemoryCategory.EPISODIC,
            LumiMemoryClassifier.classify("Kemarin aku pergi ke konser"),
        )
    }

    @Test
    fun explicitRequestExtractionValidatesLengthAndSensitiveTerms() {
        assertEquals(
            "aku suka kopi",
            LumiMemoryStore.extractExplicitMemoryContent("Ingat: aku suka kopi."),
        )
        assertEquals(
            "I like tea",
            LumiMemoryStore.extractExplicitMemoryContent("Please remember that I like tea"),
        )
        assertNull(LumiMemoryStore.extractExplicitMemoryContent("Ingat: abc"))
        assertNull(
            LumiMemoryStore.extractExplicitMemoryContent("Ingat: password aku adalah rahasia"),
        )
        assertNull(LumiMemoryStore.extractExplicitMemoryContent("Halo Lumi"))
        assertNull(LumiMemoryStore.extractExplicitMemoryContent("Ingat: " + "x".repeat(301)))

        assertTrue(LumiMemoryStore.matchesExplicitMemoryRequest("Tolong ingat bahwa aku suka kopi"))
        assertTrue(LumiMemoryStore.matchesExplicitMemoryRequest("Remember: I like tea"))
        assertFalse(LumiMemoryStore.matchesExplicitMemoryRequest("aku suka kopi"))
    }

    @Test
    fun forgetAllAndForgetQueryParsingStayBounded() {
        assertTrue(LumiMemoryStore.isForgetAllCommand("Hapus semua ingatan"))
        assertTrue(LumiMemoryStore.isForgetAllCommand("  tolong lupakan semuanya! "))
        assertFalse(LumiMemoryStore.isForgetAllCommand("hapus semua ingatan tentang kopi"))

        assertEquals("kopi", LumiMemoryStore.extractForgetQueryText("Lupakan: kopi."))
        assertEquals("proyek lumi", LumiMemoryStore.extractForgetQueryText("Forget proyek lumi"))
        assertNull(LumiMemoryStore.extractForgetQueryText("Lupakan: ab"))
        assertNull(LumiMemoryStore.extractForgetQueryText("Halo Lumi"))
    }

    @Test
    fun upsertDeduplicatesByNormalizedContentAndUpdatesTimestamp() {
        val first = memory("m1", LumiMemoryCategory.PERSONAL.key, "Aku suka kopi!", 10L)
        val duplicate = memory("m2", LumiMemoryCategory.PERSONAL.key, "aku   suka kopi", 20L)

        val updated = LumiMemoryStore.upsertMemories(listOf(first), duplicate)

        assertEquals(1, updated.size)
        assertEquals("m1", updated.first().id)
        assertEquals(20L, updated.first().updatedAt)
        assertEquals("aku   suka kopi", updated.first().content)
        assertEquals(1, LumiMemoryStore.upsertMemories(listOf(first), first).size)

        val other = memory("m3", LumiMemoryCategory.CONTEXTUAL.key, "Proyek Lumi", 30L)
        assertEquals(
            listOf("m3", "m1"),
            LumiMemoryStore.upsertMemories(listOf(first), other).map { it.id },
        )
    }

    @Test
    fun forgetRemovesMatchingMemoriesAndKeepsUnrelatedEntries() {
        val memories = listOf(
            memory("1", LumiMemoryCategory.PERSONAL.key, "Aku suka kopi", 1L),
            memory("2", LumiMemoryCategory.CONTEXTUAL.key, "Proyek Lumi-chan", 2L),
            memory("3", LumiMemoryCategory.EPISODIC.key, "Lulus sidang kemarin", 3L),
        )

        assertEquals(
            listOf("2", "3"),
            LumiMemoryStore.forgetMemories(memories, "kopi").map { it.id },
        )
        assertEquals(
            listOf("1", "2"),
            LumiMemoryStore.forgetMemories(memories, "lulus sidang").map { it.id },
        )
        assertEquals(3, LumiMemoryStore.forgetMemories(memories, "   ").size)
    }

    @Test
    fun relevantRetrievesBoundedLexicalMemoriesAndUsesCategoryBoost() {
        val memories = listOf(
            memory("1", LumiMemoryCategory.PERSONAL.key, "Aku suka kopi", 10L),
            memory("2", LumiMemoryCategory.CONTEXTUAL.key, "Proyek Lumi-chan memakai Kotlin", 20L),
            memory("3", LumiMemoryCategory.RELATIONSHIP.key, "Aku nyaman ngobrol sama kamu", 30L),
        )

        val project = LumiMemoryStore.relevantMemories(
            memories,
            "gimana progres proyek kita?",
            limit = 2,
        )
        assertEquals("2", project.first().id)
        assertTrue(project.size <= 2)

        val relationship = LumiMemoryStore.relevantMemories(
            memories,
            "cerita tentang hubungan kita dong",
        )
        assertEquals("3", relationship.first().id)

        val overview = LumiMemoryStore.relevantMemories(
            memories,
            "apa yang kamu ingat?",
            limit = 2,
        )
        assertEquals(listOf("3", "2"), overview.map { it.id })

        assertTrue(LumiMemoryStore.relevantMemories(memories, "zzzz qqqq").isEmpty())
    }

    @Test
    fun achievementDetectorRejectsNegatedOutcomes() {
        assertTrue(LumiMemoryClassifier.isAchievement("Aku berhasil lulus sidang skripsi"))
        assertFalse(LumiMemoryClassifier.isAchievement("Aku belum berhasil lulus ujian"))
        assertFalse(LumiMemoryClassifier.isAchievement("Kemarin gagal menang lomba"))
        assertFalse(LumiMemoryClassifier.isAchievement("Aku tidak berhasil selesai hari ini"))
    }
}
