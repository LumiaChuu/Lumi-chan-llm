package dev.lumia.lumichan

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout

/**
 * Adapter over the official llama.cpp Android binding.
 *
 * Native initialization is asynchronous inside the upstream library, so model
 * loading waits until its public state reports Initialized.
 */
class LlamaCppEngine(context: Context) : LocalLlmEngine {
    private val engine = AiChat.getInferenceEngine(context.applicationContext)

    override suspend fun loadModel(modelPath: String, systemPrompt: String) {
        require(modelPath.isNotBlank()) { "Model path must not be blank." }
        require(systemPrompt.isNotBlank()) { "System prompt must not be blank." }

        awaitInitialized()
        engine.loadModel(modelPath)
        engine.setSystemPrompt(systemPrompt)
    }

    override fun generate(prompt: String, maxTokens: Int): Flow<String> {
        require(prompt.isNotBlank()) { "Prompt must not be blank." }
        require(maxTokens > 0) { "maxTokens must be greater than zero." }
        // Cancelling collection cancels the upstream token Flow.
        return engine.sendUserPrompt(prompt, maxTokens)
    }

    override suspend fun unloadModel() {
        val current = engine.state.value
        if (current is InferenceEngine.State.Initialized) return

        val settled = engine.state.first {
            it is InferenceEngine.State.ModelReady ||
                it is InferenceEngine.State.Initialized ||
                it is InferenceEngine.State.Error
        }

        if (settled !is InferenceEngine.State.Initialized) {
            engine.cleanUp()
        }
    }

    override fun close() {
        engine.destroy()
    }

    private suspend fun awaitInitialized() {
        val state = withTimeout(INITIALIZATION_TIMEOUT_MS) {
            engine.state.first {
                it is InferenceEngine.State.Initialized ||
                    it is InferenceEngine.State.Error
            }
        }

        if (state is InferenceEngine.State.Error) {
            throw state.exception
        }
    }

    private companion object {
        const val INITIALIZATION_TIMEOUT_MS = 60_000L
    }
}
