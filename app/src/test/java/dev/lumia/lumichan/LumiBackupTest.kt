package dev.lumia.lumichan

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class LumiBackupTest {
    private val iterations = LumiBackupCrypto.MIN_ITERATIONS
    private val password = "kata-sandi-lumi".toCharArray()
    private val utc: ZoneId = ZoneId.of("UTC")

    private fun memory(id: String, content: String = "isi $id", updatedAt: Long = 100L, category: String = "Personal") =
        LumiMemory(id = id, category = category, content = content, updatedAt = updatedAt)

    private fun reminder(
        id: String,
        triggerAt: Long,
        repeat: ReminderRepeat = ReminderRepeat.NONE,
    ) = LumiReminder(id = id, message = "ingat $id", triggerAtMillis = triggerAt, createdAtMillis = 1L, repeat = repeat)

    private fun sampleBackup() = LumiBackup(
        createdAtMillis = 5_000L,
        appVersion = "0.9.0",
        memories = listOf(memory("m1", "suka kopi", 300L), memory("m2", "kerja malam", 200L, "Contextual")),
        relationship = RelationshipProfile(
            closeness = 42,
            meaningfulInteractions = 17,
            milestones = listOf(RelationshipMilestone("ms1", "Hari pertama", 1_000L)),
            updatedAtEpochMillis = 9_000L,
        ),
        reminders = listOf(reminder("r1", 50_000L), reminder("r2", 60_000L, ReminderRepeat.DAILY)),
        personality = LumiPersonalityPreferences(genkiIntensity = 33, affectionIntensity = 66),
    )

    private fun expectFailure(block: () -> Unit): LumiBackupException {
        try {
            block()
        } catch (error: LumiBackupException) {
            return error
        }
        fail("expected LumiBackupException")
        throw IllegalStateException()
    }

    // ---- crypto ----

    @Test
    fun encryptThenDecryptRoundTrips() {
        val plain = "rahasia kecil Lumi".toByteArray()
        val blob = LumiBackupCrypto.encrypt(plain, password, iterations)
        assertArrayEquals(plain, LumiBackupCrypto.decrypt(blob, password))
    }

    @Test
    fun envelopeDoesNotContainPlaintext() {
        val blob = LumiBackupCrypto.encrypt("suka kopi hitam".toByteArray(), password, iterations)
        assertFalse(String(blob, Charsets.UTF_8).contains("kopi"))
        val header = JSONObject(String(blob, Charsets.UTF_8))
        assertEquals("lumi-chan", header.getString("app"))
        assertEquals(LumiBackupCrypto.FORMAT_VERSION, header.getInt("format"))
    }

    @Test
    fun twoEncryptionsOfSameDataDiffer() {
        val plain = "sama".toByteArray()
        val first = LumiBackupCrypto.encrypt(plain, password, iterations)
        val second = LumiBackupCrypto.encrypt(plain, password, iterations)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun wrongPasswordIsRejected() {
        val blob = LumiBackupCrypto.encrypt("data".toByteArray(), password, iterations)
        val error = expectFailure { LumiBackupCrypto.decrypt(blob, "salah-sandi-1".toCharArray()) }
        assertTrue(error.message!!.contains("Kata sandi salah"))
    }

    @Test
    fun tamperedHeaderOrCiphertextIsRejected() {
        val blob = LumiBackupCrypto.encrypt("data penting".toByteArray(), password, iterations)
        val header = JSONObject(String(blob, Charsets.UTF_8))

        val flipped = JSONObject(header.toString())
        val ct = java.util.Base64.getDecoder().decode(flipped.getString("ct"))
        ct[0] = (ct[0].toInt() xor 0x01).toByte()
        flipped.put("ct", java.util.Base64.getEncoder().encodeToString(ct))
        expectFailure { LumiBackupCrypto.decrypt(flipped.toString().toByteArray(), password) }

        // Changing the iteration count changes the derived key, so decryption must fail too.
        val otherIter = JSONObject(header.toString()).put("iter", iterations + 1)
        expectFailure { LumiBackupCrypto.decrypt(otherIter.toString().toByteArray(), password) }
    }

    @Test
    fun shortPasswordIsRejectedOnEncrypt() {
        val error = expectFailure { LumiBackupCrypto.encrypt("x".toByteArray(), "pendek".toCharArray(), iterations) }
        assertTrue(error.message!!.contains("minimal"))
    }

    @Test
    fun garbageAndForeignFilesAreRejected() {
        expectFailure { LumiBackupCrypto.decrypt("bukan json".toByteArray(), password) }
        expectFailure { LumiBackupCrypto.decrypt("""{"app":"lain","format":1}""".toByteArray(), password) }
        expectFailure { LumiBackupCrypto.decrypt("""{"app":"lumi-chan","format":99}""".toByteArray(), password) }
    }

    @Test
    fun absurdIterationCountsAreRejectedBeforeDerivingAKey() {
        val blob = LumiBackupCrypto.encrypt("data".toByteArray(), password, iterations)
        val huge = JSONObject(String(blob, Charsets.UTF_8)).put("iter", Int.MAX_VALUE)
        expectFailure { LumiBackupCrypto.decrypt(huge.toString().toByteArray(), password) }
        val tiny = JSONObject(String(blob, Charsets.UTF_8)).put("iter", 1)
        expectFailure { LumiBackupCrypto.decrypt(tiny.toString().toByteArray(), password) }
    }

    @Test
    fun oversizedFilesAreRejected() {
        expectFailure { LumiBackupCrypto.decrypt(ByteArray(LumiBackupCrypto.MAX_BACKUP_BYTES + 1), password) }
    }

    // ---- codec ----

    @Test
    fun codecRoundTripsEverything() {
        val original = sampleBackup()
        val decoded = LumiBackupCodec.decode(LumiBackupCodec.encode(original))

        assertEquals(original.createdAtMillis, decoded.createdAtMillis)
        assertEquals("0.9.0", decoded.appVersion)
        assertEquals(listOf("m1", "m2"), decoded.memories.map { it.id })
        assertEquals("suka kopi", decoded.memories[0].content)
        assertEquals("Contextual", decoded.memories[1].category)
        assertEquals(42, decoded.relationship.closeness)
        assertEquals(17, decoded.relationship.meaningfulInteractions)
        assertEquals("Hari pertama", decoded.relationship.milestones.single().title)
        assertEquals(9_000L, decoded.relationship.updatedAtEpochMillis)
        assertEquals(listOf("r1", "r2"), decoded.reminders.map { it.id })
        assertEquals(ReminderRepeat.DAILY, decoded.reminders[1].repeat)
        assertEquals(33, decoded.personality.genkiIntensity)
        assertEquals(66, decoded.personality.affectionIntensity)
    }

    @Test
    fun codecDropsInvalidEntriesAndClampsValues() {
        val raw = JSONObject()
            .put("schema", 1)
            .put(
                "memories",
                org.json.JSONArray()
                    .put(JSONObject().put("id", "ok").put("content", "x".repeat(900)).put("updatedAt", 5))
                    .put(JSONObject().put("id", "").put("content", "tanpa id"))
                    .put(JSONObject().put("id", "kosong").put("content", "   ")),
            )
            .put("relationship", JSONObject().put("closeness", 9_999).put("meaningfulInteractions", -4))
            .toString()
            .toByteArray()
        val decoded = LumiBackupCodec.decode(raw)

        assertEquals(listOf("ok"), decoded.memories.map { it.id })
        assertEquals(LumiMemoryStore.MAX_CONTENT_LENGTH, decoded.memories[0].content.length)
        assertEquals(RelationshipProfile.MAX_CLOSENESS, decoded.relationship.closeness)
        assertEquals(0, decoded.relationship.meaningfulInteractions)
        assertTrue(decoded.reminders.isEmpty())
    }

    @Test
    fun codecCapsMemoryCount() {
        val memories = org.json.JSONArray()
        repeat(120) { index ->
            memories.put(JSONObject().put("id", "m$index").put("content", "c$index").put("updatedAt", index.toLong()))
        }
        val raw = JSONObject().put("schema", 1).put("memories", memories).toString().toByteArray()
        val decoded = LumiBackupCodec.decode(raw)
        assertEquals(LumiMemoryStore.MAX_MEMORIES, decoded.memories.size)
        assertEquals("m119", decoded.memories.first().id)
    }

    @Test
    fun codecRejectsWrongSchemaAndNonsense() {
        expectFailure { LumiBackupCodec.decode("{}".toByteArray()) }
        expectFailure { LumiBackupCodec.decode("""{"schema":7}""".toByteArray()) }
        expectFailure { LumiBackupCodec.decode("bukan json".toByteArray()) }
    }

    @Test
    fun codecRejectsAbsurdlyLargeLists() {
        val memories = org.json.JSONArray()
        repeat(1_500) { memories.put(JSONObject().put("id", "m$it").put("content", "c")) }
        val raw = JSONObject().put("schema", 1).put("memories", memories).toString().toByteArray()
        expectFailure { LumiBackupCodec.decode(raw) }
    }

    @Test
    fun fullEncryptedPipelineRoundTrips() {
        val encrypted = LumiBackupCrypto.encrypt(LumiBackupCodec.encode(sampleBackup()), password, iterations)
        val decoded = LumiBackupCodec.decode(LumiBackupCrypto.decrypt(encrypted, password))
        assertEquals(2, decoded.memories.size)
        assertEquals(2, decoded.reminders.size)
    }

    // ---- merge ----

    @Test
    fun memoriesMergeKeepsNewerVersionAndUnionOfIds() {
        val current = listOf(memory("a", "lama lokal", 100L), memory("b", "hanya lokal", 50L))
        val incoming = listOf(memory("a", "lebih baru", 200L), memory("c", "dari cadangan", 10L))
        val merged = LumiBackupMerge.memories(current, incoming)

        assertEquals(listOf("a", "b", "c"), merged.map { it.id })
        assertEquals("lebih baru", merged.first { it.id == "a" }.content)
    }

    @Test
    fun memoriesMergeKeepsCurrentOnTieAndOlderBackup() {
        val current = listOf(memory("a", "lokal", 100L))
        val tie = LumiBackupMerge.memories(current, listOf(memory("a", "cadangan", 100L)))
        assertEquals("lokal", tie.single().content)
        val older = LumiBackupMerge.memories(current, listOf(memory("a", "cadangan", 5L)))
        assertEquals("lokal", older.single().content)
    }

    @Test
    fun memoriesMergeIsCappedAndKeepsNewest() {
        val current = (0 until 60).map { memory("c$it", updatedAt = 1_000L + it) }
        val incoming = (0 until 60).map { memory("i$it", updatedAt = it.toLong()) }
        val merged = LumiBackupMerge.memories(current, incoming)
        assertEquals(LumiMemoryStore.MAX_MEMORIES, merged.size)
        assertTrue(merged.take(60).all { it.id.startsWith("c") })
    }

    @Test
    fun relationshipMergeKeepsProgressOfBothSides() {
        val current = RelationshipProfile(
            closeness = 30,
            meaningfulInteractions = 50,
            milestones = listOf(RelationshipMilestone("x", "Lokal", 2_000L)),
            updatedAtEpochMillis = 100L,
        )
        val incoming = RelationshipProfile(
            closeness = 60,
            meaningfulInteractions = 10,
            milestones = listOf(
                RelationshipMilestone("x", "Duplikat", 2_000L),
                RelationshipMilestone("y", "Cadangan", 1_000L),
            ),
            updatedAtEpochMillis = 900L,
        )
        val merged = LumiBackupMerge.relationship(current, incoming)

        assertEquals(60, merged.closeness)
        assertEquals(50, merged.meaningfulInteractions)
        assertEquals(900L, merged.updatedAtEpochMillis)
        assertEquals(listOf("y", "x"), merged.milestones.map { it.id })
        assertEquals("Lokal", merged.milestones.first { it.id == "x" }.title)
    }

    @Test
    fun remindersMergeSkipsPastOneShotsAndAdvancesPastRepeating() {
        val now = ZonedDateTime.of(2026, 3, 10, 12, 0, 0, 0, utc).toInstant().toEpochMilli()
        val dayMs = 24L * 60 * 60 * 1000
        val current = listOf(reminder("keep", now + 1_000L))
        val incoming = listOf(
            reminder("keep", now + 9_999L),
            reminder("past-once", now - 1_000L),
            reminder("future-once", now + 5_000L),
            reminder("past-daily", now - 3 * dayMs, ReminderRepeat.DAILY),
        )
        val merged = LumiBackupMerge.reminders(current, incoming, now, utc)

        assertEquals(setOf("keep", "future-once", "past-daily"), merged.map { it.id }.toSet())
        assertEquals(now + 1_000L, merged.first { it.id == "keep" }.triggerAtMillis)
        assertTrue(merged.first { it.id == "past-daily" }.triggerAtMillis > now)
    }
}
