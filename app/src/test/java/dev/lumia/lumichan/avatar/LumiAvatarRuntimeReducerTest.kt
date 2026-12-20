package dev.lumia.lumichan.avatar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LumiAvatarRuntimeReducerTest {
    private fun reduce(
        state: LumiAvatarRuntimeState,
        event: LumiAvatarRuntimeEvent,
    ) = LumiAvatarRuntimeReducer.reduce(state, event)

    @Test
    fun disabledByDefaultAndDoesNotInitialize() {
        val state = LumiAvatarRuntimeState()

        assertEquals(LumiAvatarRuntimeStatus.DISABLED, state.status)
        assertFalse(state.shouldInitialize)
        assertFalse(state.shouldRender)
        assertTrue(state.shouldDispose)
    }

    @Test
    fun enablingWithoutValidatedModelReportsModelMissing() {
        val state = reduce(
            LumiAvatarRuntimeState(),
            LumiAvatarRuntimeEvent.SetEnabled(true),
        )

        assertEquals(LumiAvatarRuntimeStatus.MODEL_MISSING, state.status)
        assertFalse(state.shouldInitialize)
    }

    @Test
    fun modelIsLoadedLazilyOnlyWhenEnabledAndVisible() {
        var state = LumiAvatarRuntimeState()
        state = reduce(state, LumiAvatarRuntimeEvent.SetModelAvailable(true))
        state = reduce(state, LumiAvatarRuntimeEvent.SetEnabled(true))

        assertEquals(LumiAvatarRuntimeStatus.READY_TO_LOAD, state.status)
        assertFalse(state.shouldInitialize)

        state = reduce(state, LumiAvatarRuntimeEvent.SetVisible(true))
        assertTrue(state.shouldInitialize)

        state = reduce(state, LumiAvatarRuntimeEvent.LoadStarted)
        assertEquals(LumiAvatarRuntimeStatus.LOADING, state.status)
        assertFalse(state.shouldInitialize)

        state = reduce(state, LumiAvatarRuntimeEvent.LoadSucceeded)
        assertEquals(LumiAvatarRuntimeStatus.READY, state.status)
        assertTrue(state.shouldRender)
    }

    @Test
    fun readyRendererPausesWhenSurfaceBecomesHidden() {
        var state = readyState()
        assertTrue(state.shouldRender)
        assertFalse(state.shouldPause)

        state = reduce(state, LumiAvatarRuntimeEvent.SetVisible(false))

        assertFalse(state.shouldRender)
        assertTrue(state.shouldPause)
        assertFalse(state.shouldDispose)
    }

    @Test
    fun loadEventsAreIgnoredWhenInitializationWasNotRequested() {
        val initial = LumiAvatarRuntimeState()

        assertSame(initial, reduce(initial, LumiAvatarRuntimeEvent.LoadStarted))
        assertSame(initial, reduce(initial, LumiAvatarRuntimeEvent.LoadSucceeded))
        assertSame(initial, reduce(initial, LumiAvatarRuntimeEvent.LoadFailed))
    }

    @Test
    fun failedLoadCanBeRetriedWithoutLeakingSdkDetails() {
        var state = readyToLoadState()
        state = reduce(state, LumiAvatarRuntimeEvent.LoadStarted)
        state = reduce(state, LumiAvatarRuntimeEvent.LoadFailed)

        assertEquals(LumiAvatarRuntimeStatus.ERROR, state.status)
        assertEquals(
            LumiAvatarRuntimeFailure.INITIALIZATION_FAILED,
            state.failure,
        )
        assertFalse(state.shouldRender)

        state = reduce(state, LumiAvatarRuntimeEvent.Retry)

        assertEquals(LumiAvatarRuntimeStatus.READY_TO_LOAD, state.status)
        assertEquals(null, state.failure)
        assertTrue(state.shouldInitialize)
    }

    @Test
    fun disablingDisposesRendererAndClearsFailure() {
        var state = readyState()
        state = reduce(state, LumiAvatarRuntimeEvent.SetEnabled(false))

        assertEquals(LumiAvatarRuntimeStatus.DISABLED, state.status)
        assertTrue(state.shouldDispose)
        assertFalse(state.shouldRender)
        assertEquals(null, state.failure)
    }

    @Test
    fun removingModelMakesEnabledRuntimeUnavailable() {
        var state = readyState()
        state = reduce(state, LumiAvatarRuntimeEvent.SetModelAvailable(false))

        assertEquals(LumiAvatarRuntimeStatus.MODEL_MISSING, state.status)
        assertTrue(state.shouldDispose)
        assertFalse(state.shouldRender)
    }

    private fun readyToLoadState(): LumiAvatarRuntimeState {
        var state = LumiAvatarRuntimeState()
        state = reduce(state, LumiAvatarRuntimeEvent.SetModelAvailable(true))
        state = reduce(state, LumiAvatarRuntimeEvent.SetEnabled(true))
        state = reduce(state, LumiAvatarRuntimeEvent.SetVisible(true))
        return state
    }

    private fun readyState(): LumiAvatarRuntimeState =
        reduce(readyToLoadState(), LumiAvatarRuntimeEvent.LoadStarted)
            .let { reduce(it, LumiAvatarRuntimeEvent.LoadSucceeded) }
}
