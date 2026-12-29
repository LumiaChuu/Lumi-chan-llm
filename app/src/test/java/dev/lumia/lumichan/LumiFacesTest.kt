package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiFacesTest {
    @Test
    fun everyExpressionHasItsOwnFace() {
        val ids = LumiAvatarExpression.entries.map { faceResFor(it) }
        assertTrue(ids.all { it != 0 })
        assertEquals("each expression needs a distinct face", ids.size, ids.toSet().size)
    }
}
