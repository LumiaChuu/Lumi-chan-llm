package dev.lumia.lumichan

import kotlinx.coroutines.flow.Flow

/** App-facing contract. The concrete llama.cpp adapter is a follow-up integration. */
interface LocalLlmEngine {
    suspend fun loadModel(modelPath: String, contextSize: Int, threads: Int)
    fun generate(prompt: String, systemPrompt: String, temperature: Float, maxTokens: Int): Flow<String>
    fun cancelGeneration()
    fun unloadModel()
}

class EngineNotConfiguredException :
    IllegalStateException("Native llama.cpp engine has not been integrated yet.")
