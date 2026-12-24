import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.Random
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Deterministic Phase 4H ZIP fixture definitions and builders.
 *
 * Kotlin/JDK only. This file deliberately does NOT import any production Lumi
 * classes and does NOT re-implement the production importer's validation
 * rules. The size constants below are fixture-sizing values copied from the
 * production defaults in LumiAvatarPackageImporter.kt
 * (LumiAvatarImportLimits: maxEntries=2048, maxEntryBytes=128 MiB,
 * maxTotalBytes=512 MiB) as verified at baseline HEAD
 * fbb787c6c34a516c81cf1b9bb8153542a7cafefa. If those production defaults
 * change, these fixtures must be re-checked.
 */
object FixtureGenerator {

    const val SEED: Long = 20261224L
    const val FIXED_TIME_MILLIS: Long = 1577836800000L // 2020-01-01T00:00:00Z

    const val MAX_ENTRIES: Int = 2048
    const val MAX_ENTRY_BYTES: Long = 128L * 1024L * 1024L
    const val MAX_TOTAL_BYTES: Long = 512L * 1024L * 1024L

    const val OVERSIZED_ENTRY_BYTES: Long = MAX_ENTRY_BYTES + 1024L * 1024L
    const val LARGE_TEXTURE_BYTES: Long = 64L * 1024L * 1024L
    const val MANY_ENTRIES_TOTAL: Int = MAX_ENTRIES + 1

    private const val BUFFER_SIZE = 64 * 1024
    private const val SMALL_PAYLOAD = 4096
    private const val VALID_TEXTURE_SIZE = 16384

    private const val MOC_SEED: Long = SEED + 1L
    private const val PNG_SEED_A: Long = SEED + 2L
    private const val PNG_SEED_B: Long = SEED + 3L
    private const val PNG_SEED_C: Long = SEED + 4L
    private const val REPETITIVE_SEED: Long = SEED + 5L

    private val UTF8 = StandardCharsets.UTF_8
    private val PNG_HEADER = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val NOT_ZIP_TEXT =
        "This is not a ZIP archive. Phase 4H fixture: not-zip.bin\n" +
            "Plain-text payload used to verify corrupt-archive handling.\n"

    data class FixtureSpec(
        val name: String,
        val category: String,
        val description: String,
        val large: Boolean,
        val build: (OutputStream, Path) -> Unit,
    ) {
        init {
            require(name.none { it == '\t' || it == '\n' }) { "bad fixture name" }
            require(category.none { it == '\t' || it == '\n' }) { "bad category" }
            require(description.none { it == '\t' || it == '\n' }) { "bad description" }
        }
    }

    val specs: List<FixtureSpec> = listOf(
        FixtureSpec(
            "valid.zip", "valid",
            "m.model3.json referencing m.moc3 and t0.png; all present and non-empty",
            large = false,
        ) { out, _ -> out.write(buildValidZipBytes()) },
        FixtureSpec(
            "valid-nested.zip", "valid",
            "manifest under nested/ with explicit directory entries and nested texture",
            large = false,
        ) { out, _ -> out.write(buildValidNestedZipBytes()) },
        FixtureSpec(
            "not-zip.bin", "corrupt-input",
            "plain text, not a ZIP archive",
            large = false,
        ) { out, _ -> out.write(NOT_ZIP_TEXT.toByteArray(UTF8)) },
        FixtureSpec(
            "empty.zip", "empty",
            "valid ZIP with zero entries (22-byte end-of-central-directory)",
            large = false,
        ) { out, _ -> out.write(zipBytes(emptyList())) },
        FixtureSpec(
            "truncated.zip", "corrupt",
            "first half of valid.zip bytes, cut inside the t0.png entry data",
            large = false,
        ) { out, _ -> out.write(buildTruncatedZipBytes()) },
        FixtureSpec(
            "corrupt.zip", "corrupt",
            "stored payload byte flipped so entry CRC fails; structure remains readable",
            large = false,
        ) { out, _ -> out.write(buildCorruptZipBytes()) },
        FixtureSpec(
            "invalid-structure.zip", "invalid-structure",
            "manifest references m.moc3 which is absent; t0.png present",
            large = false,
        ) { out, _ ->
            out.write(
                zipBytes(
                    listOf(
                        "m.model3.json" to manifestJson("m.moc3", listOf("t0.png")),
                        "t0.png" to pngBytes(PNG_SEED_A),
                    ),
                ),
            )
        },
        FixtureSpec(
            "no-manifest.zip", "invalid-structure",
            "only a .png entry, no .model3.json manifest",
            large = false,
        ) { out, _ -> out.write(zipBytes(listOf("t0.png" to pngBytes(PNG_SEED_A)))) },
        FixtureSpec(
            "two-manifests.zip", "invalid-structure",
            "two .model3.json files plus referenced moc and texture",
            large = false,
        ) { out, _ ->
            out.write(
                zipBytes(
                    listOf(
                        "a.model3.json" to manifestJson("m.moc3", listOf("t0.png")),
                        "m.moc3" to mocBytes(),
                        "t0.png" to pngBytes(PNG_SEED_A),
                        "b.model3.json" to manifestJson("m.moc3", listOf("t0.png")),
                    ),
                ),
            )
        },
        FixtureSpec(
            "traversal.zip", "unsafe-path",
            "raw traversal entry names ../escape.txt and /tmp/escape.txt preserved",
            large = false,
        ) { out, _ -> out.write(buildTraversalZipBytes()) },
        FixtureSpec(
            "duplicate.zip", "duplicate",
            "exact duplicate t0.png entries plus case-collision T0.PNG variant",
            large = false,
        ) { out, _ -> out.write(buildDuplicateZipBytes()) },
        FixtureSpec(
            "case-collision.zip", "duplicate",
            "Textures/T0.png and Textures/t0.png differ only by capitalization; no exact duplicate entry",
            large = false,
        ) { out, _ -> out.write(buildCaseCollisionZipBytes()) },
        FixtureSpec(
            "oversized-entry.zip", "size-limit",
            "t0.png entry of 129 MiB uncompressed, above the 128 MiB per-entry limit; streamed",
            large = true,
        ) { out, _ -> buildOversized(out) },
        FixtureSpec(
            "many-entries.zip", "entry-count-limit",
            "2049 entries in total, one above the 2048 entry limit",
            large = false,
        ) { out, _ -> buildManyEntries(out) },
        FixtureSpec(
            "large-valid.zip", "large-valid",
            "valid package with a 64 MiB texture entry, within importer limits; streamed",
            large = true,
        ) { out, _ -> buildLargeValid(out) },
        FixtureSpec(
            "repeat-source.zip", "repeat",
            "byte-for-byte copy of valid.zip from the same output directory",
            large = false,
        ) { out, outputDir -> buildRepeatSource(out, outputDir) },
    )

    private const val VALID_MANIFEST = "m.model3.json"

    fun buildValidZipBytes(): ByteArray = zipBytes(validEntries())

    // Entry order and the 16 KiB texture are deliberate: the first half of
    // this archive must land deep inside the t0.png entry data so that a
    // streaming reader fails mid-entry (see buildTruncatedZipBytes).
    fun validEntries(): List<Pair<String, ByteArray?>> = listOf(
        VALID_MANIFEST to manifestJson("m.moc3", listOf("t0.png")),
        "t0.png" to pngBytes(PNG_SEED_A, VALID_TEXTURE_SIZE),
        "m.moc3" to mocBytes(),
    )

    fun manifestJson(moc: String, textures: List<String>): ByteArray {
        val tex = textures.joinToString(", ") { "\"$it\"" }
        val text = "{\n" +
            "  \"Version\": 3,\n" +
            "  \"FileReferences\": {\n" +
            "    \"Moc\": \"$moc\",\n" +
            "    \"Textures\": [$tex]\n" +
            "  }\n" +
            "}\n"
        return text.toByteArray(UTF8)
    }

    private fun mocBytes(): ByteArray =
        seededBytes(MOC_SEED, SMALL_PAYLOAD, "LUMI-FIXTURE-MOC3 synthetic bytes\n".toByteArray(UTF8))

    private fun pngBytes(seed: Long, size: Int = SMALL_PAYLOAD): ByteArray = seededBytes(seed, size, PNG_HEADER)

    private fun seededBytes(seed: Long, size: Int, header: ByteArray = ByteArray(0)): ByteArray {
        val result = ByteArray(size)
        val headerLen = minOf(header.size, size)
        header.copyInto(result, 0, 0, headerLen)
        if (size > headerLen) {
            val rest = ByteArray(size - headerLen)
            Random(seed).nextBytes(rest)
            rest.copyInto(result, headerLen)
        }
        return result
    }

    private fun buildValidNestedZipBytes(): ByteArray = zipBytes(
        listOf(
            "nested/" to null,
            "nested/m.model3.json" to manifestJson("m.moc3", listOf("textures/t0.png")),
            "nested/m.moc3" to mocBytes(),
            "nested/textures/" to null,
            "nested/textures/t0.png" to pngBytes(PNG_SEED_A),
        ),
    )

    /**
     * First half of valid.zip, per the test plan. The entry layout of
     * valid.zip is sized so this cut lands deep inside the t0.png entry
     * data: a streaming ZipInputStream reader then fails mid-entry with
     * EOFException, as in the production importer test's truncated case.
     * (With a smaller texture the half-way point landed exactly on an
     * entry boundary, where ZipInputStream ends silently and the importer
     * would accept a partial package instead of reporting corruption.)
     */
    private fun buildTruncatedZipBytes(): ByteArray {
        val full = buildValidZipBytes()
        return full.copyOf(full.size / 2)
    }

    /**
     * Same entry contents as valid.zip but STORED, with one payload byte of
     * t0.png flipped after writing. The central directory stays intact, so
     * the archive is structurally listable while a full read fails CRC.
     * Using STORED (rather than flipping a DEFLATED byte of valid.zip)
     * makes the failure deterministically a CRC mismatch instead of
     * depending on inflater behaviour; see README.
     */
    private fun buildCorruptZipBytes(): ByteArray {
        val payload = pngBytes(PNG_SEED_A)
        val bytes = zipBytes(validEntries(), stored = true)
        val payloadOffset = indexOfSubarray(bytes, payload)
        require(payloadOffset >= 0) { "corrupt builder: stored payload not found" }
        val flipAt = payloadOffset + payload.size / 2
        bytes[flipAt] = (bytes[flipAt].toInt() xor 0xFF).toByte()
        return bytes
    }

    /**
     * java.util.zip refuses two entries with the same name, so the second
     * t0.png is first written under the same-length placeholder name
     * "x0.png" and then renamed in place in both the local and central
     * headers (the same technique the production importer tests use).
     */
    private fun buildDuplicateZipBytes(): ByteArray {
        val bytes = zipBytes(
            listOf(
                VALID_MANIFEST to manifestJson("m.moc3", listOf("t0.png")),
                "m.moc3" to mocBytes(),
                "t0.png" to pngBytes(PNG_SEED_A),
                "x0.png" to pngBytes(PNG_SEED_B),
                "T0.PNG" to pngBytes(PNG_SEED_C),
            ),
        )
        val from = "x0.png".toByteArray(UTF8)
        val to = "t0.png".toByteArray(UTF8)
        var replaced = 0
        var i = 0
        while (i <= bytes.size - from.size) {
            if (from.indices.all { bytes[i + it] == from[it] }) {
                to.copyInto(bytes, i)
                replaced++
                i += from.size
            } else {
                i++
            }
        }
        require(replaced == 2) { "duplicate builder: expected 2 header renames, got $replaced" }
        return bytes
    }

    /**
     * Isolated case-collision fixture for T7 step 1 (added in Phase 4H.31):
     * `Textures/T0.png` and `Textures/t0.png` differ only by capitalization
     * and there is no exact duplicate. Both texture entries precede the
     * collision point and every name is otherwise importer-valid, so a
     * streaming importer reaches its case-folded duplicate check exactly
     * at the second texture entry. The manifest references the lowercase
     * path; rejection happens during extraction, before manifest-count
     * or reference validation. Unlike duplicate.zip, no header patching
     * is needed because the two names are byte-distinct.
     */
    private fun buildCaseCollisionZipBytes(): ByteArray = zipBytes(
        listOf(
            VALID_MANIFEST to manifestJson("m.moc3", listOf("Textures/t0.png")),
            "m.moc3" to mocBytes(),
            "Textures/T0.png" to pngBytes(PNG_SEED_B),
            "Textures/t0.png" to pngBytes(PNG_SEED_A),
        ),
    )

    private fun buildTraversalZipBytes(): ByteArray = zipBytes(
        listOf(
            "../escape.txt" to seededBytes(SEED + 6L, 64, "escape fixture\n".toByteArray(UTF8)),
            "/tmp/escape.txt" to seededBytes(SEED + 7L, 64, "escape fixture\n".toByteArray(UTF8)),
            VALID_MANIFEST to manifestJson("m.moc3", listOf("t0.png")),
        ),
    )

    private fun buildRepeatSource(out: OutputStream, outputDir: Path) {
        val source = outputDir.resolve("valid.zip")
        if (Files.isRegularFile(source) && !Files.isSymbolicLink(source)) {
            Files.newInputStream(source).use { input -> input.copyTo(out, BUFFER_SIZE) }
        } else {
            // --only repeat-source.zip without a generated valid.zip yet:
            // regenerate the deterministic source bytes.
            out.write(buildValidZipBytes())
        }
    }

    private fun newEntry(name: String, storedData: ByteArray? = null): ZipEntry {
        val entry = ZipEntry(name)
        entry.time = FIXED_TIME_MILLIS
        if (storedData != null) {
            entry.method = ZipEntry.STORED
            entry.size = storedData.size.toLong()
            entry.compressedSize = storedData.size.toLong()
            entry.crc = crc32Of(storedData)
        } else {
            entry.method = ZipEntry.DEFLATED
        }
        return entry
    }

    private fun crc32Of(data: ByteArray): Long = CRC32().apply { update(data) }.value

    private fun zipBytes(entries: List<Pair<String, ByteArray?>>, stored: Boolean = false): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer, UTF8).use { zip ->
            zip.setLevel(6)
            for ((name, data) in entries) {
                if (data == null) {
                    val dirEntry = ZipEntry(if (name.endsWith("/")) name else "$name/")
                    dirEntry.time = FIXED_TIME_MILLIS
                    dirEntry.method = ZipEntry.STORED
                    dirEntry.size = 0L
                    dirEntry.compressedSize = 0L
                    dirEntry.crc = 0L
                    zip.putNextEntry(dirEntry)
                    zip.closeEntry()
                } else {
                    zip.putNextEntry(newEntry(name, if (stored) data else null))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }
        return buffer.toByteArray()
    }

    private fun putSmall(zip: ZipOutputStream, name: String, data: ByteArray) {
        zip.putNextEntry(newEntry(name))
        zip.write(data)
        zip.closeEntry()
    }

    /**
     * Streams [totalBytes] bytes from one reusable seeded block; never
     * allocates the payload. The 8 KiB period stays inside the DEFLATE
     * window (32 KiB), so the fixture file stays small on disk while the
     * uncompressed entry still exceeds the size limit during import —
     * the "large repetitive entry" construction from the test plan.
     */
    private fun writeRepetitive(zip: ZipOutputStream, totalBytes: Long, seed: Long) {
        val block = ByteArray(8192)
        Random(seed).nextBytes(block)
        var remaining = totalBytes
        while (remaining > 0L) {
            val n = minOf(block.size.toLong(), remaining).toInt()
            zip.write(block, 0, n)
            remaining -= n.toLong()
        }
    }

    private fun buildOversized(out: OutputStream) {
        ZipOutputStream(out, UTF8).use { zip ->
            zip.setLevel(6)
            putSmall(zip, VALID_MANIFEST, manifestJson("m.moc3", listOf("t0.png")))
            putSmall(zip, "m.moc3", mocBytes())
            zip.putNextEntry(newEntry("t0.png"))
            writeRepetitive(zip, OVERSIZED_ENTRY_BYTES, REPETITIVE_SEED)
            zip.closeEntry()
        }
    }

    private fun buildLargeValid(out: OutputStream) {
        ZipOutputStream(out, UTF8).use { zip ->
            zip.setLevel(6)
            putSmall(zip, VALID_MANIFEST, manifestJson("m.moc3", listOf("t0.png")))
            putSmall(zip, "m.moc3", mocBytes())
            zip.putNextEntry(newEntry("t0.png"))
            writeRepetitive(zip, LARGE_TEXTURE_BYTES, REPETITIVE_SEED + 100L)
            zip.closeEntry()
        }
    }

    private fun buildManyEntries(out: OutputStream) {
        ZipOutputStream(out, UTF8).use { zip ->
            zip.setLevel(6)
            putSmall(zip, VALID_MANIFEST, manifestJson("m.moc3", listOf("t0.png")))
            putSmall(zip, "m.moc3", mocBytes())
            putSmall(zip, "t0.png", pngBytes(PNG_SEED_A))
            val fillers = MANY_ENTRIES_TOTAL - 3
            for (i in 1..fillers) {
                putSmall(zip, "entry-%04d.txt".format(i), "fixture-entry-$i\n".toByteArray(UTF8))
            }
        }
    }

    private fun indexOfSubarray(haystack: ByteArray, needle: ByteArray): Int {
        if (needle.isEmpty() || haystack.size < needle.size) return -1
        outer@ for (start in 0..haystack.size - needle.size) {
            for (j in needle.indices) {
                if (haystack[start + j] != needle[j]) continue@outer
            }
            return start
        }
        return -1
    }
}

/** Fixture-shape verification (entry names/sizes, special corruption checks). */
object FixtureVerifier {

    private const val BUFFER_SIZE = 64 * 1024
    private const val CAPTURE_LIMIT = 128 * 1024

    data class EntryProbe(val name: String, val size: Long, val capture: ByteArray?)

    /** Reads every entry fully, counting bytes. Throws IOException on corrupt/truncated input. */
    fun probeAll(path: Path): List<EntryProbe> {
        val result = mutableListOf<EntryProbe>()
        Files.newInputStream(path).use { raw ->
            ZipInputStream(raw).use { zip ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    var total = 0L
                    var capturing = true
                    val capture = ByteArrayOutputStream()
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        if (capturing) {
                            if (capture.size() + read <= CAPTURE_LIMIT) {
                                capture.write(buffer, 0, read)
                            } else {
                                capturing = false
                            }
                        }
                        total += read.toLong()
                    }
                    zip.closeEntry()
                    result += EntryProbe(entry.name, total, if (capturing) capture.toByteArray() else null)
                }
            }
        }
        return result
    }

    /** Entry names from the central directory; throws if there is none. */
    fun centralNames(path: Path): List<String> =
        ZipFile(path.toFile()).use { zip -> Collections.list(zip.entries()).map { it.name } }

    /** Returns a list of failure descriptions; empty means the fixture matches its spec. */
    fun verify(spec: FixtureGenerator.FixtureSpec, file: Path, outputDir: Path): List<String> {
        val failures = mutableListOf<String>()

        fun check(condition: Boolean, message: String) {
            if (!condition) failures += message
        }

        fun <T> expect(label: String, actual: T, expected: T) {
            if (actual != expected) failures += "$label: expected $expected but was $actual"
        }

        try {
            when (spec.name) {
                "valid.zip" -> {
                    val probes = probeAll(file)
                    expect("valid.zip entry names", probes.map { it.name }, listOf("m.model3.json", "t0.png", "m.moc3"))
                    check(probes.all { it.size > 0L }, "valid.zip entries must be non-empty")
                    val manifest = probes.firstOrNull { it.name == "m.model3.json" }?.capture
                    check(
                        manifest != null && manifest.contentEquals(
                            FixtureGenerator.manifestJson("m.moc3", listOf("t0.png")),
                        ),
                        "valid.zip manifest content mismatch",
                    )
                }
                "valid-nested.zip" -> {
                    val probes = probeAll(file)
                    expect(
                        "valid-nested.zip entry names",
                        probes.map { it.name },
                        listOf("nested/", "nested/m.model3.json", "nested/m.moc3", "nested/textures/", "nested/textures/t0.png"),
                    )
                    val manifest = probes.firstOrNull { it.name == "nested/m.model3.json" }?.capture
                    check(
                        manifest != null && manifest.contentEquals(
                            FixtureGenerator.manifestJson("m.moc3", listOf("textures/t0.png")),
                        ),
                        "valid-nested.zip manifest content mismatch",
                    )
                }
                "not-zip.bin" -> {
                    val head = Files.newInputStream(file).use { it.readNBytes(4) }
                    check(!(head.size == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()), "not-zip.bin must not start with PK")
                    val zipFileFailed = runCatching { centralNames(file) }.isFailure
                    check(zipFileFailed, "not-zip.bin: ZipFile open should fail")
                    val entries = probeAll(file)
                    check(entries.isEmpty(), "not-zip.bin: ZipInputStream should see zero entries")
                }
                "empty.zip" -> {
                    expect("empty.zip central names", centralNames(file), emptyList())
                    expect("empty.zip size", Files.size(file), 22L)
                }
                "truncated.zip" -> {
                    val zipFileFailed = runCatching { centralNames(file) }.isFailure
                    check(zipFileFailed, "truncated.zip: ZipFile open should fail (no central directory)")
                    val readFailed = runCatching { probeAll(file) }.exceptionOrNull() is IOException
                    check(readFailed, "truncated.zip: full stream read should fail with IOException")
                }
                "corrupt.zip" -> {
                    expect(
                        "corrupt.zip central names (structure readable)",
                        centralNames(file),
                        listOf("m.model3.json", "t0.png", "m.moc3"),
                    )
                    val readFailed = runCatching { probeAll(file) }.exceptionOrNull() is IOException
                    check(readFailed, "corrupt.zip: full stream read should fail (CRC/inflater)")
                }
                "invalid-structure.zip" -> {
                    val probes = probeAll(file)
                    expect("invalid-structure.zip entry names", probes.map { it.name }, listOf("m.model3.json", "t0.png"))
                }
                "no-manifest.zip" -> {
                    val probes = probeAll(file)
                    expect("no-manifest.zip entry names", probes.map { it.name }, listOf("t0.png"))
                }
                "two-manifests.zip" -> {
                    val probes = probeAll(file)
                    val manifests = probes.count { it.name.endsWith(".model3.json", ignoreCase = true) }
                    expect("two-manifests.zip manifest count", manifests, 2)
                }
                "traversal.zip" -> {
                    val names = probeAll(file).map { it.name }
                    check(names.contains("../escape.txt"), "traversal.zip must preserve ../escape.txt, was $names")
                    check(names.contains("/tmp/escape.txt"), "traversal.zip must preserve /tmp/escape.txt, was $names")
                }
                "duplicate.zip" -> {
                    val names = probeAll(file).map { it.name }
                    check(names.size != names.toSet().size, "duplicate.zip must contain an exact duplicate entry name, was $names")
                    val folded = names.map { it.lowercase() }
                    check(folded.size != folded.toSet().size, "duplicate.zip must contain a case-folded duplicate, was $names")
                    check(names.count { it == "t0.png" } == 2, "duplicate.zip must contain t0.png exactly twice, was $names")
                }
                "case-collision.zip" -> {
                    val probes = probeAll(file)
                    expect(
                        "case-collision.zip entry names",
                        probes.map { it.name },
                        listOf("m.model3.json", "m.moc3", "Textures/T0.png", "Textures/t0.png"),
                    )
                    val names = probes.map { it.name }
                    check(names.toSet().size == names.size, "case-collision.zip must contain no exact duplicate entry name, was $names")
                    val folded = names.map { it.lowercase() }
                    check(
                        folded.toSet().size < folded.size,
                        "case-collision.zip must contain a case-folded collision (Textures/T0.png vs Textures/t0.png), was $names",
                    )
                    check(probes.all { it.size > 0L }, "case-collision.zip entries must be non-empty")
                    val manifest = probes.firstOrNull { it.name == "m.model3.json" }?.capture
                    check(
                        manifest != null && manifest.contentEquals(
                            FixtureGenerator.manifestJson("m.moc3", listOf("Textures/t0.png")),
                        ),
                        "case-collision.zip manifest content mismatch",
                    )
                }
                "oversized-entry.zip" -> {
                    val probes = probeAll(file)
                    val big = probes.firstOrNull { it.name == "t0.png" }
                    check(big != null, "oversized-entry.zip must contain t0.png")
                    if (big != null) {
                        expect("oversized-entry.zip t0.png size", big.size, FixtureGenerator.OVERSIZED_ENTRY_BYTES)
                        check(
                            big.size > FixtureGenerator.MAX_ENTRY_BYTES,
                            "oversized-entry.zip t0.png must exceed the 128 MiB per-entry limit",
                        )
                    }
                }
                "many-entries.zip" -> {
                    val probes = probeAll(file)
                    expect("many-entries.zip entry count", probes.size, FixtureGenerator.MANY_ENTRIES_TOTAL)
                }
                "large-valid.zip" -> {
                    val probes = probeAll(file)
                    val big = probes.firstOrNull { it.name == "t0.png" }
                    check(big != null, "large-valid.zip must contain t0.png")
                    if (big != null) {
                        expect("large-valid.zip t0.png size", big.size, FixtureGenerator.LARGE_TEXTURE_BYTES)
                        check(
                            big.size <= FixtureGenerator.MAX_ENTRY_BYTES,
                            "large-valid.zip t0.png must stay within the 128 MiB per-entry limit",
                        )
                    }
                    val total = probes.sumOf { it.size }
                    check(
                        total <= FixtureGenerator.MAX_TOTAL_BYTES,
                        "large-valid.zip total $total must stay within the 512 MiB total limit",
                    )
                    check(probes.filter { it.name != "t0.png" }.all { it.size > 0L }, "large-valid.zip small entries must be non-empty")
                }
                "repeat-source.zip" -> {
                    val expectedHash = sha256Hex(FixtureGenerator.buildValidZipBytes())
                    expect("repeat-source.zip sha256 vs generated valid.zip", sha256Hex(file), expectedHash)
                    val sibling = outputDir.resolve("valid.zip")
                    if (Files.isRegularFile(sibling) && !Files.isSymbolicLink(sibling)) {
                        expect("repeat-source.zip sha256 vs sibling valid.zip", sha256Hex(file), sha256Hex(sibling))
                    }
                }
                else -> failures += "no verifier branch for ${spec.name}"
            }
        } catch (error: Exception) {
            if (error is IOException && (spec.name == "truncated.zip" || spec.name == "corrupt.zip")) {
                failures += "unexpected IOException escaped special-case handling: ${error.javaClass.simpleName}"
            } else {
                failures += "verifier exception ${error.javaClass.simpleName}: ${error.message}"
            }
        }
        return failures
    }

    fun sha256Hex(path: Path): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
