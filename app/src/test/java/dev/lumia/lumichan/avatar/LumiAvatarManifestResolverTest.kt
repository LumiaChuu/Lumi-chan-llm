package dev.lumia.lumichan.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAvatarManifestResolverTest {
    @Test
    fun resolvesReferencesRelativeToManifestDirectory() {
        val result = resolve(
            "model/hero.model3.json",
            """{"Version":3,"FileReferences":{"Moc":"hero.moc3","Textures":["tex/t0.png","tex/t1.png"],"Physics":"hero.physics3.json"}}""",
        )

        val descriptor = assertResolved(result)
        assertEquals("manifest path must be echoed unchanged", "model/hero.model3.json", descriptor.model3JsonPath)
        assertEquals("moc must be resolved under the manifest directory", "model/hero.moc3", descriptor.moc3Path)
        assertEquals(
            "textures must be resolved under the manifest directory, in order",
            listOf("model/tex/t0.png", "model/tex/t1.png"),
            descriptor.texturePaths,
        )
        assertEquals("model/hero.physics3.json", descriptor.physics3JsonPath)
    }

    @Test
    fun resolvesManifestAtPackageRootWithoutPhysics() {
        val descriptor = assertResolved(
            resolve("a.model3.json", """{"FileReferences":{"Moc":"a.moc3","Textures":["t.png"]}}"""),
        )

        assertEquals("a.moc3", descriptor.moc3Path)
        assertEquals(listOf("t.png"), descriptor.texturePaths)
        assertNull("absent Physics must stay null", descriptor.physics3JsonPath)
    }

    @Test
    fun ignoresEveryOtherManifestKey() {
        val descriptor = assertResolved(
            resolve(
                "a.model3.json",
                """{"Version":3,"Groups":[{"Target":"Parameter","Name":"LipSync","Ids":["X"]}],"HitAreas":[],""" +
                    """"FileReferences":{"Moc":"a.moc3","Textures":["t.png"],"Motions":{"Idle":[{"File":"../../etc/passwd"}]}}}""",
            ),
        )

        assertEquals(
            "motions are out of scope, so their (unsafe) paths must not influence the descriptor",
            listOf("t.png"),
            descriptor.texturePaths,
        )
    }

    @Test
    fun acceptsUtf8ByteOrderMark() {
        val result = resolve("a.model3.json", "\uFEFF" + """{"FileReferences":{"Moc":"a.moc3","Textures":["t.png"]}}""")

        assertResolved(result)
    }

    @Test
    fun missingTexturesResolveToEmptyListSoTheValidatorReportsIt() {
        val descriptor = assertResolved(resolve("a.model3.json", """{"FileReferences":{"Moc":"a.moc3"}}"""))

        assertTrue("validator, not resolver, owns NO_TEXTURES", descriptor.texturePaths.isEmpty())
    }

    @Test
    fun rejectsNonObjectOrMalformedJson() {
        listOf(
            "empty" to "",
            "plain text" to "not json",
            "array root" to "[]",
            "truncated" to """{"FileReferences":{"Moc":"a.moc3""",
            "trailing garbage" to """{"FileReferences":{}} x""",
            "nesting bomb" to "[".repeat(200) + "]".repeat(200),
        ).forEach { (label, text) ->
            assertRejected(label, LumiAvatarManifestFailure.NOT_A_JSON_OBJECT, resolve("a.model3.json", text))
        }
    }

    @Test
    fun rejectsMissingOrWrongTypedMocReference() {
        listOf(
            "no FileReferences" to """{"Version":3}""",
            "FileReferences not an object" to """{"FileReferences":[]}""",
            "no Moc" to """{"FileReferences":{"Textures":["t.png"]}}""",
            "Moc is a number" to """{"FileReferences":{"Moc":3}}""",
            "Moc is null" to """{"FileReferences":{"Moc":null}}""",
        ).forEach { (label, text) ->
            assertRejected(label, LumiAvatarManifestFailure.MISSING_MOC_REFERENCE, resolve("a.model3.json", text))
        }
    }

    @Test
    fun rejectsEveryUnsafeReferenceShape() {
        val unsafe = listOf(
            "parent traversal" to "../outside.moc3",
            "embedded traversal" to "a/../../outside.moc3",
            "absolute path" to "/data/evil.moc3",
            "drive path" to "C:/evil.moc3",
            "drive path without slash" to "c:evil.moc3",
            "backslash" to "a\\b.moc3",
            "dot segment" to "./a.moc3",
            "empty segment" to "a//b.moc3",
            "blank" to "  ",
            "empty" to "",
            "control character" to "a\u0001.moc3",
            "NUL escape" to "a\u0000.moc3",
            "too long" to "a".repeat(600) + ".moc3",
        )
        unsafe.forEach { (label, reference) ->
            val json = """{"FileReferences":{"Moc":${jsonString(reference)},"Textures":["t.png"]}}"""
            assertRejected("Moc: $label", LumiAvatarManifestFailure.INVALID_REFERENCE, resolve("m/a.model3.json", json))

            val textureJson = """{"FileReferences":{"Moc":"a.moc3","Textures":[${jsonString(reference)}]}}"""
            assertRejected("Textures: $label", LumiAvatarManifestFailure.INVALID_REFERENCE, resolve("m/a.model3.json", textureJson))

            val physicsJson = """{"FileReferences":{"Moc":"a.moc3","Textures":["t.png"],"Physics":${jsonString(reference)}}}"""
            assertRejected("Physics: $label", LumiAvatarManifestFailure.INVALID_REFERENCE, resolve("m/a.model3.json", physicsJson))
        }
    }

    @Test
    fun rejectsWrongTypesInsideReferences() {
        listOf(
            "Textures is a string" to """{"FileReferences":{"Moc":"a.moc3","Textures":"t.png"}}""",
            "texture entry is a number" to """{"FileReferences":{"Moc":"a.moc3","Textures":[1]}}""",
            "texture entry is null" to """{"FileReferences":{"Moc":"a.moc3","Textures":[null]}}""",
            "Physics is an object" to """{"FileReferences":{"Moc":"a.moc3","Textures":["t.png"],"Physics":{}}}""",
        ).forEach { (label, text) ->
            assertRejected(label, LumiAvatarManifestFailure.INVALID_REFERENCE, resolve("a.model3.json", text))
        }
    }

    @Test
    fun rejectsAbsurdTextureCount() {
        val textures = (1..65).joinToString(",") { "\"t$it.png\"" }

        assertRejected(
            "65 textures",
            LumiAvatarManifestFailure.TOO_MANY_TEXTURES,
            resolve("a.model3.json", """{"FileReferences":{"Moc":"a.moc3","Textures":[$textures]}}"""),
        )
    }

    // ----------------------------------------------------------------- helpers

    private fun resolve(manifestPath: String, json: String) = LumiAvatarManifestResolver.resolve(manifestPath, json)

    private fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { ch ->
            when {
                ch == '"' -> append("\\\"")
                ch == '\\' -> append("\\\\")
                ch.code < 0x20 -> append("\\u%04x".format(ch.code))
                else -> append(ch)
            }
        }
        append('"')
    }

    private fun assertResolved(result: LumiAvatarManifestResolution): LumiAvatarModelPackageDescriptor {
        assertTrue("Expected Resolved, got $result", result is LumiAvatarManifestResolution.Resolved)
        return (result as LumiAvatarManifestResolution.Resolved).descriptor
    }

    private fun assertRejected(
        label: String,
        expected: LumiAvatarManifestFailure,
        result: LumiAvatarManifestResolution,
    ) {
        assertTrue("[$label] Expected Rejected($expected), got $result", result is LumiAvatarManifestResolution.Rejected)
        assertEquals(
            "[$label] wrong rejection reason; result was $result",
            expected,
            (result as LumiAvatarManifestResolution.Rejected).reason,
        )
    }
}
