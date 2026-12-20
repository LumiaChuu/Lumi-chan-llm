package dev.lumia.lumichan

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lumia.lumichan.data.LumiPrefKeys
import dev.lumia.lumichan.data.ModelEntry
import dev.lumia.lumichan.data.ModelStorage
import dev.lumia.lumichan.data.lumiDataStore
import dev.lumia.lumichan.gguf.GgufValidator
import dev.lumia.lumichan.gguf.ModelMemoryGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

data class ChatMessage(
    val id: String,
    val text: String,
    val fromUser: Boolean,
)

data class ChatUiState(
    val engineAvailable: Boolean = true,
    val status: String = "Menyiapkan runtime…",
    val statusIsError: Boolean = false,
    val modelName: String? = null,
    val activeModelPath: String? = null,
    val isModelReady: Boolean = false,
    val isGenerating: Boolean = false,
    val isBusy: Boolean = false,
    val importProgress: Float? = null,
    val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    val messages: List<ChatMessage> = listOf(greetingMessage()),
    val historyRecoveryRequired: Boolean = false,
    val historyRecoveryError: String? = null,
    val models: List<ModelEntry> = emptyList(),
    val memories: List<LumiMemory> = emptyList(),
    val mood: LumiMoodState = LumiMoodState(),
    val personality: LumiPersonalityPreferences = LumiPersonalityPreferences(),
    val behaviorState: LumiEmotionalState = LumiEmotionalState(),
    val reminders: List<LumiReminder> = emptyList(),
    val cloudConfigured: Boolean = false,
    val cloudApiSaving: Boolean = false,
    val cloudApiError: String? = null,
    val cloudApiSaveTick: Int = 0,
    val useCloudApi: Boolean = false,
    val cloudProvider: CloudApiProvider = CloudApiProvider.OPENAI,
    val cloudModel: String = CloudApiProvider.OPENAI.defaultModel,
    val cloudBaseUrl: String = CloudApiProvider.OPENAI.defaultBaseUrl,
)

internal const val MAX_GENERATION_TOKENS = 512
private const val MEMORY_MILESTONE_PREFIX = "memory-"
private const val IMPORT_BUFFER_BYTES = 128 * 1024
private const val FREE_SPACE_MARGIN_BYTES = 64L * 1024 * 1024
private const val STREAM_UI_THROTTLE_MS = 40L

internal const val DEFAULT_SYSTEM_PROMPT = LumiPersona.SYSTEM_PROMPT

private data class StartupLoadResult(
    val memories: List<LumiMemory>,
    val relationship: RelationshipProfile,
    val personality: LumiPersonalityPreferences,
    val behavior: LumiEmotionalState,
    val initiative: LumiInitiativeSnapshot,
    val restoredMessages: List<ChatMessage>,
    val historyRecoveryError: String?,
    val reminders: List<LumiReminder>,
)

internal fun greetingMessage(): ChatMessage = ChatMessage(
    id = UUID.randomUUID().toString(),
    text = "Hai! Aku Lumi-chan~ ♡ Senang akhirnya bisa ngobrol sama kamu. Impor model GGUF atau sambungkan Cloud API lewat tombol di atas, nanti aku temani seharian!",
    fromUser = false,
)

/**
 * Owns the chat session state and keeps it in sync with the native runtime.
 *
 * Consistency rule: native llama.cpp keeps inference state in memory only and
 * the upstream binding has no API to restore its KV cache. The encrypted UI
 * transcript is restored on launch; a bounded recent portion is rehydrated into
 * the first prompt after a fresh model load.
 *
 * The model selection, system prompt, approved memories, and active transcript
 * are persisted locally. Explicit new-chat and model-change actions clear the
 * active transcript to keep the UI and native inference context consistent.
 */

/**
 * Safe performance instrumentation. No prompts, API keys, or user content.
 * Categories: cold|warm local, cloud network/provider.
 * Written to LumiDiagnostics log when enabled via diag export.
 */
internal object LumiPerformance {
    private const val MAX_EVENTS = 200
    private val events = mutableListOf<String>()
    private val lock = Any()
    private val valueSanitizer = Regex("[,/\\r\\n]")

    fun record(event: String) {
        synchronized(lock) {
            events.add(event)
            if (events.size > MAX_EVENTS) events.removeAt(0)
        }
    }

    fun export(): String = synchronized(lock) {
        events.joinToString("\n")
    }

    internal fun formatLocal(
        cold: Boolean,
        initMs: Long,
        loadMs: Long,
        prefillMs: Long,
        ttftRawMs: Long,
        ttftVisibleMs: Long,
        totalMs: Long,
        rawPieces: Int,
        visibleChars: Int,
        modelName: String,
        preparationMs: Long = 0L,
        requestTtftVisibleMs: Long = 0L,
        requestTotalMs: Long = totalMs,
        historyRehydrated: Boolean = false,
        promptChars: Int = 0,
    ): String {
        return buildString {
            append("perf_local")
            append(",cold=").append(cold)
            append(",init_ms=").append(initMs)
            append(",load_ms=").append(loadMs)
            append(",prefill_ms=").append(prefillMs)
            append(",ttft_raw_ms=").append(ttftRawMs)
            append(",ttft_vis_ms=").append(ttftVisibleMs)
            append(",total_ms=").append(totalMs)
            append(",prep_ms=").append(preparationMs)
            append(",request_ttft_vis_ms=").append(requestTtftVisibleMs)
            append(",request_total_ms=").append(requestTotalMs)
            append(",history_rehydrated=").append(historyRehydrated)
            append(",prompt_chars=").append(promptChars)
            append(",raw_pieces=").append(rawPieces)
            append(",vis_chars=").append(visibleChars)
            append(",model=").append(sanitizeMetricValue(modelName))
        }
    }

    internal fun formatCloud(
        provider: String,
        model: String,
        connectHeadersMs: Long,
        firstSseMs: Long,
        ttftVisibleMs: Long,
        totalMs: Long,
        httpStatus: Int,
        retries: Int,
        chunks: Int,
        preparationMs: Long = 0L,
        requestTtftVisibleMs: Long = 0L,
        requestTotalMs: Long = totalMs,
        historyRehydrated: Boolean = true,
        promptChars: Int = 0,
    ): String {
        return buildString {
            append("perf_cloud")
            append(",provider=").append(sanitizeMetricValue(provider))
            append(",model=").append(sanitizeMetricValue(model))
            append(",conn_headers_ms=").append(connectHeadersMs)
            append(",first_sse_ms=").append(firstSseMs)
            append(",ttft_vis_ms=").append(ttftVisibleMs)
            append(",total_ms=").append(totalMs)
            append(",prep_ms=").append(preparationMs)
            append(",request_ttft_vis_ms=").append(requestTtftVisibleMs)
            append(",request_total_ms=").append(requestTotalMs)
            append(",history_rehydrated=").append(historyRehydrated)
            append(",prompt_chars=").append(promptChars)
            append(",http=").append(httpStatus)
            append(",retries=").append(retries)
            append(",chunks=").append(chunks)
        }
    }

    private fun sanitizeMetricValue(value: String): String =
        value.replace(valueSanitizer, "_")
}

class LumiChatViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val storage = ModelStorage(appContext)
    private val memoryStore = LumiMemoryStore(appContext)
    private val chatHistoryStore = LumiChatHistoryStore(appContext)
    private val cloudApiKeyStore = CloudApiKeyStore(appContext)
    private val reminderStore = LumiReminderStore(appContext)
    private val androidAssistant = LumiAndroidAssistant(appContext)
    private val personalityStore = LumiPersonalityStore(appContext)
    private val initiativeStore = LumiInitiativeStore(appContext)
    private val relationshipStore = LumiRelationshipStore(appContext)
    private var cloudConfig: CloudApiConfig? = null
    private var cloudEngine: CloudLlmEngine? = null
    private var savedMemories: List<LumiMemory> = emptyList()
    private var relationshipProfile: RelationshipProfile = RelationshipProfile()
    @Volatile
    private var initiativeSnapshot: LumiInitiativeSnapshot = LumiInitiativeSnapshot()
    @Volatile
    private var stateLoaded = false
    private val chatHistoryMutex = Mutex()

    // Startup/model-load timings remain wall-clock durations; request timings use elapsedRealtime.
    private val initStartMs = System.currentTimeMillis()
    private var modelLoadStartMs = 0L

    private val runtime: LocalLlmEngine? = runCatching { LlamaCppEngine(appContext) }.getOrNull()

    private val _uiState = MutableStateFlow(
        ChatUiState(
            engineAvailable = runtime != null,
            status = if (runtime == null) "Roh Lumi belum bisa bangun · periksa logcat" else "Menyiapkan runtime…",
            statusIsError = runtime == null,
            isBusy = runtime != null,
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var runtimeLoaded = false
    private var hasGeneratedSinceModelLoad = false
    private var restoreHistoryOnNextPrompt = false
    private var generationJob: Job? = null
    @Volatile
    private var activeGenerationEngine: LocalLlmEngine? = null
    private var importJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                initialize()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        status = "Gagal menyiapkan runtime: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun sendMessage(text: String) {
        val prompt = text.trim()
        val snapshot = _uiState.value
        if (!stateLoaded) return
        if (snapshot.historyRecoveryRequired) {
            if (prompt.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        status = "Pulihkan riwayat atau mulai chat baru sebelum mengirim pesan.",
                        statusIsError = true,
                    )
                }
            }
            return
        }
        if (prompt.isEmpty() || snapshot.isGenerating || snapshot.isBusy) return

        val requestStartElapsedMs = SystemClock.elapsedRealtime()
        val historyRehydratedAtSend = snapshot.useCloudApi || restoreHistoryOnNextPrompt
        val coldLocalRequest = !snapshot.useCloudApi && !hasGeneratedSinceModelLoad
        val now = System.currentTimeMillis()
        val nextMood = LumiEmotionEngine.analyze(prompt, snapshot.mood, now)
        val nextBehaviorState = LumiBehaviorEngine.transition(
            previous = snapshot.behaviorState,
            context = LumiBehaviorContext(
                userText = prompt,
                recentMessages = snapshot.messages.takeLast(6).map { it.text },
                hasProjectMemory = savedMemories.any {
                    it.category == LumiMemoryCategory.CONTEXTUAL.key
                },
                hasRelationshipMemory = relationshipProfile.meaningfulInteractions > 0 ||
                    savedMemories.any { it.category == LumiMemoryCategory.RELATIONSHIP.key },
                mood = nextMood,
                nowMillis = now,
            ),
            prefs = snapshot.personality,
        )
        _uiState.update {
            it.copy(
                mood = nextMood,
                behaviorState = nextBehaviorState,
            )
        }
        viewModelScope.launch {
            persistMood(nextMood)
            try {
                withContext(Dispatchers.IO) { personalityStore.saveState(nextBehaviorState) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Behavior state save failed", error = e)
            }
        }

        val command = LumiCommandParser.parse(prompt, now)
        if (command != null) {
            recordInitiativeTurn(prompt, now)
            handleCommand(prompt, command)
            return
        }
        applyMeaningfulInteraction(prompt, now)
        recordInitiativeTurn(prompt, now)

        val engine: LocalLlmEngine? = if (snapshot.useCloudApi) cloudEngine else runtime
        // The cloud worker reports transport metrics on its IO coroutine. Keep the
        // snapshot thread-safe and combine it with UI-visible timing after collection.
        val cloudMetricsRef = AtomicReference<CloudLlmEngine.CloudMetrics?>(null)
        if (snapshot.useCloudApi && engine is CloudLlmEngine) {
            engine.onMetrics = { metrics -> cloudMetricsRef.set(metrics) }
        }
        if (engine == null || !snapshot.isModelReady) {
            appendLocalMessages(
                userText = prompt,
                assistantText = "Aku belum bisa mengobrol karena belum ada model yang siap~ Impor model GGUF atau sambungkan Cloud API dulu, ya. Tapi perintah pengingat, alarm, timer, membuka aplikasi, pengaturan, dan tautan tetap bisa kamu pakai, kok! ♡",
                status = "Belum ada model · utilitas Lumi tetap aktif",
                statusIsError = false,
            )
            return
        }

        val previousMessages = snapshot.messages
        val userMessage = ChatMessage(id = UUID.randomUUID().toString(), text = prompt, fromUser = true)
        val assistantId = UUID.randomUUID().toString()
        val placeholder = ChatMessage(id = assistantId, text = "", fromUser = false)

        _uiState.update {
            it.copy(
                messages = it.messages + userMessage + placeholder,
                isGenerating = true,
            )
        }

        activeGenerationEngine = engine
        generationJob = viewModelScope.launch {
            val pendingVisible = StringBuilder()
            var lastUiFlushMs = 0L
            var preparationMs = 0L
            var promptChars = 0
            var inferenceStartElapsedMs = 0L
            var firstRawTokenElapsedMs = 0L
            var firstVisibleUiElapsedMs = 0L
            var rawPieces = 0
            var visibleChars = 0
            var generationSucceeded = false

            fun flushPending() {
                if (pendingVisible.isEmpty()) return
                val chunk = pendingVisible.toString()
                pendingVisible.clear()
                val flushElapsedMs = SystemClock.elapsedRealtime()
                if (firstVisibleUiElapsedMs == 0L) firstVisibleUiElapsedMs = flushElapsedMs
                lastUiFlushMs = flushElapsedMs
                _uiState.update { state ->
                    val updated = state.messages.map { message ->
                        if (message.id == assistantId) message.copy(text = message.text + chunk) else message
                    }
                    state.copy(messages = updated)
                }
            }

            try {
                // Save chat history concurrently; chatHistoryMutex serializes writes so
                // finally's final snapshot always supersedes this early user-turn save.
                viewModelScope.launch { saveChatHistory() }

                val memoryReply = updateMemoryForPrompt(prompt)
                if (memoryReply != null) {
                    _uiState.update { state ->
                        state.copy(messages = state.messages.map { item ->
                            if (item.id == assistantId) item.copy(text = memoryReply) else item
                        })
                    }
                    return@launch
                }
                val memoryContextPrompt = LumiContextBuilder.buildUserPrompt(
                    message = prompt,
                    memories = memoryStore.relevant(savedMemories, prompt),
                    mood = nextMood,
                    behavior = _uiState.value.behaviorState,
                    personality = _uiState.value.personality,
                    relationship = relationshipProfile,
                )
                val contextualPrompt = when {
                    snapshot.useCloudApi ->
                        LumiConversationContextBuilder.buildUserPrompt(previousMessages, memoryContextPrompt)
                    restoreHistoryOnNextPrompt ->
                        LumiConversationContextBuilder.buildUserPrompt(previousMessages, memoryContextPrompt)
                    else -> memoryContextPrompt
                }
                val responseFilter = LumiResponseFilter()
                promptChars = contextualPrompt.length
                inferenceStartElapsedMs = SystemClock.elapsedRealtime()
                preparationMs = inferenceStartElapsedMs - requestStartElapsedMs
                engine.generate(contextualPrompt, MAX_GENERATION_TOKENS).collect { token ->
                    rawPieces++
                    val nowMs = SystemClock.elapsedRealtime()
                    if (firstRawTokenElapsedMs == 0L) firstRawTokenElapsedMs = nowMs
                    val visibleText = responseFilter.append(token)
                    visibleChars += visibleText.length
                    if (visibleText.isNotEmpty()) {
                        pendingVisible.append(visibleText)
                        if (nowMs - lastUiFlushMs >= STREAM_UI_THROTTLE_MS || visibleText.contains('\n')) {
                            flushPending()
                        }
                    }
                }
                val trailingText = responseFilter.finish()
                if (trailingText.isNotEmpty()) {
                    visibleChars += trailingText.length
                    pendingVisible.append(trailingText)
                }
                flushPending()
                generationSucceeded = true
                if (!snapshot.useCloudApi) hasGeneratedSinceModelLoad = true
                restoreHistoryOnNextPrompt = false
            } catch (e: CancellationException) {
                // Preserve already-received visible tokens on explicit stop.
                flushPending()
                // On explicit stop, don't rehydrate history next turn (KV already has partial turn)
                restoreHistoryOnNextPrompt = false
                throw e
            } catch (e: Exception) {
                flushPending()
                if (!snapshot.useCloudApi) runtimeLoaded = false
                val message = e.message ?: e.javaClass.simpleName
                LumiDiagnostics.record(appContext, "Inference failed", error = e)
                _uiState.update { state ->
                    val updated = state.messages.map { item ->
                        if (item.id != assistantId) item
                        else item.copy(text = if (item.text.isEmpty()) "Inference error: $message" else item.text)
                    }
                    state.copy(
                        messages = updated,
                        status = if (snapshot.useCloudApi) "Cloud API error · periksa konfigurasi atau koneksi" else "Inference error · muat ulang model",
                        statusIsError = true,
                        isModelReady = snapshot.useCloudApi,
                    )
                }
            } finally {
                flushPending()
                val requestEndElapsedMs = SystemClock.elapsedRealtime()
                val inferenceTotalMs = if (inferenceStartElapsedMs > 0L) {
                    requestEndElapsedMs - inferenceStartElapsedMs
                } else 0L
                val prefillMs = if (firstRawTokenElapsedMs > 0L && inferenceStartElapsedMs > 0L) {
                    firstRawTokenElapsedMs - inferenceStartElapsedMs
                } else 0L
                val ttftRawMs = prefillMs
                val ttftVisibleMs = if (firstVisibleUiElapsedMs > 0L) {
                    firstVisibleUiElapsedMs - (inferenceStartElapsedMs.takeIf { it > 0L } ?: requestStartElapsedMs)
                } else 0L
                val requestTtftVisibleMs = if (firstVisibleUiElapsedMs > 0L) {
                    firstVisibleUiElapsedMs - requestStartElapsedMs
                } else 0L
                val requestTotalMs = requestEndElapsedMs - requestStartElapsedMs
                if (snapshot.useCloudApi) {
                    cloudMetricsRef.get()?.let { metrics ->
                        recordPerformance(
                            LumiPerformance.formatCloud(
                                provider = snapshot.cloudProvider.displayName,
                                model = snapshot.cloudModel,
                                connectHeadersMs = metrics.connectHeadersMs,
                                firstSseMs = metrics.firstSseMs,
                                ttftVisibleMs = ttftVisibleMs,
                                totalMs = metrics.totalMs,
                                httpStatus = metrics.httpStatus,
                                retries = metrics.retries,
                                chunks = metrics.chunks,
                                preparationMs = preparationMs,
                                requestTtftVisibleMs = requestTtftVisibleMs,
                                requestTotalMs = requestTotalMs,
                                historyRehydrated = historyRehydratedAtSend,
                                promptChars = promptChars,
                            )
                        )
                    }
                } else if (inferenceStartElapsedMs > 0L) {
                    recordPerformance(
                        LumiPerformance.formatLocal(
                            cold = coldLocalRequest,
                            initMs = 0,
                            loadMs = 0,
                            prefillMs = prefillMs,
                            ttftRawMs = ttftRawMs,
                            ttftVisibleMs = ttftVisibleMs,
                            totalMs = inferenceTotalMs,
                            rawPieces = rawPieces,
                            visibleChars = visibleChars,
                            modelName = snapshot.modelName ?: "local",
                            preparationMs = preparationMs,
                            requestTtftVisibleMs = requestTtftVisibleMs,
                            requestTotalMs = requestTotalMs,
                            historyRehydrated = historyRehydratedAtSend,
                            promptChars = promptChars,
                        )
                    )
                }
                if (!snapshot.useCloudApi && generationSucceeded) hasGeneratedSinceModelLoad = true
                withContext(NonCancellable) { saveChatHistory() }
                val currentJob = coroutineContext[Job]
                if (generationJob === currentJob) {
                    generationJob = null
                    activeGenerationEngine = null
                }
                _uiState.update { it.copy(isGenerating = false) }
            }
        }
    }

    private fun appendLocalMessages(
        userText: String,
        assistantText: String,
        status: String,
        statusIsError: Boolean,
    ) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages +
                    ChatMessage(UUID.randomUUID().toString(), userText, fromUser = true) +
                    ChatMessage(UUID.randomUUID().toString(), assistantText, fromUser = false),
                status = status,
                statusIsError = statusIsError,
            )
        }
        viewModelScope.launch { saveChatHistory() }
    }

    private fun handleCommand(prompt: String, command: LumiCommand) {
        val now = System.currentTimeMillis()
        when (command) {
            is LumiCommand.Reminder -> {
                val reminder = LumiReminder(
                    id = UUID.randomUUID().toString(),
                    message = command.message,
                    triggerAtMillis = command.triggerAtMillis,
                    createdAtMillis = now,
                )
                // Move reminder storage + scheduling off main thread
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val updatedReminders = reminderStore.add(reminder)
                        try {
                            LumiReminderScheduler.schedule(appContext, reminder)
                        } catch (scheduleError: Exception) {
                            runCatching { reminderStore.remove(reminder.id) }
                            throw scheduleError
                        }
                        LumiDiagnostics.record(appContext, "Reminder scheduled")
                        val whenText = formatReminderTime(reminder.triggerAtMillis)
                        val replyMsg = "Siap! Aku akan mengingatkanmu pada $whenText tentang \"${reminder.message}\". Jangan lupa ya~ 💕"
                        val statusMsg = "Pengingat Lumi disimpan · $whenText"
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                                reminders = updatedReminders,
                                status = statusMsg,
                                statusIsError = false,
                            )
                        }
                        saveChatHistory()
                    } catch (e: Exception) {
                        val freshReminders = runCatching { reminderStore.loadAll() }.getOrDefault(_uiState.value.reminders)
                        LumiDiagnostics.record(appContext, "Reminder schedule failed", error = e)
                        val replyMsg = "Yabai, pengingatnya belum berhasil aku simpan karena kendala penyimpanan atau izin alarm. Coba lagi sebentar, ya~ 🥺"
                        val statusMsg = "Gagal menyimpan pengingat"
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                                reminders = freshReminders,
                                status = statusMsg,
                                statusIsError = true,
                            )
                        }
                    }
                }
            }
            is LumiCommand.ReminderClarification -> {
                val replyMsg = command.question
                val statusMsg = "Lumi butuh waktu pengingat"
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages +
                            ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                            ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                        status = statusMsg,
                        statusIsError = false,
                    )
                }
                viewModelScope.launch { saveChatHistory() }
            }
            else -> {
                // Move Android assistant execution off main thread
                viewModelScope.launch(Dispatchers.IO) {
                    val result = androidAssistant.execute(command)
                    if (result == null) {
                        val replyMsg = "Aku belum bisa menjalankan perintah itu sekarang, maaf ya~ 🥺"
                        val statusMsg = "Aksi Lumi belum didukung"
                        val statusErr = true
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                                status = statusMsg,
                                statusIsError = statusErr,
                            )
                        }
                    } else {
                        val replyMsg = result.message
                        val statusMsg = if (result.ok) "Aksi Lumi selesai" else "Aksi Lumi belum berhasil"
                        val statusErr = !result.ok
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                                status = statusMsg,
                                statusIsError = statusErr,
                            )
                        }
                    }
                    saveChatHistory()
                }
            }
        }
    }

    fun deleteReminder(id: String) {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    LumiReminderScheduler.cancel(appContext, id)
                    reminderStore.remove(id)
                }
                _uiState.update {
                    it.copy(reminders = updated, status = "Pengingat dihapus", statusIsError = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Reminder delete failed", error = e)
                _uiState.update {
                    it.copy(status = "Gagal menghapus pengingat", statusIsError = true)
                }
            }
        }
    }

    private fun applyMeaningfulInteraction(prompt: String, nowMillis: Long) {
        if (!RelationshipEngine.isMeaningfulInteraction(prompt)) return
        // Explicit memory requests are counted once when the memory is saved.
        if (LumiMemoryStore.matchesExplicitMemoryRequest(prompt)) return
        val updated = RelationshipEngine.apply(
            relationshipProfile,
            RelationshipEvent.MeaningfulInteraction,
            nowMillis,
        )
        if (updated == relationshipProfile) return
        relationshipProfile = updated
        initiativeSnapshot = initiativeSnapshot.copy(hasRelationshipMemory = true)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { relationshipStore.save(updated) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Relationship save failed", error = e)
            }
        }
    }

    private fun recordInitiativeTurn(prompt: String, nowMillis: Long) {
        val state = _uiState.value
        val cleanedPrompt = prompt.replace(Regex("\\s+"), " ").trim().take(80)
        val updated = initiativeSnapshot.copy(
            lastChatAtMillis = nowMillis,
            conversationTopic = cleanedPrompt.takeIf { it.isNotBlank() },
            projectTopic = deriveProjectTopic(savedMemories),
            hasProjectMemory = savedMemories.any {
                it.category == LumiMemoryCategory.CONTEXTUAL.key
            },
            hasRelationshipMemory = relationshipProfile.meaningfulInteractions > 0 ||
                savedMemories.any { it.category == LumiMemoryCategory.RELATIONSHIP.key },
        )
        initiativeSnapshot = updated
        viewModelScope.launch {
            refreshInitiative(state.personality, state.behaviorState, updated, nowMillis)
        }
    }

    private fun deriveProjectTopic(memories: List<LumiMemory>): String? = memories
        .asSequence()
        .filter { LumiMemoryCategory.fromStored(it.category) == LumiMemoryCategory.CONTEXTUAL }
        .map { it.content.replace(Regex("\\s+"), " ").trim().take(60) }
        .firstOrNull { it.isNotBlank() }

    private suspend fun refreshInitiative(
        personality: LumiPersonalityPreferences,
        behaviorState: LumiEmotionalState,
        snapshot: LumiInitiativeSnapshot,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        try {
            withContext(Dispatchers.IO) {
                // Preserve reminder follow-up fields written in the background by LumiReminderReceiver.
                val latestDisk = initiativeStore.loadSnapshot()
                val merged = snapshot.copy(
                    lastReminderMessage = latestDisk.lastReminderMessage,
                    lastReminderAtMillis = latestDisk.lastReminderAtMillis,
                )
                initiativeSnapshot = merged
                LumiInitiativeScheduler.refresh(
                    appContext,
                    personality,
                    behaviorState,
                    merged,
                    nowMillis,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Initiative schedule failed", error = e)
        }
    }

    private suspend fun refreshInitiativeFromState(nowMillis: Long = System.currentTimeMillis()) {
        val state = _uiState.value
        refreshInitiative(state.personality, state.behaviorState, initiativeSnapshot, nowMillis)
    }

    private suspend fun updateRelationshipForMemoryChanges(
        removedMemoryIds: Set<String> = emptySet(),
        clearMemoryMilestones: Boolean = false,
        addedMemory: LumiMemory? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        var updated = relationshipProfile
        if (clearMemoryMilestones) {
            val remaining = updated.milestones.filterNot { it.id.startsWith(MEMORY_MILESTONE_PREFIX) }
            if (remaining.size != updated.milestones.size) {
                updated = updated.copy(
                    milestones = remaining,
                    updatedAtEpochMillis = maxOf(updated.updatedAtEpochMillis, nowMillis),
                )
            }
        } else if (removedMemoryIds.isNotEmpty()) {
            val removedMilestoneIds = removedMemoryIds
                .map { "$MEMORY_MILESTONE_PREFIX$it" }
                .toSet()
            val remaining = updated.milestones.filterNot { it.id in removedMilestoneIds }
            if (remaining.size != updated.milestones.size) {
                updated = updated.copy(
                    milestones = remaining,
                    updatedAtEpochMillis = maxOf(updated.updatedAtEpochMillis, nowMillis),
                )
            }
        }
        if (addedMemory != null) {
            updated = RelationshipEngine.apply(
                updated,
                RelationshipEvent.MeaningfulInteraction,
                nowMillis,
            )
            if (
                LumiMemoryCategory.fromStored(addedMemory.category) == LumiMemoryCategory.EPISODIC &&
                LumiInitiativeEngine.isAchievementMemory(addedMemory.content)
            ) {
                val title = addedMemory.content
                    .replace(Regex("[\\r\\n\\u0000-\\u001f]+"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                    .take(RelationshipMilestone.MAX_TITLE_LENGTH)
                if (title.isNotBlank()) {
                    updated = RelationshipEngine.apply(
                        updated,
                        RelationshipEvent.MilestoneRecorded(
                            RelationshipMilestone(
                                id = "$MEMORY_MILESTONE_PREFIX${addedMemory.id}",
                                title = title,
                                occurredAtEpochMillis = nowMillis,
                            ),
                        ),
                        nowMillis,
                    )
                }
            }
        }
        if (updated == relationshipProfile) return
        relationshipProfile = updated
        try {
            withContext(Dispatchers.IO) { relationshipStore.save(updated) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Relationship save failed", error = e)
        }
    }

    private fun updateInitiativeSnapshotFromMemories(addedMemory: LumiMemory? = null) {
        val projectTopic = deriveProjectTopic(savedMemories)
        val pendingMilestone = addedMemory
            ?.takeIf {
                LumiMemoryCategory.fromStored(it.category) == LumiMemoryCategory.EPISODIC &&
                    LumiInitiativeEngine.isAchievementMemory(it.content)
            }
            ?.content
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(60)
            ?.takeIf { it.isNotBlank() }
            ?: initiativeSnapshot.pendingMilestoneTitle
        initiativeSnapshot = initiativeSnapshot.copy(
            projectTopic = projectTopic,
            pendingMilestoneTitle = pendingMilestone,
            hasProjectMemory = savedMemories.any {
                it.category == LumiMemoryCategory.CONTEXTUAL.key
            },
            hasRelationshipMemory = relationshipProfile.meaningfulInteractions > 0 ||
                savedMemories.any { it.category == LumiMemoryCategory.RELATIONSHIP.key },
        )
    }

    private suspend fun updateMemoryForPrompt(prompt: String): String? {
        val forgetAll = memoryStore.isForgetAllRequest(prompt)
        val forgetQuery = memoryStore.extractForgetQuery(prompt)
        val rememberRequest = memoryStore.isExplicitMemoryRequest(prompt)
        if (!forgetAll && forgetQuery == null && !rememberRequest) return null
        val now = System.currentTimeMillis()

        return try {
            when {
                forgetAll -> {
                    memoryStore.save(emptyList())
                    savedMemories = emptyList()
                    _uiState.update { it.copy(memories = emptyList()) }
                    updateRelationshipForMemoryChanges(clearMemoryMilestones = true, nowMillis = now)
                    updateInitiativeSnapshotFromMemories()
                    refreshInitiativeFromState(now)
                    "Siap, semua memori yang tersimpan sudah aku hapus. 🌸"
                }
                forgetQuery != null -> {
                    val previous = savedMemories
                    val updated = memoryStore.forget(previous, forgetQuery)
                    val removedIds = previous.map { it.id }.toSet() - updated.map { it.id }.toSet()
                    memoryStore.save(updated)
                    savedMemories = updated
                    _uiState.update { it.copy(memories = updated) }
                    updateRelationshipForMemoryChanges(
                        removedMemoryIds = removedIds,
                        nowMillis = now,
                    )
                    updateInitiativeSnapshotFromMemories()
                    refreshInitiativeFromState(now)
                    if (removedIds.isNotEmpty()) "Sudah aku lupakan, ya. ✨"
                    else "Aku tidak menemukan memori tentang itu, jadi tidak ada yang perlu dihapus."
                }
                rememberRequest -> {
                    val candidate = memoryStore.extractExplicitRequest(prompt)
                    if (candidate == null) {
                        "Aku tidak menyimpan catatan itu karena isinya terlalu panjang atau termasuk informasi sensitif. Aku tetap bisa membahasnya di percakapan ini."
                    } else {
                        val updated = memoryStore.upsert(savedMemories, candidate)
                        val stored = updated.firstOrNull {
                            it.id == candidate.id || it.content == candidate.content
                        } ?: candidate
                        memoryStore.save(updated)
                        savedMemories = updated
                        _uiState.update { it.copy(memories = updated) }
                        updateRelationshipForMemoryChanges(addedMemory = stored, nowMillis = now)
                        updateInitiativeSnapshotFromMemories(addedMemory = stored)
                        refreshInitiativeFromState(now)
                        "Siap, aku simpan sebagai memori supaya bisa mengingatnya di obrolan berikutnya. 🌸"
                    }
                }
                else -> null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Memory update failed", error = e)
            _uiState.update {
                it.copy(status = "Memori gagal diperbarui", statusIsError = true)
            }
            "Yabai, aku belum berhasil memperbarui memori karena penyimpanan mengalami kendala. Coba lagi sebentar, ya."
        }
    }

    fun deleteMemory(memoryId: String) {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        viewModelScope.launch {
            try {
                val removed = savedMemories.filter { it.id == memoryId }.map { it.id }.toSet()
                val updated = savedMemories.filterNot { it.id == memoryId }
                memoryStore.save(updated)
                savedMemories = updated
                _uiState.update { it.copy(memories = updated, status = "Memori dihapus", statusIsError = false) }
                updateRelationshipForMemoryChanges(removedMemoryIds = removed)
                updateInitiativeSnapshotFromMemories()
                refreshInitiativeFromState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Memory delete failed", error = e)
                _uiState.update { it.copy(status = "Gagal menghapus memori", statusIsError = true) }
            }
        }
    }

    fun clearMemories() {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        viewModelScope.launch {
            try {
                memoryStore.save(emptyList())
                savedMemories = emptyList()
                _uiState.update { it.copy(memories = emptyList(), status = "Semua memori dihapus", statusIsError = false) }
                updateRelationshipForMemoryChanges(clearMemoryMilestones = true)
                updateInitiativeSnapshotFromMemories()
                refreshInitiativeFromState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Memory clear failed", error = e)
                _uiState.update { it.copy(status = "Gagal menghapus semua memori", statusIsError = true) }
            }
        }
    }

    fun savePersonalityPreferences(preferences: LumiPersonalityPreferences) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating) return
        val normalized = preferences.normalized()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { personalityStore.savePreferences(normalized) }
                _uiState.update {
                    it.copy(
                        personality = normalized,
                        status = "Kepribadian & inisiatif Lumi diperbarui ♡",
                        statusIsError = false,
                    )
                }
                refreshInitiativeFromState()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Personality preference save failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal menyimpan preferensi kepribadian Lumi",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    /** Re-evaluates initiative scheduling, for example after notification permission changes. */
    fun refreshInitiativeSchedule() {
        if (!stateLoaded) return
        viewModelScope.launch { refreshInitiativeFromState() }
    }

    fun stopGeneration() {
        val job = generationJob
        if (job?.isActive == true) {
            activeGenerationEngine?.cancelGeneration()
        }
        job?.cancel()
    }

    fun saveCloudApiConfig(config: CloudApiConfig) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || snapshot.cloudApiSaving) return
        _uiState.update {
            it.copy(
                cloudApiSaving = true,
                cloudApiError = null,
                status = "Menyimpan & memverifikasi API key…",
                statusIsError = false,
            )
        }
        viewModelScope.launch {
            try {
                val effectiveConfig = if (config.apiKey.isBlank()) {
                    val existing = cloudConfig
                    require(existing != null && existing.provider == config.provider) {
                        "Masukkan API key untuk provider yang dipilih."
                    }
                    config.copy(apiKey = existing.apiKey)
                } else {
                    config
                }
                val normalized = effectiveConfig.normalized()
                normalized.validate()
                withContext(Dispatchers.IO) {
                    cloudApiKeyStore.save(normalized)
                    val readBack = cloudApiKeyStore.load()
                    check(readBack == normalized) { "API key gagal dibaca ulang setelah disimpan." }
                }
                cloudConfig = normalized
                cloudEngine = CloudLlmEngine(normalized, _uiState.value.systemPrompt)
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = true }
                LumiDiagnostics.record(appContext, "Cloud API configuration saved")
                _uiState.update {
                    it.copy(
                        cloudConfigured = true,
                        cloudApiSaving = false,
                        cloudApiError = null,
                        cloudApiSaveTick = it.cloudApiSaveTick + 1,
                        useCloudApi = true,
                        cloudProvider = normalized.provider,
                        cloudModel = normalized.model,
                        cloudBaseUrl = normalized.baseUrl,
                        isModelReady = true,
                        modelName = normalized.model,
                        status = "Lumi aktif · cloud ${normalized.provider.displayName} · API key tersimpan & terverifikasi ✓",
                        statusIsError = false,
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(cloudApiSaving = false) }
                throw e
            } catch (e: Exception) {
                val message = e.message ?: "Gagal menyimpan konfigurasi API"
                LumiDiagnostics.record(appContext, "Cloud API configuration failed", error = e)
                _uiState.update {
                    it.copy(
                        cloudApiSaving = false,
                        cloudApiError = message,
                        status = message,
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun selectCloudApi() {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || snapshot.cloudApiSaving) return
        val config = cloudConfig
        if (config == null) {
            _uiState.update {
                it.copy(
                    cloudApiError = "Belum ada API key tersimpan untuk provider cloud.",
                    status = "API key belum tersimpan · buka menu API",
                    statusIsError = true,
                )
            }
            return
        }
        viewModelScope.launch {
            try {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = true }
                _uiState.update {
                    it.copy(
                        useCloudApi = true,
                        cloudApiError = null,
                        isModelReady = true,
                        modelName = config.model,
                        status = "Lumi aktif · cloud ${config.provider.displayName} · API key tersimpan ✓",
                        statusIsError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Cloud API switch failed", error = e)
                _uiState.update {
                    it.copy(
                        cloudApiError = e.message ?: "Gagal beralih ke Cloud API",
                        status = "Gagal beralih ke Cloud API",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun selectLocalModel() {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating) return
        val path = snapshot.activeModelPath?.takeIf { storage.exists(it) }
        if (path == null || runtime == null) {
            viewModelScope.launch {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                _uiState.update {
                    it.copy(
                        useCloudApi = false,
                        isModelReady = false,
                        modelName = null,
                        status = "Pilih atau impor model GGUF agar Lumi bisa menemanimu di perangkat",
                        statusIsError = false,
                    )
                }
            }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    status = if (runtimeLoaded) "Beralih ke mode lokal…" else "Memuat model lokal…",
                    statusIsError = false,
                )
            }
            var error: Throwable? = null
            if (runtimeLoaded) {
                error = try {
                    withContext(Dispatchers.IO) { runtime.resetConversation() }
                    null
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fall back to a full reload if the native context cannot reset cleanly.
                    loadIntoRuntime(path, snapshot.systemPrompt, preserveConversation = true)
                }
            } else {
                error = loadIntoRuntime(path, snapshot.systemPrompt, preserveConversation = true)
            }
            if (error == null) {
                restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        useCloudApi = false,
                        isModelReady = true,
                        modelName = File(path).name,
                        status = "Lumi aktif · mode lokal di perangkat",
                        statusIsError = false,
                    )
                }
            } else {
                val fallbackCloud = cloudConfig != null
                if (fallbackCloud) {
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = true }
                }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        useCloudApi = fallbackCloud,
                        isModelReady = fallbackCloud,
                        modelName = if (fallbackCloud) cloudConfig?.model else it.modelName,
                        status = if (fallbackCloud) {
                            "Model lokal gagal dimuat · kembali ke Cloud API"
                        } else {
                            "Model lokal gagal dimuat: ${error.message ?: error.javaClass.simpleName}"
                        },
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun deleteCloudApiConfig() {
        if (_uiState.value.isBusy || _uiState.value.isGenerating || _uiState.value.cloudApiSaving) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { cloudApiKeyStore.clear() }
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Cloud API delete failed", error = e)
                _uiState.update {
                    it.copy(
                        cloudApiError = e.message ?: "Gagal menghapus API key",
                        status = "Gagal menghapus API key",
                        statusIsError = true,
                    )
                }
                return@launch
            }
            cloudConfig = null
            cloudEngine = null
            try {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Clearing the encrypted key is what matters; mode preference is best effort.
            }
            val localPath = _uiState.value.activeModelPath?.takeIf { storage.exists(it) && runtime != null }
            if (localPath == null) {
                _uiState.update {
                    it.copy(
                        cloudConfigured = false,
                        cloudApiError = null,
                        cloudApiSaving = false,
                        useCloudApi = false,
                        isModelReady = false,
                        modelName = null,
                        status = "API dihapus · pilih model lokal",
                        statusIsError = false,
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    cloudConfigured = false,
                    cloudApiError = null,
                    cloudApiSaving = false,
                    useCloudApi = false,
                    isBusy = true,
                    status = "API dihapus · memuat ulang model lokal…",
                    statusIsError = false,
                )
            }
            val error = loadIntoRuntime(localPath, _uiState.value.systemPrompt, preserveConversation = true)
            if (error == null) {
                restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = true,
                        modelName = File(localPath).name,
                        status = "API dihapus · kembali ke mode lokal",
                        statusIsError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = false,
                        status = "API dihapus · model lokal gagal dimuat: ${error.message ?: error.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun importModel(uri: Uri) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || runtime == null) return

        importJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    importProgress = 0f,
                    status = "Mengimpor dan memvalidasi GGUF…",
                    statusIsError = false,
                )
            }
            var destination: File? = null
            try {
                destination = withContext(Dispatchers.IO) { importToDisk(uri) }
                val imported = destination
                _uiState.update { it.copy(importProgress = null, status = "Memuat ${imported.name}…") }

                val prompt = _uiState.value.systemPrompt
                val previousPath = _uiState.value.activeModelPath
                val loadError = loadIntoRuntime(imported.absolutePath, prompt)

                if (loadError == null) {
                    persistActiveModel(imported.absolutePath)
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                    val models = withContext(Dispatchers.IO) { storage.listModels() }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            useCloudApi = false,
                            isModelReady = true,
                            activeModelPath = imported.absolutePath,
                            modelName = imported.name,
                            messages = listOf(greetingMessage()),
                            status = "Lumi aktif · mode lokal di perangkat",
                            statusIsError = false,
                            models = models,
                        )
                    }
                    return@launch
                }

                // The new file passed header validation but the runtime refused it.
                // Remove it and try to bring the previous model back.
                withContext(Dispatchers.IO) { imported.delete() }
                var rollbackOk = false
                if (previousPath != null && storage.exists(previousPath)) {
                    _uiState.update { it.copy(status = "Gagal memuat model baru · memulihkan model sebelumnya…") }
                    rollbackOk = loadIntoRuntime(previousPath, prompt) == null
                }
                if (rollbackOk) {
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                } else {
                    persistActiveModel(null)
                }
                val fallbackCloud = !rollbackOk && cloudConfig != null
                if (fallbackCloud) {
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = true }
                }
                val errorMessage = loadError.message ?: loadError.javaClass.simpleName
                val models = withContext(Dispatchers.IO) { storage.listModels() }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        useCloudApi = fallbackCloud,
                        isModelReady = rollbackOk || fallbackCloud,
                        activeModelPath = if (rollbackOk) previousPath else null,
                        modelName = when {
                            rollbackOk -> previousPath?.let { path -> File(path).name }
                            fallbackCloud -> cloudConfig?.model
                            else -> null
                        },
                        messages = listOf(greetingMessage()),
                        status = when {
                            rollbackOk -> "Gagal memuat model baru ($errorMessage) · model sebelumnya dipulihkan"
                            fallbackCloud -> "Gagal memuat model baru ($errorMessage) · beralih ke Cloud API"
                            else -> "Gagal memuat model baru: $errorMessage"
                        },
                        statusIsError = true,
                        models = models,
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        importProgress = null,
                        isModelReady = runtimeLoaded,
                        status = if (runtimeLoaded) "Impor dibatalkan · model tetap aktif" else "Impor dibatalkan",
                        statusIsError = false,
                    )
                }
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Model import failed", error = e)
                val models = withContext(Dispatchers.IO) { storage.listModels() }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        importProgress = null,
                        status = "Gagal mengimpor model: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                        models = models,
                    )
                }
            } finally {
                if (importJob === coroutineContext[Job]) importJob = null
            }
        }
    }

    fun cancelImport() {
        if (_uiState.value.importProgress != null) importJob?.cancel()
    }

    fun switchModel(entry: ModelEntry) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || runtime == null) return
        if (!snapshot.useCloudApi && snapshot.activeModelPath == entry.path && snapshot.isModelReady) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(isBusy = true, status = "Memuat ${entry.name}…", statusIsError = false)
            }
            val previousPath = _uiState.value.activeModelPath
            val prompt = _uiState.value.systemPrompt
            val error = loadIntoRuntime(entry.path, prompt)

            if (error == null) {
                persistActiveModel(entry.path)
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                val models = withContext(Dispatchers.IO) { storage.listModels() }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        useCloudApi = false,
                        isModelReady = true,
                        activeModelPath = entry.path,
                        modelName = entry.name,
                        messages = listOf(greetingMessage()),
                        status = "Lumi aktif · mode lokal di perangkat",
                        statusIsError = false,
                        models = models,
                    )
                }
                return@launch
            }

            var rollbackOk = false
            if (previousPath != null && previousPath != entry.path && storage.exists(previousPath)) {
                rollbackOk = loadIntoRuntime(previousPath, prompt) == null
            }
            if (rollbackOk) {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
            } else {
                persistActiveModel(null)
            }
            val fallbackCloud = !rollbackOk && cloudConfig != null
            if (fallbackCloud) {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = true }
            }
            val errorMessage = error.message ?: error.javaClass.simpleName
            val models = withContext(Dispatchers.IO) { storage.listModels() }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    useCloudApi = fallbackCloud,
                    isModelReady = rollbackOk || fallbackCloud,
                    activeModelPath = if (rollbackOk) previousPath else null,
                    modelName = when {
                        rollbackOk -> previousPath?.let { path -> File(path).name }
                        fallbackCloud -> cloudConfig?.model
                        else -> null
                    },
                    messages = listOf(greetingMessage()),
                    status = when {
                        rollbackOk -> "Gagal memuat ${entry.name} ($errorMessage) · model sebelumnya dipulihkan"
                        fallbackCloud -> "Gagal memuat ${entry.name} ($errorMessage) · beralih ke Cloud API"
                        else -> "Gagal memuat ${entry.name}: $errorMessage"
                    },
                    statusIsError = true,
                    models = models,
                )
            }
        }
    }

    fun deleteModel(entry: ModelEntry) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating) return

        viewModelScope.launch {
            val wasStoredActive = snapshot.activeModelPath == entry.path
            val wasActive = !snapshot.useCloudApi && wasStoredActive
            _uiState.update {
                it.copy(isBusy = true, status = "Menghapus ${entry.name}…", statusIsError = false)
            }
            try {
                if (wasActive) {
                    runtimeLoaded = false
                    runtime?.let { engine ->
                        try {
                            withContext(Dispatchers.IO) { engine.unloadModel() }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // Even if native cleanup reports a stale error state, the
                            // file itself can still be removed and the UI reset.
                        }
                    }
                }
                val deleted = withContext(Dispatchers.IO) { storage.delete(entry.path) }
                if (!deleted) throw IOException("File model tidak dapat dihapus.")
                if (wasActive) clearChatHistory()
                if (wasStoredActive) persistActiveModel(null)
                val models = withContext(Dispatchers.IO) { storage.listModels() }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        models = models,
                        isModelReady = if (wasActive) false else it.isModelReady,
                        activeModelPath = if (wasStoredActive) null else it.activeModelPath,
                        modelName = if (wasActive) null else it.modelName,
                        messages = if (wasActive) listOf(greetingMessage()) else it.messages,
                        status = if (wasActive) "Model dihapus · Lumi menunggu model baru" else "Model dihapus: ${entry.name}",
                        statusIsError = false,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Model delete failed", error = e)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        status = "Gagal menghapus model: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    /**
     * Copies the app-private diagnostics log to a user-picked document.
     * The log never contains chat messages, user prompts, or system prompts.
     */
    fun exportDiagnostics(destination: Uri) {
        if (_uiState.value.isBusy) return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { LumiDiagnostics.export(appContext, destination) }
                LumiDiagnostics.record(appContext, "Diagnostics exported")
                _uiState.update { it.copy(status = "Log diagnostik diekspor", statusIsError = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Diagnostics export failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal mengekspor log: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    /**
     * Starts a fresh conversation. Because the native runtime cannot clear its
     * own context, a loaded model is reloaded (fast for small models, honest for
     * context state); with no loaded model only the UI messages are cleared.
     */
    fun retryChatHistoryRestore() {
        val snapshot = _uiState.value
        if (!snapshot.historyRecoveryRequired || snapshot.isBusy || snapshot.isGenerating) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    status = "Mencoba memulihkan riwayat chat…",
                    statusIsError = false,
                )
            }
            try {
                val restoredMessages = chatHistoryStore.load()
                restoreHistoryOnNextPrompt = restoredMessages.any { it.fromUser }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        messages = restoredMessages.ifEmpty { listOf(greetingMessage()) },
                        historyRecoveryRequired = false,
                        historyRecoveryError = null,
                        status = if (restoredMessages.isEmpty()) {
                            "File riwayat terbaca; belum ada percakapan tersimpan."
                        } else {
                            "Riwayat chat berhasil dipulihkan ✓"
                        },
                        statusIsError = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LumiDiagnostics.record(appContext, "Chat history restore retry failed", error = error)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        historyRecoveryRequired = true,
                        historyRecoveryError = error.message ?: error.javaClass.simpleName,
                        status = "Pemulihan gagal; file riwayat lama tetap dipertahankan.",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun discardUnreadableHistoryAndStartNewChat() {
        val snapshot = _uiState.value
        if (!snapshot.historyRecoveryRequired || snapshot.isBusy || snapshot.isGenerating) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isBusy = true,
                    status = "Menyiapkan percakapan baru…",
                    statusIsError = false,
                )
            }
            val cleared = clearChatHistory(explicitUserReset = true)
            if (!cleared) {
                _uiState.update { it.copy(isBusy = false) }
                return@launch
            }
            _uiState.update {
                it.copy(
                    isBusy = false,
                    messages = listOf(greetingMessage()),
                    status = "Riwayat lama diganti atas permintaanmu.",
                    statusIsError = false,
                )
            }
            startNewChat()
        }
    }

    fun startNewChat() {
        val snapshot = _uiState.value
        if (snapshot.historyRecoveryRequired || snapshot.isBusy || snapshot.isGenerating) return
        if (snapshot.useCloudApi && cloudEngine != null) {
            viewModelScope.launch { clearChatHistory() }
            restoreHistoryOnNextPrompt = false
            _uiState.update {
                it.copy(
                    messages = listOf(greetingMessage()),
                    status = "Percakapan cloud baru · ${cloudConfig?.provider?.displayName}",
                    statusIsError = false,
                )
            }
            return
        }
        val path = snapshot.activeModelPath
        if (path == null || !runtimeLoaded || runtime == null) {
            restoreHistoryOnNextPrompt = false
            viewModelScope.launch { clearChatHistory() }
            _uiState.update { it.copy(messages = listOf(greetingMessage())) }
            return
        }

        viewModelScope.launch {
            clearChatHistory()
            _uiState.update {
                it.copy(isBusy = true, status = "Memulai percakapan baru…", statusIsError = false)
            }
            val error = try {
                withContext(Dispatchers.IO) { runtime.resetConversation() }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to reloading the model if fast conversation reset fails.
                loadIntoRuntime(path, snapshot.systemPrompt)
            }
            if (error == null) {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = true,
                        messages = listOf(greetingMessage()),
                        status = "Percakapan baru · model aktif",
                        statusIsError = false,
                    )
                }
            } else {
                persistActiveModel(null)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = false,
                        activeModelPath = null,
                        modelName = null,
                        messages = listOf(greetingMessage()),
                        status = "Gagal memuat ulang model: ${error.message ?: error.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun reloadActiveModel() {
        val snapshot = _uiState.value
        val path = snapshot.activeModelPath ?: return
        if (snapshot.isBusy || snapshot.isGenerating || runtime == null) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(isBusy = true, status = "Memuat ulang model…", statusIsError = false)
            }
            val error = loadIntoRuntime(path, snapshot.systemPrompt)
            if (error == null) {
                appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        useCloudApi = false,
                        isModelReady = true,
                        messages = listOf(greetingMessage()),
                        status = "Model dimuat ulang · percakapan baru",
                        statusIsError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = false,
                        status = "Gagal memuat ulang model: ${error.message ?: error.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun saveSystemPrompt(newPrompt: String) {
        val prompt = newPrompt.trim()
        val snapshot = _uiState.value
        if (prompt.isEmpty() || snapshot.isBusy || snapshot.isGenerating) return
        if (prompt == snapshot.systemPrompt) return

        viewModelScope.launch {
            val previousPrompt = snapshot.systemPrompt
            val activePath = snapshot.activeModelPath
            persistPrompt(prompt)
            _uiState.update { it.copy(systemPrompt = prompt) }

            if (snapshot.useCloudApi) {
                cloudEngine?.updateSystemPrompt(prompt)
                _uiState.update { it.copy(status = "System prompt cloud diperbarui", statusIsError = false) }
                return@launch
            }

            if (activePath == null || !runtimeLoaded || runtime == null) {
                _uiState.update {
                    it.copy(
                        status = if (it.isModelReady) "Prompt Lumi disimpan · berlaku saat model dimuat" else "Prompt Lumi disimpan · belum ada model",
                        statusIsError = false,
                    )
                }
                return@launch
            }

            _uiState.update {
                it.copy(isBusy = true, status = "Memperbarui prompt Lumi…", statusIsError = false)
            }
            val error = try {
                withContext(Dispatchers.IO) { runtime.replaceSystemPrompt(prompt) }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to reloading the model if in-place prompt replacement fails.
                loadIntoRuntime(activePath, prompt)
            }
            if (error == null) {
                clearChatHistory()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = true,
                        messages = listOf(greetingMessage()),
                        status = "Kepribadian Lumi diperbarui · percakapan dimulai ulang",
                        statusIsError = false,
                    )
                }
                return@launch
            }

            // Roll back to the previous prompt if the model rejects the new one.
            persistPrompt(previousPrompt)
            _uiState.update { it.copy(systemPrompt = previousPrompt) }
            val rollbackError = loadIntoRuntime(activePath, previousPrompt)
            if (rollbackError == null) {
                clearChatHistory()
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = true,
                        messages = listOf(greetingMessage()),
                        status = "Prompt Lumi gagal diterapkan (${error.message ?: error.javaClass.simpleName}) · prompt lama dipulihkan",
                        statusIsError = true,
                    )
                }
            } else {
                clearChatHistory()
                persistActiveModel(null)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = false,
                        activeModelPath = null,
                        modelName = null,
                        messages = listOf(greetingMessage()),
                        status = "Gagal memuat ulang model: ${rollbackError.message ?: rollbackError.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            }
        }
    }

    fun resetSystemPrompt() {
        saveSystemPrompt(DEFAULT_SYSTEM_PROMPT)
    }

    private suspend fun initialize() {
        // These stores are independent. Load them concurrently so cold startup
        // does not pay the sum of several unrelated disk/Keystore round trips.
        val startup = coroutineScope {
            val cleanup = async(Dispatchers.IO) { storage.cleanupStaleParts() }
            val memories = async(Dispatchers.IO) {
                runCatching { memoryStore.load() }
                    .onFailure { LumiDiagnostics.record(appContext, "Memory load failed", error = it) }
                    .getOrDefault(emptyList())
            }
            val relationship = async(Dispatchers.IO) {
                runCatching { relationshipStore.load() }
                    .onFailure { LumiDiagnostics.record(appContext, "Relationship memory load failed", error = it) }
                    .getOrDefault(RelationshipProfile())
            }
            val personality = async(Dispatchers.IO) {
                runCatching { personalityStore.loadPreferences() }
                    .onFailure { LumiDiagnostics.record(appContext, "Personality preference load failed", error = it) }
                    .getOrDefault(LumiPersonalityPreferences())
            }
            val behavior = async(Dispatchers.IO) {
                runCatching { personalityStore.loadState() }
                    .onFailure { LumiDiagnostics.record(appContext, "Behavior state load failed", error = it) }
                    .getOrDefault(LumiEmotionalState())
            }
            val initiative = async(Dispatchers.IO) {
                runCatching { initiativeStore.loadSnapshot() }
                    .onFailure { LumiDiagnostics.record(appContext, "Initiative context load failed", error = it) }
                    .getOrDefault(LumiInitiativeSnapshot())
            }
            val history = async(Dispatchers.IO) {
                try {
                    chatHistoryStore.load() to null
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    LumiDiagnostics.record(appContext, "Chat history load failed", error = error)
                    emptyList<ChatMessage>() to (error.message ?: error.javaClass.simpleName)
                }
            }
            val reminders = async(Dispatchers.IO) {
                runCatching { reminderStore.loadAll() }
                    .onFailure { LumiDiagnostics.record(appContext, "Reminder load failed", error = it) }
                    .getOrDefault(emptyList())
            }

            // Cleanup is still completed before model discovery; each store keeps
            // its previous fallback behavior if its own read fails.
            cleanup.await()
            val historyResult = history.await()
            StartupLoadResult(
                memories = memories.await(),
                relationship = relationship.await(),
                personality = personality.await(),
                behavior = behavior.await(),
                initiative = initiative.await(),
                restoredMessages = historyResult.first,
                historyRecoveryError = historyResult.second,
                reminders = reminders.await(),
            )
        }

        savedMemories = startup.memories
        relationshipProfile = startup.relationship
        val loadedPersonality = startup.personality
        val loadedBehavior = startup.behavior
        val restoredMessages = startup.restoredMessages
        val historyRecoveryError = startup.historyRecoveryError
        val loadedReminders = startup.reminders
        initiativeSnapshot = startup.initiative.copy(
            projectTopic = deriveProjectTopic(savedMemories),
            hasProjectMemory = savedMemories.any {
                it.category == LumiMemoryCategory.CONTEXTUAL.key
            },
            hasRelationshipMemory = relationshipProfile.meaningfulInteractions > 0 ||
                savedMemories.any { it.category == LumiMemoryCategory.RELATIONSHIP.key },
        )
        restoreHistoryOnNextPrompt = historyRecoveryError == null &&
            restoredMessages.any { it.fromUser }
        val nowMillis = System.currentTimeMillis()
        val restoredReminders = loadedReminders.filter { it.triggerAtMillis > nowMillis }
        if (restoredReminders.size != loadedReminders.size) {
            runCatching {
                withContext(Dispatchers.IO) { reminderStore.saveAll(restoredReminders) }
            }
                .onFailure { LumiDiagnostics.record(appContext, "Stale reminder cleanup failed", error = it) }
        }
        withContext(Dispatchers.IO) {
            restoredReminders.forEach { reminder ->
                runCatching { LumiReminderScheduler.schedule(appContext, reminder) }
                    .onFailure { LumiDiagnostics.record(appContext, "Reminder reschedule failed", error = it) }
            }
        }
        _uiState.update {
            it.copy(
                memories = savedMemories,
                messages = when {
                    historyRecoveryError != null -> emptyList()
                    restoredMessages.isEmpty() -> listOf(greetingMessage())
                    else -> restoredMessages
                },
                historyRecoveryRequired = historyRecoveryError != null,
                historyRecoveryError = historyRecoveryError,
                reminders = restoredReminders,
                personality = loadedPersonality,
                behaviorState = loadedBehavior,
            )
        }
        stateLoaded = true
        runCatching {
            withContext(Dispatchers.IO) {
                LumiInitiativeScheduler.refresh(
                    appContext,
                    loadedPersonality,
                    loadedBehavior,
                    initiativeSnapshot,
                    nowMillis,
                )
            }
        }.onFailure {
            LumiDiagnostics.record(appContext, "Initiative schedule failed", error = it)
        }
        val prefs = readPrefs()
        val restoredMood = LumiEmotionEngine.restore(
            emotionName = prefs?.get(LumiPrefKeys.MOOD_EMOTION),
            intensity = prefs?.get(LumiPrefKeys.MOOD_INTENSITY),
            reason = prefs?.get(LumiPrefKeys.MOOD_REASON),
            updatedAtMillis = prefs?.get(LumiPrefKeys.MOOD_UPDATED_AT),
            nowMillis = System.currentTimeMillis(),
        )
        _uiState.update { it.copy(mood = restoredMood) }
        if (prefs?.get(LumiPrefKeys.MOOD_EMOTION) != restoredMood.emotion.name ||
            prefs?.get(LumiPrefKeys.MOOD_UPDATED_AT) != restoredMood.updatedAtMillis
        ) {
            persistMood(restoredMood)
        }
        val storedPrompt = prefs?.get(LumiPrefKeys.SYSTEM_PROMPT)
            ?.takeIf { it.isNotBlank() }
        val savedPrompt = when {
            storedPrompt == null -> DEFAULT_SYSTEM_PROMPT
            LumiPersona.isLegacyDefaultPrompt(storedPrompt) -> DEFAULT_SYSTEM_PROMPT
            else -> storedPrompt
        }
        if (savedPrompt != storedPrompt ||
            prefs?.get(LumiPrefKeys.SYSTEM_PROMPT_VERSION) != LumiPersona.VERSION
        ) {
            persistPrompt(savedPrompt)
        }
        val storedPath = prefs?.get(LumiPrefKeys.ACTIVE_MODEL_PATH)
        val savedPath = storedPath?.takeIf { storage.exists(it) }
        val models = withContext(Dispatchers.IO) { storage.listModels() }
        cloudConfig = withContext(Dispatchers.IO) { cloudApiKeyStore.load() }
        cloudEngine = cloudConfig?.let { CloudLlmEngine(it, savedPrompt) }
        val useCloud = prefs?.get(LumiPrefKeys.USE_CLOUD_API) == true && cloudConfig != null

        _uiState.update {
            it.copy(
                cloudConfigured = cloudConfig != null,
                cloudApiSaving = false,
                cloudApiError = null,
                useCloudApi = useCloud,
                cloudProvider = cloudConfig?.provider ?: CloudApiProvider.OPENAI,
                cloudModel = cloudConfig?.model ?: CloudApiProvider.OPENAI.defaultModel,
                cloudBaseUrl = cloudConfig?.baseUrl ?: CloudApiProvider.OPENAI.defaultBaseUrl,
            )
        }

        if (useCloud) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isModelReady = true,
                    systemPrompt = savedPrompt,
                    models = models,
                    activeModelPath = savedPath,
                    modelName = cloudConfig?.model,
                    status = "Lumi aktif · cloud ${cloudConfig?.provider?.displayName} · API key tersimpan ✓",
                    statusIsError = false,
                )
            }
            return
        }

        if (runtime == null) {
            _uiState.update {
                it.copy(
                    isBusy = false,
                    engineAvailable = false,
                    systemPrompt = savedPrompt,
                    models = models,
                    status = "Roh Lumi belum bisa bangun · periksa logcat",
                    statusIsError = true,
                )
            }
            return
        }

        if (savedPath == null) {
            if (storedPath != null) persistActiveModel(null)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isModelReady = false,
                    systemPrompt = savedPrompt,
                    models = models,
                    activeModelPath = null,
                    modelName = null,
                    status = if (models.isEmpty()) {
                        "Lumi siap · belum ada model"
                    } else {
                        "Lumi siap · pilih atau impor model"
                    },
                    statusIsError = false,
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                isBusy = true,
                systemPrompt = savedPrompt,
                models = models,
                activeModelPath = savedPath,
                modelName = File(savedPath).name,
                status = "Memuat model terakhir…",
                statusIsError = false,
            )
        }
        val error = loadIntoRuntime(savedPath, savedPrompt, preserveConversation = true)
        if (error == null) {
            // Keep the transcript restored before model loading. Replacing it with
            // a greeting here made every relaunch appear to erase chat history.
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isModelReady = true,
                    status = "Lumi aktif · mode lokal di perangkat",
                    statusIsError = false,
                )
            }
        } else {
            persistActiveModel(null)
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isModelReady = false,
                    activeModelPath = null,
                    modelName = null,
                    // Keep the decrypted transcript visible even when the model
                    // cannot be loaded; a runtime failure must not look like data loss.
                    status = "Gagal memuat model terakhir (${error.message ?: error.javaClass.simpleName}) · pilih model untuk memuat ulang",
                    statusIsError = true,
                )
            }
        }
    }

    /**
     * Unloads whatever the runtime currently holds and loads [path] with [prompt].
     * Returns null on success or the failure. Callers are responsible for updating
     * UI state; [runtimeLoaded] always reflects what happened here.
     */
    private suspend fun saveChatHistory() {
        try {
            chatHistoryMutex.withLock {
                if (!ChatHistoryRecoveryPolicy.canPersist(_uiState.value.historyRecoveryRequired)) {
                    return@withLock
                }
                chatHistoryStore.save(_uiState.value.messages)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Chat history save failed", error = e)
            _uiState.update { it.copy(status = "Riwayat chat gagal disimpan", statusIsError = true) }
        }
    }

    private suspend fun clearChatHistory(explicitUserReset: Boolean = false): Boolean {
        if (!ChatHistoryRecoveryPolicy.canPersist(
                recoveryRequired = _uiState.value.historyRecoveryRequired,
                explicitUserReset = explicitUserReset,
            )
        ) {
            return false
        }
        return try {
            chatHistoryMutex.withLock {
                if (!ChatHistoryRecoveryPolicy.canPersist(
                        recoveryRequired = _uiState.value.historyRecoveryRequired,
                        explicitUserReset = explicitUserReset,
                    )
                ) {
                    return@withLock false
                }
                chatHistoryStore.save(emptyList())
                restoreHistoryOnNextPrompt = false
                if (explicitUserReset) {
                    _uiState.update {
                        it.copy(
                            historyRecoveryRequired = false,
                            historyRecoveryError = null,
                        )
                    }
                }
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Chat history clear failed", error = e)
            if (explicitUserReset) {
                _uiState.update {
                    it.copy(
                        status = "Riwayat lama belum bisa diganti; file tetap dipertahankan.",
                        statusIsError = true,
                    )
                }
            }
            false
        }
    }

    private fun recordPerformance(event: String) {
        LumiPerformance.record(event)
        viewModelScope.launch(Dispatchers.IO) {
            LumiDiagnostics.record(appContext, event)
        }
    }

    private suspend fun loadIntoRuntime(
        path: String,
        prompt: String,
        preserveConversation: Boolean = false,
    ): Throwable? {
        modelLoadStartMs = System.currentTimeMillis()
        val engine = runtime ?: return IllegalStateException("Native runtime tidak tersedia")
        val modelFile = File(path)
        val preflightError = withContext(Dispatchers.IO) {
            if (!modelFile.isFile) return@withContext IOException("File model tidak ditemukan.")
            modelMemoryError(modelFile.length())?.let { reason ->
                val error = IOException(reason)
                LumiDiagnostics.record(
                    appContext,
                    "Model load blocked by memory guard",
                    error = error,
                    modelFile = modelFile,
                )
                return@withContext error
            }
            null
        }
        if (preflightError != null) return preflightError

        val isCold = !runtimeLoaded
        return try {
            engine.unloadModel()
            engine.loadModel(path, prompt)
            runtimeLoaded = true
            hasGeneratedSinceModelLoad = false
            if (!preserveConversation) clearChatHistory()
            val loadMs = System.currentTimeMillis() - modelLoadStartMs
            val initTotal = System.currentTimeMillis() - initStartMs
            withContext(Dispatchers.IO) {
                LumiDiagnostics.record(appContext, "Model loaded", modelFile = modelFile)
            }
            recordPerformance(
                LumiPerformance.formatLocal(
                    cold = isCold,
                    initMs = initTotal,
                    loadMs = loadMs,
                    prefillMs = 0,
                    ttftRawMs = 0,
                    ttftVisibleMs = 0,
                    totalMs = 0,
                    rawPieces = 0,
                    visibleChars = 0,
                    modelName = modelFile.name,
                )
            )
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            runtimeLoaded = false
            withContext(Dispatchers.IO) {
                LumiDiagnostics.record(appContext, "Model load failed", error = e, modelFile = modelFile)
            }
            e
        }
    }

    private fun modelMemoryError(modelSizeBytes: Long): String? {
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return null
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return ModelMemoryGuard.rejectReason(
            modelSizeBytes = modelSizeBytes,
            totalRamBytes = memoryInfo.totalMem,
            availableRamBytes = memoryInfo.availMem,
        )
    }

    private suspend fun importToDisk(uri: Uri): File {
        val resolver = appContext.contentResolver
        val displayName = queryDisplayName(uri)
        val declaredSize = querySize(uri)
        val destination = storage.uniqueDestination(displayName)
        val temporary = storage.tempFileFor(destination)

        if (declaredSize != null && declaredSize > 0L) {
            modelMemoryError(declaredSize)?.let { throw IOException(it) }
            val usable = storage.freeSpaceBytes()
            if (declaredSize + FREE_SPACE_MARGIN_BYTES > usable) {
                throw IOException(
                    "Ruang penyimpanan tidak cukup. Butuh sekitar ${formatMegabytes(declaredSize + FREE_SPACE_MARGIN_BYTES)}, tersedia ${formatMegabytes(usable)}."
                )
            }
        }

        try {
            var copied = 0L
            var lastPercent = -1
            val buffer = ByteArray(IMPORT_BUFFER_BYTES)
            val inputStream = resolver.openInputStream(uri)
                ?: throw IOException("Tidak dapat membuka file yang dipilih.")
            inputStream.use { input ->
                temporary.outputStream().use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        copied += read
                        if (declaredSize != null && declaredSize > 0L) {
                            val percent = ((copied * 100L) / declaredSize).toInt().coerceIn(0, 100)
                            if (percent != lastPercent && (percent % 2 == 0 || percent == 100)) {
                                lastPercent = percent
                                val progress = percent / 100f
                                _uiState.update { it.copy(importProgress = progress) }
                            }
                        }
                    }
                }
            }
            if (copied == 0L) throw IOException("File kosong.")
            GgufValidator.validate(temporary)
            if (!temporary.renameTo(destination)) {
                throw IOException("Tidak dapat menyelesaikan penyalinan model.")
            }
            return destination
        } catch (e: Throwable) {
            temporary.delete()
            destination.delete()
            throw e
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) cursor.getString(index) else null
                    } else {
                        null
                    }
                }
        }.getOrNull()
    }

    private fun querySize(uri: Uri): Long? {
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (index >= 0 && !cursor.isNull(index)) cursor.getLong(index) else null
                    } else {
                        null
                    }
                }
        }.getOrNull()
    }

    private fun formatMegabytes(bytes: Long): String {
        val megabytes = bytes / (1024L * 1024L)
        return "$megabytes MB"
    }

    private suspend fun readPrefs(): Preferences? = try {
        appContext.lumiDataStore.data.first()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun persistActiveModel(path: String?) {
        try {
            appContext.lumiDataStore.edit { prefs ->
                if (path == null) prefs.remove(LumiPrefKeys.ACTIVE_MODEL_PATH)
                else prefs[LumiPrefKeys.ACTIVE_MODEL_PATH] = path
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Preference persistence is best effort; it must never break chat.
        }
    }

    private suspend fun persistMood(mood: LumiMoodState) {
        try {
            appContext.lumiDataStore.edit { prefs ->
                prefs[LumiPrefKeys.MOOD_EMOTION] = mood.emotion.name
                prefs[LumiPrefKeys.MOOD_INTENSITY] = mood.intensity
                prefs[LumiPrefKeys.MOOD_REASON] = mood.reason.take(160)
                prefs[LumiPrefKeys.MOOD_UPDATED_AT] = mood.updatedAtMillis
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Mood persistence is best effort; it must never break chat.
        }
    }

    private suspend fun persistPrompt(prompt: String) {
        try {
            appContext.lumiDataStore.edit { prefs ->
                prefs[LumiPrefKeys.SYSTEM_PROMPT] = prompt
                prefs[LumiPrefKeys.SYSTEM_PROMPT_VERSION] = LumiPersona.VERSION
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Preference persistence is best effort; it must never break chat.
        }
    }
}
