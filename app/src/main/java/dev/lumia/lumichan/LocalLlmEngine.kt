package dev.lumia.lumichan

import kotlinx.coroutines.flow.Flow

/**
 * App-facing contract for the local inference runtime.
 *
 * The current upstream Android binding exposes model loading, a system prompt,
 * token streaming, and cleanup. It does not yet expose context-size, thread-count,
 * or sampling-temperature controls through this public Kotlin API.
 *
 * Note: the upstream engine is a process-wide singleton whose `destroy()` also
 * cancels its internal coroutine scope permanently, so this contract deliberately
 * has no `close()`/`destroy()` operation. Models are switched with [unloadModel].
 */
interface LocalLlmEngine {
    suspend fun loadModel(modelPath: String, systemPrompt: String)
    fun generate(prompt: String, maxTokens: Int = 512): Flow<String>
    suspend fun unloadModel()
}
