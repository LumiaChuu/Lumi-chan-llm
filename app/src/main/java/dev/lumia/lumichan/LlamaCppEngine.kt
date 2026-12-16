package dev.lumia.lumichan

import android.content.Context
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Adapter over the pinned llama.cpp Android binding.
 *
 * The upstream cleanUp() API is synchronous and internally blocks while native
 * resources are released, so it must never run on the main thread.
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
        return engine.sendUserPrompt(prompt, maxTokens)
    }

    override suspend fun unloadModel() {
        val settledState = withTimeout(STATE_TIMEOUT_MS) {
            engine.state.first {
                it is InferenceEngine.State.Initialized ||
                    it is InferenceEngine.State.ModelReady ||
                    it is InferenceEngine.State.Error
            }
        }

        when (settledState) {
            is InferenceEngine.State.Initialized -> return
            is InferenceEngine.State.ModelReady,
            is InferenceEngine.State.Error -> {
                // Upstream cleanUp() performs the actual unload/reset. Waiting
                // for Initialized before calling it would deadlock forever.
                withContext(Dispatchers.IO) {
                    engine.cleanUp()
                }
            }
            else -> error("Unexpected inference state: ${settledState.javaClass.simpleName}")
        }

        val finalState = withTimeout(UNLOAD_TIMEOUT_MS) {
            engine.state.first {
                it is InferenceEngine.State.Initialized ||
                    it is InferenceEngine.State.Error
            }
        }
        if (finalState is InferenceEngine.State.Error) {
            throw finalState.exception
        }
    }

    override fun close() {
        engine.destroy()
    }

    private suspend fun awaitInitialized() {
        val state = withTimeout(STATE_TIMEOUT_MS) {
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
        const val STATE_TIMEOUT_MS = 60_000L
        const val UNLOAD_TIMEOUT_MS = 120_000L
    }
}
