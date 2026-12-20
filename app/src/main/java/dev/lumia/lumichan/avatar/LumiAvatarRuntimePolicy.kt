package dev.lumia.lumichan.avatar

/**
 * Runtime lifecycle states for an optional avatar renderer.
 *
 * This policy is deliberately independent from Android Views, OpenGL, and
 * Live2D types so the chat feature can be tested without a Cubism SDK.
 */
enum class LumiAvatarRuntimeStatus {
    DISABLED,
    MODEL_MISSING,
    READY_TO_LOAD,
    LOADING,
    READY,
    ERROR,
}

/** Safe, renderer-agnostic failure categories; SDK paths/details stay internal. */
enum class LumiAvatarRuntimeFailure {
    INITIALIZATION_FAILED,
}

/**
 * Immutable input/output for the avatar runtime policy.
 *
 * [modelAvailable] must mean that an asset repository has validated a complete,
 * compatible model package. A PNG preview or a partial Cubism folder is not enough.
 */
data class LumiAvatarRuntimeState(
    val enabled: Boolean = false,
    val visible: Boolean = false,
    val modelAvailable: Boolean = false,
    val status: LumiAvatarRuntimeStatus = LumiAvatarRuntimeStatus.DISABLED,
    val failure: LumiAvatarRuntimeFailure? = null,
) {
    /** The host may start model I/O and renderer initialization only when true. */
    val shouldInitialize: Boolean
        get() = enabled &&
            visible &&
            modelAvailable &&
            status == LumiAvatarRuntimeStatus.READY_TO_LOAD

    /** The host may draw frames only while the renderer is ready and visible. */
    val shouldRender: Boolean
        get() = enabled && visible && status == LumiAvatarRuntimeStatus.READY

    /** A ready renderer should pause its frame loop while its surface is hidden. */
    val shouldPause: Boolean
        get() = enabled && !visible && status == LumiAvatarRuntimeStatus.READY

    /** Disabled or unavailable models must not retain renderer resources. */
    val shouldDispose: Boolean
        get() = !enabled || !modelAvailable
}

/** Events emitted by settings, Compose visibility, asset validation, and renderer callbacks. */
sealed interface LumiAvatarRuntimeEvent {
    data class SetEnabled(val enabled: Boolean) : LumiAvatarRuntimeEvent
    data class SetVisible(val visible: Boolean) : LumiAvatarRuntimeEvent
    data class SetModelAvailable(val available: Boolean) : LumiAvatarRuntimeEvent
    data object LoadStarted : LumiAvatarRuntimeEvent
    data object LoadSucceeded : LumiAvatarRuntimeEvent
    data object LoadFailed : LumiAvatarRuntimeEvent
    data object Retry : LumiAvatarRuntimeEvent
}

/**
 * Pure state transition policy. It owns no threads, files, GL surfaces, or SDK
 * objects; the future Android host translates the resulting state into effects.
 */
object LumiAvatarRuntimeReducer {
    fun reduce(
        current: LumiAvatarRuntimeState,
        event: LumiAvatarRuntimeEvent,
    ): LumiAvatarRuntimeState = when (event) {
        is LumiAvatarRuntimeEvent.SetEnabled -> {
            if (event.enabled == current.enabled) {
                current
            } else if (!event.enabled) {
                current.copy(
                    enabled = false,
                    status = LumiAvatarRuntimeStatus.DISABLED,
                    failure = null,
                )
            } else {
                current.copy(
                    enabled = true,
                    status = if (current.modelAvailable) {
                        LumiAvatarRuntimeStatus.READY_TO_LOAD
                    } else {
                        LumiAvatarRuntimeStatus.MODEL_MISSING
                    },
                    failure = null,
                )
            }
        }

        is LumiAvatarRuntimeEvent.SetVisible -> {
            if (event.visible == current.visible) current
            else current.copy(visible = event.visible)
        }

        is LumiAvatarRuntimeEvent.SetModelAvailable -> {
            if (event.available == current.modelAvailable) {
                current
            } else if (!event.available) {
                current.copy(
                    modelAvailable = false,
                    status = if (current.enabled) {
                        LumiAvatarRuntimeStatus.MODEL_MISSING
                    } else {
                        LumiAvatarRuntimeStatus.DISABLED
                    },
                    failure = null,
                )
            } else {
                current.copy(
                    modelAvailable = true,
                    status = if (current.enabled &&
                        current.status == LumiAvatarRuntimeStatus.MODEL_MISSING
                    ) {
                        LumiAvatarRuntimeStatus.READY_TO_LOAD
                    } else {
                        current.status
                    },
                    failure = null,
                )
            }
        }

        LumiAvatarRuntimeEvent.LoadStarted -> {
            if (current.shouldInitialize) {
                current.copy(
                    status = LumiAvatarRuntimeStatus.LOADING,
                    failure = null,
                )
            } else {
                current
            }
        }

        LumiAvatarRuntimeEvent.LoadSucceeded -> {
            if (current.enabled &&
                current.modelAvailable &&
                current.status == LumiAvatarRuntimeStatus.LOADING
            ) {
                current.copy(status = LumiAvatarRuntimeStatus.READY, failure = null)
            } else {
                current
            }
        }

        LumiAvatarRuntimeEvent.LoadFailed -> {
            if (current.status == LumiAvatarRuntimeStatus.LOADING) {
                current.copy(
                    status = LumiAvatarRuntimeStatus.ERROR,
                    failure = LumiAvatarRuntimeFailure.INITIALIZATION_FAILED,
                )
            } else {
                current
            }
        }

        LumiAvatarRuntimeEvent.Retry -> {
            if (current.status != LumiAvatarRuntimeStatus.ERROR) {
                current
            } else {
                current.copy(
                    status = when {
                        !current.enabled -> LumiAvatarRuntimeStatus.DISABLED
                        !current.modelAvailable -> LumiAvatarRuntimeStatus.MODEL_MISSING
                        else -> LumiAvatarRuntimeStatus.READY_TO_LOAD
                    },
                    failure = null,
                )
            }
        }
    }
}
