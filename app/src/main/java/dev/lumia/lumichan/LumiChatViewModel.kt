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
import dev.lumia.lumichan.avatar.LumiAvatarExpression
import dev.lumia.lumichan.avatar.LumiAvatarExpressionMapper
import dev.lumia.lumichan.avatar.LumiAvatarSemanticState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    val chatSessions: List<LumiChatSession> = emptyList(),
    val chatArchiveRecoveryError: String? = null,
    val pendingAgentAction: LumiAgentAction? = null,
    val historyRecoveryRequired: Boolean = false,
    val historyRecoveryError: String? = null,
    val models: List<ModelEntry> = emptyList(),
    val memories: List<LumiMemory> = emptyList(),
    val mood: LumiMoodState = LumiMoodState(),
    val personality: LumiPersonalityPreferences = LumiPersonalityPreferences(),
    val behaviorState: LumiEmotionalState = LumiEmotionalState(),
    val reminders: List<LumiReminder> = emptyList(),
    val notes: List<LumiNote> = emptyList(),
    val morning: MorningSummaryPrefs = MorningSummaryPrefs(),
    val cloudConfigured: Boolean = false,
    val cloudApiSaving: Boolean = false,
    val cloudApiError: String? = null,
    val cloudApiSaveTick: Int = 0,
    val useCloudApi: Boolean = false,
    val adultModeEnabled: Boolean = false,
    val cloudProvider: CloudApiProvider = CloudApiProvider.OPENAI,
    val cloudModel: String = CloudApiProvider.OPENAI.defaultModel,
    val cloudFallbackModel: String = "",
    val closeness: Int = 0,
    /** Heads-up shown when the loaded model is large for this phone; it never blocks loading. */
    val modelWarning: String? = null,
    val awareness: AwarenessPrefs = AwarenessPrefs(),
    val focusRemainingSeconds: Int = 0,
    val focusMinutes: Int = 0,
    val unlockedExpressions: Set<LumiAvatarExpression> = emptySet(),
    /** Short-lived expression (confused/surprised) that overrides the mood face. */
    val transientExpression: LumiAvatarExpression? = null,
    val cloudBaseUrl: String = CloudApiProvider.OPENAI.defaultBaseUrl,
) {
    /** Derived presentation state; never persisted separately from the source mood. */
    val avatarState: LumiAvatarSemanticState
        get() = LumiAvatarExpressionMapper.fromMood(mood)
}

internal const val MAX_GENERATION_TOKENS = 512
private const val MEMORY_MILESTONE_PREFIX = "memory-"
private const val IMPORT_BUFFER_BYTES = 1024 * 1024
private const val FAST_IMPORT_CHUNK_BYTES = 16L * 1024 * 1024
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
    val failedStores: List<String>,
    val memoriesHealthy: Boolean,
    val relationshipHealthy: Boolean,
    val personalityHealthy: Boolean,
    val behaviorHealthy: Boolean,
    val remindersHealthy: Boolean,
    val initiativeHealthy: Boolean,
)

private data class RuntimeLoadOutcome(
    val error: Throwable?,
    val historyCleared: Boolean = true,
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
    // Only the field separator and line breaks can corrupt a key=value log line.
    // "/" must be kept: provider model IDs such as "deepseek/deepseek-chat" are
    // namespaced, and rewriting it made logs show IDs that were never sent.
    private val valueSanitizer = Regex("[,\\r\\n]")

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
    private val chatArchiveStore = LumiChatArchiveStore(appContext)
    private var activeChatSessionId: String = UUID.randomUUID().toString()
    @Volatile private var chatArchiveHealthy: Boolean = true
    private val cloudApiKeyStore = CloudApiKeyStore(appContext)
    private val reminderStore = LumiReminderStore(appContext)
    private val noteStore = LumiNoteStore(appContext)
    private val morningStore = LumiMorningStore(appContext)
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
            notes = runCatching { noteStore.loadAll() }.getOrDefault(emptyList()),
            morning = runCatching { morningStore.load() }.getOrDefault(MorningSummaryPrefs()),
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var runtimeLoaded = false
    private var hasGeneratedSinceModelLoad = false
    private var restoreHistoryOnNextPrompt = false
    private var memoryStorageHealthy = true
    private var relationshipStorageHealthy = true
    private var personalityPreferencesHealthy = true
    private var behaviorStateHealthy = true
    private var initiativeStorageHealthy = true
    private var preferencesLoaded = true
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
                lateNight = LumiBehaviorEngine.isLateNight(now),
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
            if (!PersistenceHealthPolicy.behaviorStateMutationAllowed(behaviorStateHealthy)) return@launch
            try {
                withContext(Dispatchers.IO) { personalityStore.saveState(nextBehaviorState) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Behavior state save failed", error = e)
            }
        }

        val fun1 = LumiFunCommands.handle(
            prompt,
            now,
            java.time.ZoneId.systemDefault(),
            kotlin.random.Random.nextInt(3),
        )
        if (fun1 != null) {
            recordInitiativeTurn(prompt, now)
            when (val change = fun1.nickname) {
                is LumiFunCommands.NicknameChange.Set -> { nickname = change.name; LumiNicknameStore.save(appContext, change.name) }
                LumiFunCommands.NicknameChange.Clear -> { nickname = null; LumiNicknameStore.save(appContext, null) }
                null -> Unit
            }
            fun1.expression?.let { flashExpression(it, 5_000L) }
            viewModelScope.launch { finishLocalReply(prompt, fun1.reply, fun1.status) }
            return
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
            engine.onFallback = { from, to, status ->
                _uiState.update { it.copy(status = "Model utama $from gagal (HTTP $status), memakai cadangan $to", statusIsError = false) }
            }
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
            var proposedAgentAction: LumiAgentAction? = null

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
                    rhythm = rhythmAndDeviceContext(),
                )
                val agentEnabledPrompt = memoryContextPrompt + "\n\n" + LumiAgentProtocol.MODEL_INSTRUCTIONS
                val contextualPrompt = when {
                    snapshot.useCloudApi ->
                        LumiConversationContextBuilder.buildUserPrompt(previousMessages, agentEnabledPrompt)
                    restoreHistoryOnNextPrompt ->
                        LumiConversationContextBuilder.buildUserPrompt(previousMessages, agentEnabledPrompt)
                    else -> agentEnabledPrompt
                }
                val responseFilter = LumiResponseFilter()
                val fullResponse = StringBuilder()
                promptChars = contextualPrompt.length
                inferenceStartElapsedMs = SystemClock.elapsedRealtime()
                preparationMs = inferenceStartElapsedMs - requestStartElapsedMs
                engine.generate(contextualPrompt, MAX_GENERATION_TOKENS).collect { token ->
                    fullResponse.append(token)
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
                val proposal = LumiAgentProtocol.parseResponse(fullResponse.toString())
                proposedAgentAction = proposal.action
                if (proposal.action != null) {
                    val cleaned = LumiResponseFilter.sanitizeComplete(proposal.visibleText)
                    _uiState.update { state ->
                        state.copy(messages = state.messages.map { item ->
                            if (item.id == assistantId) item.copy(text = cleaned.ifBlank { "Aku menyiapkan tindakan untukmu. Periksa detailnya sebelum menyetujui." }) else item
                        })
                    }
                    pendingVisible.clear()
                } else {
                    val trailingText = responseFilter.finish()
                    if (trailingText.isNotEmpty()) {
                        visibleChars += trailingText.length
                        pendingVisible.append(trailingText)
                    }
                    flushPending()
                }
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
                flashExpression(LumiAvatarExpression.CONFUSED)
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
                _uiState.update { state ->
                    state.copy(
                        pendingAgentAction = proposedAgentAction ?: state.pendingAgentAction,
                        status = if (proposedAgentAction != null) "Agent mengusulkan tindakan · menunggu persetujuan" else state.status,
                        statusIsError = if (proposedAgentAction != null) false else state.statusIsError,
                        messages = state.messages.filterNot { message ->
                            ChatSessionPolicy.shouldRemoveAssistantPlaceholder(
                                messageId = message.id,
                                assistantId = assistantId,
                                text = message.text,
                            )
                        },
                    )
                }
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

    private var flashJob: Job? = null

    private fun flashExpression(expression: LumiAvatarExpression, millis: Long = LumiDayRhythm.FLASH_MILLIS) {
        flashJob?.cancel()
        _uiState.update { it.copy(transientExpression = expression) }
        flashJob = viewModelScope.launch {
            delay(millis)
            _uiState.update { it.copy(transientExpression = null) }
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

    private suspend fun finishLocalReply(prompt: String, reply: String, status: String) {
        _uiState.update { state ->
            state.copy(
                messages = state.messages +
                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                    ChatMessage(UUID.randomUUID().toString(), reply, fromUser = false),
                status = status,
                statusIsError = false,
                isBusy = false,
            )
        }
        saveChatHistory()
    }

    /** One "welcome back" line that remembers how the last chat ended; empty when not applicable. */
    private fun continuityMessages(restored: List<ChatMessage>, lastChatAtMillis: Long, nowMillis: Long): List<ChatMessage> {
        if (restored.lastOrNull()?.id?.startsWith(LumiContinuity.ID_PREFIX) == true) return emptyList()
        val text = LumiContinuity.greeting(
            lastUserText = restored.lastOrNull { it.fromUser }?.text,
            lastChatAtMillis = lastChatAtMillis,
            nowMillis = nowMillis,
        ) ?: return emptyList()
        return listOf(ChatMessage(LumiContinuity.ID_PREFIX + UUID.randomUUID(), text, fromUser = false))
    }

    /** A once-a-day greeting for New Year or a "days together" milestone. */
    private fun specialDayMessages(nowMillis: Long): List<ChatMessage> {
        val zone = java.time.ZoneId.systemDefault()
        val key = LumiSpecialDays.dayKey(nowMillis, zone)
        if (LumiExpressionCollection.specialDayShown(appContext) == key) return emptyList()
        val first = relationshipProfile.milestones.minOfOrNull { it.occurredAtEpochMillis }
        val text = LumiSpecialDays.message(nowMillis, zone, first) ?: return emptyList()
        LumiExpressionCollection.markSpecialDayShown(appContext, key)
        return listOf(ChatMessage(UUID.randomUUID().toString(), text, fromUser = false))
    }

    /** Day-rhythm tone plus the opt-in device context (battery, calendar, weather, late-night habit). */
    private suspend fun rhythmAndDeviceContext(): String {
        val now = System.currentTimeMillis()
        val zone = java.time.ZoneId.systemDefault()
        val nightOwl = withContext(Dispatchers.IO) { LumiHabits.recordNow(appContext, now, zone) }
        val device = runCatching {
            LumiAwarenessProvider.build(appContext, _uiState.value.awareness, now, zone, nightOwl)
        }.getOrNull()
        return LumiDayRhythm.instruction(now, zone) +
            (device?.let { "\n\n$it" } ?: "") +
            (LumiNicknameStore.hint(nickname)?.let { "\n\n<panggilan>\n$it\n</panggilan>" } ?: "")
    }

    fun setAwareness(battery: Boolean? = null, calendar: Boolean? = null, weather: Boolean? = null) {
        val current = _uiState.value.awareness
        val updated = current.copy(
            battery = battery ?: current.battery,
            calendar = calendar ?: current.calendar,
            weather = weather ?: current.weather,
        )
        _uiState.update { it.copy(awareness = updated) }
        LumiAwarenessStore.save(appContext, updated)
    }

    private var focusJob: Job? = null

    fun startFocus(minutes: Int) {
        if (minutes <= 0) return
        focusJob?.cancel()
        _uiState.update {
            it.copy(
                focusMinutes = minutes,
                focusRemainingSeconds = minutes * 60,
                messages = it.messages + ChatMessage(UUID.randomUUID().toString(), LumiFocus.startMessage(minutes), fromUser = false),
            )
        }
        focusJob = viewModelScope.launch {
            var left = minutes * 60
            while (left > 0) {
                delay(1_000)
                left -= 1
                _uiState.update { it.copy(focusRemainingSeconds = left) }
            }
            _uiState.update {
                it.copy(
                    focusRemainingSeconds = 0,
                    focusMinutes = 0,
                    messages = it.messages + ChatMessage(UUID.randomUUID().toString(), LumiFocus.doneMessage(minutes), fromUser = false),
                )
            }
            flashExpression(LumiAvatarExpression.LAUGHING, 6_000L)
        }
    }

    fun stopFocus() {
        if (_uiState.value.focusRemainingSeconds <= 0) return
        focusJob?.cancel()
        _uiState.update {
            it.copy(
                focusRemainingSeconds = 0,
                focusMinutes = 0,
                messages = it.messages + ChatMessage(UUID.randomUUID().toString(), LumiFocus.stoppedMessage(), fromUser = false),
            )
        }
    }

    private var nickname: String? = LumiNicknameStore.load(appContext)

    private var pokeCount = 0
    private var lastPokeAt = 0L

    /** Tap on the avatar: a short expression plus a one-line reaction in the status bar. */
    fun pokeAvatar() {
        val now = System.currentTimeMillis()
        pokeCount = LumiPoke.nextCount(pokeCount, lastPokeAt, now)
        lastPokeAt = now
        val reaction = LumiPoke.reaction(pokeCount)
        flashExpression(reaction.expression)
        _uiState.update { it.copy(status = reaction.text, statusIsError = false) }
    }

    /** Called by the UI with the face currently shown; remembers it for the gallery. */
    fun recordExpression(expression: LumiAvatarExpression) {
        if (expression in _uiState.value.unlockedExpressions) return
        val updated = _uiState.value.unlockedExpressions + expression
        _uiState.update { it.copy(unlockedExpressions = updated) }
        LumiExpressionCollection.save(appContext, updated)
    }

    fun setMorningSummary(enabled: Boolean, minuteOfDay: Int) {
        val prefs = MorningSummaryPrefs(enabled, minuteOfDay).normalized()
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    morningStore.save(prefs)
                    LumiMorningScheduler.schedule(appContext, prefs)
                }
                val status = when {
                    !prefs.enabled -> "Ringkasan pagi dimatikan"
                    LumiNotificationHelper.canPostNotifications(appContext) ->
                        "Ringkasan pagi aktif setiap ${MorningSummaryPrefs.formatMinute(prefs.minuteOfDay)} ♡"
                    else -> "Ringkasan pagi aktif, tapi izin notifikasi belum diberikan (buka Pengingat)"
                }
                _uiState.update { it.copy(morning = prefs, status = status, statusIsError = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Morning summary setting failed", error = e)
                _uiState.update { it.copy(status = "Gagal menyimpan pengaturan ringkasan pagi", statusIsError = true) }
            }
        }
    }

    /** Saves text shared into Lumi from another app (Android share sheet). */
    fun addSharedNote(rawText: String) {
        val text = NoteJson.clean(rawText) ?: return
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    noteStore.add(LumiNote(UUID.randomUUID().toString(), text, System.currentTimeMillis(), shared = true))
                }
                _uiState.update { it.copy(notes = updated, status = "Catatan dari berbagi disimpan 📝", statusIsError = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Shared note save failed", error = e)
                _uiState.update { it.copy(status = "Gagal menyimpan catatan yang dibagikan", statusIsError = true) }
            }
        }
    }

    fun deleteNote(id: String) {
        viewModelScope.launch {
            try {
                val updated = withContext(Dispatchers.IO) { noteStore.remove(id) }
                _uiState.update { it.copy(notes = updated, status = "Catatan dihapus", statusIsError = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Note delete failed", error = e)
                _uiState.update { it.copy(status = "Gagal menghapus catatan", statusIsError = true) }
            }
        }
    }

    fun approvePendingAgentAction() {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        val action = _uiState.value.pendingAgentAction ?: return
        _uiState.update { it.copy(pendingAgentAction = null) }
        handleCommand("Aksi agent disetujui: ${action.description}", action.command)
    }

    fun rejectPendingAgentAction() {
        val action = _uiState.value.pendingAgentAction ?: return
        _uiState.update { state ->
            state.copy(
                pendingAgentAction = null,
                messages = state.messages + ChatMessage(
                    UUID.randomUUID().toString(),
                    "Aksi dibatalkan: ${action.title}. Aku tidak menjalankan apa pun.",
                    fromUser = false,
                ),
                status = "Aksi agent dibatalkan",
                statusIsError = false,
            )
        }
        viewModelScope.launch { saveChatHistory() }
    }

    private fun handleCommand(prompt: String, command: LumiCommand) {
        val now = System.currentTimeMillis()
        // Commands mutate multiple stores and the visible transcript. Mark busy
        // synchronously before launching so another send/action cannot race them.
        _uiState.update { it.copy(isBusy = true) }
        when (command) {
            is LumiCommand.Reminder -> {
                val reminder = LumiReminder(
                    id = UUID.randomUUID().toString(),
                    message = command.message,
                    triggerAtMillis = command.triggerAtMillis,
                    createdAtMillis = now,
                    repeat = command.repeat,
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
                        val whenText = formatReminderSchedule(reminder)
                        val replyMsg = if (reminder.repeat == ReminderRepeat.NONE) {
                            "Siap! Aku akan mengingatkanmu pada $whenText tentang \"${reminder.message}\". Jangan lupa ya~ 💕"
                        } else {
                            "Siap! Aku akan mengingatkanmu: $whenText tentang \"${reminder.message}\". Kalau mau dihentikan, hapus lewat daftar Pengingat ya~ 💕"
                        }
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
                    } catch (e: CancellationException) {
                        throw e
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
                        saveChatHistory()
                    } finally {
                        _uiState.update { it.copy(isBusy = false) }
                    }
                }
            }
            is LumiCommand.Note -> {
                viewModelScope.launch {
                    val reply = try {
                        val updated = withContext(Dispatchers.IO) {
                            noteStore.add(LumiNote(UUID.randomUUID().toString(), command.text, now))
                        }
                        _uiState.update { it.copy(notes = updated) }
                        "Sudah kucatat ya~ 📝 (${updated.size} catatan tersimpan)"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LumiDiagnostics.record(appContext, "Note save failed", error = e)
                        "Yabai, catatannya belum berhasil disimpan. Coba lagi sebentar, ya~ 🥺"
                    }
                    finishLocalReply(prompt, reply, "Lumi mencatat")
                }
            }
            LumiCommand.DailySummary -> {
                viewModelScope.launch {
                    val snapshot = _uiState.value
                    val reminders = runCatching { withContext(Dispatchers.IO) { reminderStore.loadAll() } }
                        .getOrDefault(snapshot.reminders)
                    finishLocalReply(
                        prompt,
                        LumiDailySummary.build(reminders, snapshot.notes.size, now),
                        "Ringkasan hari ini",
                    )
                }
            }
            is LumiCommand.ReminderClarification -> {
                val replyMsg = command.question
                flashExpression(LumiAvatarExpression.CONFUSED)
                val statusMsg = "Lumi butuh waktu pengingat"
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages +
                            ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                            ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                        status = statusMsg,
                        statusIsError = false,
                        isBusy = false,
                    )
                }
                viewModelScope.launch { saveChatHistory() }
            }
            else -> {
                // Move Android assistant execution off main thread
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val result = androidAssistant.execute(command)
                        val replyMsg = result?.message
                            ?: "Aku belum bisa menjalankan perintah itu sekarang, maaf ya~ 🥺"
                        val statusMsg = when {
                            result == null -> "Aksi Lumi belum didukung"
                            result.ok -> "Aksi Lumi selesai"
                            else -> "Aksi Lumi belum berhasil"
                        }
                        val statusErr = result?.ok != true
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(UUID.randomUUID().toString(), replyMsg, fromUser = false),
                                status = statusMsg,
                                statusIsError = statusErr,
                            )
                        }
                        saveChatHistory()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        LumiDiagnostics.record(appContext, "Android utility handling failed", error = e)
                        _uiState.update { state ->
                            state.copy(
                                messages = state.messages +
                                    ChatMessage(UUID.randomUUID().toString(), prompt, fromUser = true) +
                                    ChatMessage(
                                        UUID.randomUUID().toString(),
                                        "Yabai, aksi itu gagal aku jalankan karena kendala sistem. Coba lagi sebentar, ya~ 🥺",
                                        fromUser = false,
                                    ),
                                status = "Aksi Lumi gagal dijalankan",
                                statusIsError = true,
                            )
                        }
                        saveChatHistory()
                    } finally {
                        _uiState.update { it.copy(isBusy = false) }
                    }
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
        if (!PersistenceHealthPolicy.relationshipMutationAllowed(relationshipStorageHealthy)) {
            LumiDiagnostics.record(
                appContext,
                "Relationship update skipped because stored profile is unreadable",
            )
            return
        }
        val updated = RelationshipEngine.apply(
            relationshipProfile,
            RelationshipEvent.MeaningfulInteraction,
            nowMillis,
        )
        if (updated == relationshipProfile) return
        val levelBefore = LumiLevel.of(relationshipProfile.closeness).index
        relationshipProfile = updated
        val levelAfter = LumiLevel.of(updated.closeness)
        _uiState.update {
            it.copy(
                closeness = updated.closeness,
                status = if (levelAfter.index > levelBefore) "Level naik: ${levelAfter.name} ♡" else it.status,
            )
        }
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
        if (!PersistenceHealthPolicy.relationshipMutationAllowed(relationshipStorageHealthy)) {
            LumiDiagnostics.record(
                appContext,
                "Relationship memory update skipped because stored profile is unreadable",
            )
            return
        }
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

    private fun memoryMutationAllowedOrWarn(): Boolean {
        if (PersistenceHealthPolicy.memoryMutationAllowed(memoryStorageHealthy)) return true
        LumiDiagnostics.record(
            appContext,
            "Memory mutation blocked because stored memories are unreadable",
        )
        _uiState.update {
            it.copy(
                status = "Data memori lama belum terbaca · perubahan memori ditahan",
                statusIsError = true,
            )
        }
        return false
    }

    private suspend fun updateMemoryForPrompt(prompt: String): String? {
        val forgetAll = memoryStore.isForgetAllRequest(prompt)
        val forgetQuery = memoryStore.extractForgetQuery(prompt)
        val rememberRequest = memoryStore.isExplicitMemoryRequest(prompt)
        if (!forgetAll && forgetQuery == null && !rememberRequest) return null
        if (!memoryMutationAllowedOrWarn()) {
            return "Aku belum bisa mengubah memori karena file memori lama belum berhasil dibaca. Datanya tetap aku simpan apa adanya, ya~ 🥺"
        }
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
        if (!memoryMutationAllowedOrWarn()) return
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
        if (!memoryMutationAllowedOrWarn()) return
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
        if (!PersistenceHealthPolicy.personalityMutationAllowed(personalityPreferencesHealthy)) {
            LumiDiagnostics.record(
                appContext,
                "Personality preference save blocked because stored preferences are unreadable",
            )
            _uiState.update {
                it.copy(
                    status = "Preferensi kepribadian lama belum terbaca · perubahan ditahan",
                    statusIsError = true,
                )
            }
            return
        }
        val normalized = preferences.normalized()
        _uiState.update { it.copy(isBusy = true) }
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
            } finally {
                _uiState.update { it.copy(isBusy = false) }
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
                    val existing = withContext(Dispatchers.IO) {
                        cloudApiKeyStore.load(config.provider)
                    } ?: cloudConfig?.takeIf { it.provider == config.provider }
                    require(existing != null) {
                        "Belum ada API key tersimpan untuk ${config.provider.displayName}. Masukkan API key sekali untuk menyimpan profil ini."
                    }
                    config.copy(apiKey = existing.apiKey)
                } else {
                    config
                }
                val normalized = effectiveConfig.normalized()
                normalized.validate()

                // Verify the exact provider/key/model tuple before replacing the saved profile.
                // A syntactically valid key can still be revoked, expired, or belong to another
                // provider. Never label a profile "verified" based only on local validation.
                when (val verification = CloudConnectionTester.test(normalized)) {
                    CloudConnectionTester.Result.Ok -> Unit
                    is CloudConnectionTester.Result.Failed ->
                        throw IllegalArgumentException("Verifikasi ${normalized.provider.displayName} gagal: ${verification.message}")
                }

                withContext(Dispatchers.IO) {
                    cloudApiKeyStore.save(normalized)
                    val readBack = cloudApiKeyStore.load(normalized.provider)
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
                        cloudFallbackModel = normalized.fallbackModel,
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
                try {
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LumiDiagnostics.record(appContext, "Cloud mode preference clear failed", error = e)
                }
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
            try {
                _uiState.update {
                    it.copy(
                        isBusy = true,
                        status = if (runtimeLoaded) "Beralih ke mode lokal…" else "Memuat model lokal…",
                        statusIsError = false,
                    )
                }
                val outcome = if (runtimeLoaded) {
                    try {
                        withContext(Dispatchers.IO) { runtime.resetConversation() }
                        RuntimeLoadOutcome(error = null)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Fall back to a full reload if the native context cannot reset cleanly.
                        loadIntoRuntime(path, snapshot.systemPrompt, preserveConversation = true)
                    }
                } else {
                    loadIntoRuntime(path, snapshot.systemPrompt, preserveConversation = true)
                }
                val error = outcome.error
                if (error == null) {
                    restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                    _uiState.update {
                        it.copy(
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Local mode switch failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal beralih ke mode lokal: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun deleteCloudApiConfig() {
        if (_uiState.value.isBusy || _uiState.value.isGenerating || _uiState.value.cloudApiSaving) return
        val providerToDelete = _uiState.value.cloudProvider
        viewModelScope.launch {
            val hasOtherProfiles = try {
                withContext(Dispatchers.IO) {
                    cloudApiKeyStore.clear(providerToDelete)
                    cloudApiKeyStore.loadAll().isNotEmpty()
                }
            } catch (e: CancellationException) {
                throw e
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
                        cloudConfigured = hasOtherProfiles,
                        cloudApiError = null,
                        cloudApiSaving = false,
                        useCloudApi = false,
                        isModelReady = false,
                        modelName = null,
                        status = if (hasOtherProfiles) "Profil ${providerToDelete.displayName} dihapus · pilih provider cloud lain" else "Semua profil cloud dihapus · pilih model lokal",
                        statusIsError = false,
                    )
                }
                return@launch
            }
            _uiState.update {
                it.copy(
                    cloudConfigured = hasOtherProfiles,
                    cloudApiError = null,
                    cloudApiSaving = false,
                    useCloudApi = false,
                    isBusy = true,
                    status = if (hasOtherProfiles) "Profil ${providerToDelete.displayName} dihapus · kembali ke mode lokal" else "Semua profil cloud dihapus · memuat ulang model lokal…",
                    statusIsError = false,
                )
            }
            val outcome = loadIntoRuntime(localPath, _uiState.value.systemPrompt, preserveConversation = true)
            val error = outcome.error
            if (error == null) {
                restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = true,
                        modelName = File(localPath).name,
                        status = if (hasOtherProfiles) "Profil dihapus · kembali ke mode lokal, provider lain masih tersimpan" else "Semua profil cloud dihapus · kembali ke mode lokal",
                        statusIsError = false,
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        isModelReady = false,
                        status = "Profil cloud dihapus · model lokal gagal dimuat: ${error.message ?: error.javaClass.simpleName}",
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
                val loadOutcome = loadIntoRuntime(imported.absolutePath, prompt)
                val loadError = loadOutcome.error

                if (loadError == null) {
                    persistActiveModel(imported.absolutePath)
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                    val models = withContext(Dispatchers.IO) { storage.listModels() }
                    restoreHistoryFlagAfterReset(loadOutcome.historyCleared)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(
                                isBusy = false,
                                useCloudApi = false,
                                isModelReady = true,
                                activeModelPath = imported.absolutePath,
                                modelName = imported.name,
                                models = models,
                            ),
                            loadOutcome.historyCleared,
                            "Lumi aktif · mode lokal di perangkat",
                        )
                    }
                    return@launch
                }

                // The new file passed header validation but the runtime refused it.
                // Remove it and try to bring the previous model back.
                withContext(Dispatchers.IO) { imported.delete() }
                var rollbackOk = false
                var rollbackHistoryCleared = false
                if (previousPath != null && storage.exists(previousPath)) {
                    _uiState.update { it.copy(status = "Gagal memuat model baru · memulihkan model sebelumnya…") }
                    val rollbackOutcome = loadIntoRuntime(previousPath, prompt)
                    rollbackOk = rollbackOutcome.error == null
                    rollbackHistoryCleared = rollbackOutcome.historyCleared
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
                val historyCleared = if (rollbackOk) rollbackHistoryCleared else false
                restoreHistoryFlagAfterReset(historyCleared)
                _uiState.update {
                    afterFreshConversation(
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
                            models = models,
                        ),
                        historyCleared,
                        when {
                            rollbackOk -> "Gagal memuat model baru ($errorMessage) · model sebelumnya dipulihkan"
                            fallbackCloud -> "Gagal memuat model baru ($errorMessage) · beralih ke Cloud API"
                            else -> "Gagal memuat model baru: $errorMessage"
                        },
                        baseError = true,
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
        val preserveConversation = ChatSessionPolicy.preserveConversationOnModelSwitch(snapshot.useCloudApi)

        viewModelScope.launch {
            try {
                _uiState.update {
                    it.copy(isBusy = true, status = "Memuat ${entry.name}…", statusIsError = false)
                }
                val previousPath = _uiState.value.activeModelPath
                val prompt = _uiState.value.systemPrompt
                val outcome = loadIntoRuntime(entry.path, prompt, preserveConversation = preserveConversation)
                val error = outcome.error

                if (error == null) {
                    persistActiveModel(entry.path)
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                    val models = withContext(Dispatchers.IO) { storage.listModels() }
                    if (preserveConversation) {
                        restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                        _uiState.update {
                            it.copy(
                                useCloudApi = false,
                                isModelReady = true,
                                activeModelPath = entry.path,
                                modelName = entry.name,
                                status = "Lumi aktif · mode lokal di perangkat",
                                statusIsError = false,
                                models = models,
                            )
                        }
                    } else {
                        restoreHistoryFlagAfterReset(outcome.historyCleared)
                        _uiState.update {
                            afterFreshConversation(
                                it.copy(
                                    useCloudApi = false,
                                    isModelReady = true,
                                    activeModelPath = entry.path,
                                    modelName = entry.name,
                                    models = models,
                                ),
                                outcome.historyCleared,
                                "Lumi aktif · mode lokal di perangkat",
                            )
                        }
                    }
                    return@launch
                }

                var rollbackOk = false
                var rollbackHistoryCleared = false
                if (previousPath != null && previousPath != entry.path && storage.exists(previousPath)) {
                    val rollbackOutcome = loadIntoRuntime(
                        previousPath,
                        prompt,
                        preserveConversation = preserveConversation,
                    )
                    rollbackOk = rollbackOutcome.error == null
                    rollbackHistoryCleared = rollbackOutcome.historyCleared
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
                val baseStatus = when {
                    rollbackOk -> "Gagal memuat ${entry.name} ($errorMessage) · model sebelumnya dipulihkan"
                    fallbackCloud -> "Gagal memuat ${entry.name} ($errorMessage) · beralih ke Cloud API"
                    else -> "Gagal memuat ${entry.name}: $errorMessage"
                }
                val historyCleared = if (rollbackOk) rollbackHistoryCleared else false
                if (preserveConversation) {
                    restoreHistoryOnNextPrompt = _uiState.value.messages.any { it.fromUser }
                    _uiState.update {
                        it.copy(
                            useCloudApi = fallbackCloud,
                            isModelReady = rollbackOk || fallbackCloud,
                            activeModelPath = if (rollbackOk) previousPath else null,
                            modelName = when {
                                rollbackOk -> previousPath?.let { path -> File(path).name }
                                fallbackCloud -> cloudConfig?.model
                                else -> null
                            },
                            status = baseStatus,
                            statusIsError = true,
                            models = models,
                        )
                    }
                } else {
                    restoreHistoryFlagAfterReset(historyCleared)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(
                                useCloudApi = fallbackCloud,
                                isModelReady = rollbackOk || fallbackCloud,
                                activeModelPath = if (rollbackOk) previousPath else null,
                                modelName = when {
                                    rollbackOk -> previousPath?.let { path -> File(path).name }
                                    fallbackCloud -> cloudConfig?.model
                                    else -> null
                                },
                                models = models,
                            ),
                            historyCleared,
                            baseStatus,
                            baseError = true,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Model switch failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal memuat ${entry.name}: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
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
                val historyCleared = if (wasActive) clearChatHistory() else true
                if (wasStoredActive) persistActiveModel(null)
                val models = withContext(Dispatchers.IO) { storage.listModels() }
                if (wasActive) {
                    restoreHistoryFlagAfterReset(historyCleared)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(
                                models = models,
                                isModelReady = false,
                                activeModelPath = null,
                                modelName = null,
                            ),
                            historyCleared,
                            "Model dihapus · Lumi menunggu model baru",
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            models = models,
                            status = "Model dihapus: ${entry.name}",
                            statusIsError = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Model delete failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal menghapus model: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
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

    /** Writes an encrypted backup (memories, relationship, reminders, personality) to [destination]. */
    fun exportBackup(destination: Uri, password: CharArray) {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            try {
                val unhealthy = !memoryStorageHealthy || !relationshipStorageHealthy || !personalityPreferencesHealthy
                if (unhealthy) {
                    throw LumiBackupException("Sebagian data Lumi belum terbaca, jadi cadangan ditahan agar isinya tidak kurang.")
                }
                val snapshot = _uiState.value
                withContext(Dispatchers.IO) {
                    val reminders = try {
                        reminderStore.loadAll()
                    } catch (error: IOException) {
                        throw LumiBackupException("Pengingat belum terbaca, jadi cadangan ditahan.", error)
                    }
                    val version = runCatching {
                        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName
                    }.getOrNull() ?: "?"
                    val plain = LumiBackupCodec.encode(
                        LumiBackup(
                            createdAtMillis = System.currentTimeMillis(),
                            appVersion = version,
                            memories = savedMemories,
                            relationship = relationshipProfile,
                            reminders = reminders,
                            personality = snapshot.personality,
                        ),
                    )
                    val encrypted = LumiBackupCrypto.encrypt(plain, password)
                    val stream = appContext.contentResolver.openOutputStream(destination, "wt")
                        ?: throw IOException("Tidak dapat menulis ke lokasi yang dipilih.")
                    stream.use { it.write(encrypted) }
                }
                LumiDiagnostics.record(appContext, "Backup exported")
                _uiState.update { it.copy(status = "Cadangan terenkripsi disimpan ♡", statusIsError = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: LumiBackupException) {
                _uiState.update { it.copy(status = e.message ?: "Cadangan gagal dibuat", statusIsError = true) }
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Backup export failed", error = e)
                _uiState.update {
                    it.copy(status = "Gagal membuat cadangan: ${e.message ?: e.javaClass.simpleName}", statusIsError = true)
                }
            } finally {
                password.fill('\u0000')
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    /**
     * Restores a backup by merging it into current data (newer memories win, nothing is deleted).
     * Personality preferences from the backup replace the current ones.
     */
    fun importBackup(source: Uri, password: CharArray) {
        if (_uiState.value.isBusy || _uiState.value.isGenerating) return
        _uiState.update { it.copy(isBusy = true) }
        viewModelScope.launch {
            try {
                val unhealthy = !memoryStorageHealthy || !relationshipStorageHealthy || !personalityPreferencesHealthy
                if (unhealthy) {
                    throw LumiBackupException("Sebagian data Lumi belum terbaca, jadi pemulihan ditahan agar data lama tidak tertimpa.")
                }
                val result = withContext(Dispatchers.IO) {
                    val bytes = appContext.contentResolver.openInputStream(source)?.use { input ->
                        input.readNBytesBounded(LumiBackupCrypto.MAX_BACKUP_BYTES)
                    } ?: throw IOException("Tidak dapat membuka berkas cadangan.")
                    val backup = LumiBackupCodec.decode(LumiBackupCrypto.decrypt(bytes, password))
                    val currentReminders = try {
                        reminderStore.loadAll()
                    } catch (error: IOException) {
                        throw LumiBackupException("Pengingat belum terbaca, jadi pemulihan ditahan.", error)
                    }
                    val now = System.currentTimeMillis()
                    val memories = LumiBackupMerge.memories(savedMemories, backup.memories)
                    val relationship = LumiBackupMerge.relationship(relationshipProfile, backup.relationship)
                    val reminders = LumiBackupMerge.reminders(currentReminders, backup.reminders, now)
                    val personality = backup.personality.normalized()
                    memoryStore.save(memories)
                    relationshipStore.save(relationship)
                    reminderStore.saveAll(reminders)
                    personalityStore.savePreferences(personality)
                    val added = reminders.filter { merged -> currentReminders.none { it.id == merged.id } }
                    RestoreResult(memories, relationship, reminders, personality, added, backup.memories.size)
                }
                savedMemories = result.memories
                relationshipProfile = result.relationship
                result.addedReminders.forEach { LumiReminderScheduler.schedule(appContext, it) }
                _uiState.update {
                    it.copy(
                        memories = result.memories,
                        reminders = result.reminders,
                        personality = result.personality,
                        status = "Cadangan dipulihkan: ${result.backupMemoryCount} memori dibaca, " +
                            "${result.addedReminders.size} pengingat ditambahkan ♡",
                        statusIsError = false,
                    )
                }
                updateInitiativeSnapshotFromMemories()
                refreshInitiativeFromState()
                LumiDiagnostics.record(appContext, "Backup restored")
            } catch (e: CancellationException) {
                throw e
            } catch (e: LumiBackupException) {
                _uiState.update { it.copy(status = e.message ?: "Cadangan gagal dipulihkan", statusIsError = true) }
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Backup restore failed", error = e)
                _uiState.update {
                    it.copy(status = "Gagal memulihkan cadangan: ${e.message ?: e.javaClass.simpleName}", statusIsError = true)
                }
            } finally {
                password.fill('\u0000')
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    private class RestoreResult(
        val memories: List<LumiMemory>,
        val relationship: RelationshipProfile,
        val reminders: List<LumiReminder>,
        val personality: LumiPersonalityPreferences,
        val addedReminders: List<LumiReminder>,
        val backupMemoryCount: Int,
    )

    private fun java.io.InputStream.readNBytesBounded(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val read = read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            if (out.size() > limit) throw LumiBackupException("File terlalu besar untuk berkas cadangan Lumi.")
        }
        return out.toByteArray()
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
        _uiState.update {
            it.copy(
                isBusy = true,
                status = "Menyiapkan percakapan baru…",
                statusIsError = false,
            )
        }
        viewModelScope.launch {
            try {
                if (!clearChatHistory(explicitUserReset = true)) return@launch
                activeChatSessionId = UUID.randomUUID().toString()
                resetRuntimeForNewChat()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "New chat failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal memulai percakapan baru: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun startNewChat() {
        val snapshot = _uiState.value
        if (snapshot.historyRecoveryRequired || snapshot.isBusy || snapshot.isGenerating) return
        _uiState.update {
            it.copy(
                isBusy = true,
                status = "Memulai percakapan baru…",
                statusIsError = false,
            )
        }
        viewModelScope.launch {
            try {
                if (!archiveCurrentConversation()) {
                    _uiState.update { it.copy(status = "Arsip chat gagal disimpan; percakapan lama tetap aktif.", statusIsError = true) }
                    return@launch
                }
                if (!clearChatHistory()) {
                    _uiState.update {
                        it.copy(
                            status = "Gagal memulai percakapan baru; riwayat lama dipertahankan.",
                            statusIsError = true,
                        )
                    }
                    return@launch
                }
                resetRuntimeForNewChat()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "New chat failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal memulai percakapan baru: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    /**
     * Assumes the persisted transcript was already cleared by the caller.
     * Resets the cloud/local runtime as needed and presents the greeting only
     * after every prior step succeeded.
     */
    private suspend fun resetRuntimeForNewChat() {
        val current = _uiState.value
        if (current.useCloudApi && cloudEngine != null) {
            restoreHistoryOnNextPrompt = false
            _uiState.update {
                it.copy(
                    messages = listOf(greetingMessage()),
                    status = "Percakapan cloud baru · ${cloudConfig?.provider?.displayName ?: it.cloudProvider.displayName}",
                    statusIsError = false,
                )
            }
            return
        }
        val path = current.activeModelPath
        if (path == null || !runtimeLoaded || runtime == null) {
            restoreHistoryOnNextPrompt = false
            _uiState.update {
                it.copy(
                    messages = listOf(greetingMessage()),
                    status = "Percakapan baru",
                    statusIsError = false,
                )
            }
            return
        }
        val outcome = try {
            withContext(Dispatchers.IO) { runtime.resetConversation() }
            RuntimeLoadOutcome(error = null)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Fall back to reloading the model if fast conversation reset fails.
            loadIntoRuntime(path, current.systemPrompt)
        }
        if (outcome.error == null) {
            restoreHistoryOnNextPrompt = false
            _uiState.update {
                it.copy(
                    isModelReady = true,
                    messages = listOf(greetingMessage()),
                    status = "Percakapan baru · model aktif",
                    statusIsError = false,
                )
            }
        } else {
            persistActiveModel(null)
            restoreHistoryOnNextPrompt = false
            _uiState.update {
                it.copy(
                    isModelReady = false,
                    activeModelPath = null,
                    modelName = null,
                    messages = listOf(greetingMessage()),
                    status = "Gagal memuat ulang model: ${outcome.error.message ?: outcome.error.javaClass.simpleName}",
                    statusIsError = true,
                )
            }
        }
    }

    fun reloadActiveModel() {
        val snapshot = _uiState.value
        val path = snapshot.activeModelPath ?: return
        if (snapshot.isBusy || snapshot.isGenerating || runtime == null) return

        _uiState.update {
            it.copy(isBusy = true, status = "Memuat ulang model…", statusIsError = false)
        }
        viewModelScope.launch {
            try {
                val outcome = loadIntoRuntime(path, snapshot.systemPrompt)
                val loadError = outcome.error
                if (loadError == null) {
                    appContext.lumiDataStore.edit { it[LumiPrefKeys.USE_CLOUD_API] = false }
                    restoreHistoryFlagAfterReset(outcome.historyCleared)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(useCloudApi = false, isModelReady = true),
                            outcome.historyCleared,
                            "Model dimuat ulang · percakapan baru",
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isModelReady = false,
                            status = "Gagal memuat ulang model: ${loadError.message ?: loadError.javaClass.simpleName}",
                            statusIsError = true,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Model reload failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal memuat ulang model: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun setAdultModeEnabled(enabled: Boolean) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || snapshot.adultModeEnabled == enabled) return
        viewModelScope.launch {
            appContext.lumiDataStore.edit { it[LumiPrefKeys.ADULT_MODE_ENABLED] = enabled }
            _uiState.update { it.copy(adultModeEnabled = enabled) }
            saveSystemPrompt(LumiAdultMode.apply(LumiAdultMode.removeInstructions(snapshot.systemPrompt), enabled))
        }
    }
    fun saveSystemPrompt(newPrompt: String) {
        val prompt = newPrompt.trim()
        val snapshot = _uiState.value
        if (prompt.isEmpty() || snapshot.isBusy || snapshot.isGenerating) return
        if (prompt == snapshot.systemPrompt) return

        _uiState.update {
            it.copy(isBusy = true, status = "Menyimpan prompt Lumi…", statusIsError = false)
        }
        viewModelScope.launch {
            try {
                val previousPrompt = snapshot.systemPrompt
                val activePath = snapshot.activeModelPath
                if (!persistPrompt(prompt)) {
                    _uiState.update {
                        it.copy(
                            status = "Gagal menyimpan system prompt ke penyimpanan lokal",
                            statusIsError = true,
                        )
                    }
                    return@launch
                }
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
                    it.copy(status = "Memperbarui prompt Lumi…", statusIsError = false)
                }
                val outcome = try {
                    withContext(Dispatchers.IO) { runtime.replaceSystemPrompt(prompt) }
                    val cleared = clearChatHistory()
                    RuntimeLoadOutcome(error = null, historyCleared = cleared)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fall back to reloading the model if in-place prompt replacement fails.
                    loadIntoRuntime(activePath, prompt)
                }
                val outcomeError = outcome.error
                if (outcomeError == null) {
                    restoreHistoryFlagAfterReset(outcome.historyCleared)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(isModelReady = true),
                            outcome.historyCleared,
                            "Kepribadian Lumi diperbarui · percakapan dimulai ulang",
                        )
                    }
                    return@launch
                }

                // Roll back to the previous prompt if the model rejects the new one.
                val rollbackPersisted = persistPrompt(previousPrompt)
                _uiState.update { it.copy(systemPrompt = previousPrompt) }
                val rollbackOutcome = loadIntoRuntime(activePath, previousPrompt)
                val rollbackError = rollbackOutcome.error
                restoreHistoryFlagAfterReset(rollbackOutcome.historyCleared)
                if (rollbackError == null) {
                    val baseStatus = "Prompt Lumi gagal diterapkan (${outcomeError.message ?: outcomeError.javaClass.simpleName}) · prompt lama dipulihkan" +
                        if (rollbackPersisted) "" else " (namun gagal disimpan ke preferensi)"
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(isModelReady = true),
                            rollbackOutcome.historyCleared,
                            baseStatus,
                            baseError = true,
                        )
                    }
                } else {
                    persistActiveModel(null)
                    _uiState.update {
                        afterFreshConversation(
                            it.copy(
                                isModelReady = false,
                                activeModelPath = null,
                                modelName = null,
                            ),
                            rollbackOutcome.historyCleared,
                            "Gagal memuat ulang model: ${rollbackError.message ?: rollbackError.javaClass.simpleName}",
                            baseError = true,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "System prompt update failed", error = e)
                _uiState.update {
                    it.copy(
                        status = "Gagal memperbarui prompt Lumi: ${e.message ?: e.javaClass.simpleName}",
                        statusIsError = true,
                    )
                }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    fun resetSystemPrompt() {
        saveSystemPrompt(DEFAULT_SYSTEM_PROMPT)
    }

    private suspend fun <T> attemptLoad(event: String, block: suspend () -> T): Result<T> =
        try {
            withContext(Dispatchers.IO) { Result.success(block()) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, event, error = e)
            Result.failure(e)
        }

    private suspend fun initialize() {
        // These stores are independent. Load them concurrently so cold startup
        // does not pay the sum of several unrelated disk/Keystore round trips.
        val startup = coroutineScope {
            val cleanup = async(Dispatchers.IO) {
                try {
                    storage.cleanupStaleParts()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LumiDiagnostics.record(appContext, "Model storage cleanup failed", error = e)
                }
            }
            val memories = async { attemptLoad("Memory load failed") { memoryStore.load() } }
            val relationship = async {
                attemptLoad("Relationship memory load failed") { relationshipStore.load() }
            }
            val personality = async {
                attemptLoad("Personality preference load failed") { personalityStore.loadPreferences() }
            }
            val behavior = async {
                attemptLoad("Behavior state load failed") { personalityStore.loadState() }
            }
            val initiative = async {
                attemptLoad("Initiative context load failed") { initiativeStore.loadSnapshot() }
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
            val reminders = async { attemptLoad("Reminder load failed") { reminderStore.loadAll() } }

            cleanup.await()
            val memoriesResult = memories.await()
            val relationshipResult = relationship.await()
            val personalityResult = personality.await()
            val behaviorResult = behavior.await()
            val initiativeResult = initiative.await()
            val historyResult = history.await()
            val remindersResult = reminders.await()
            val failedStores = buildList {
                if (memoriesResult.isFailure) add("memori")
                if (relationshipResult.isFailure) add("profil hubungan")
                if (personalityResult.isFailure) add("preferensi kepribadian")
                if (behaviorResult.isFailure) add("state perilaku")
                if (initiativeResult.isFailure) add("konteks inisiatif")
                if (remindersResult.isFailure) add("pengingat")
            }
            StartupLoadResult(
                memories = memoriesResult.getOrDefault(emptyList()),
                relationship = relationshipResult.getOrDefault(RelationshipProfile()),
                personality = personalityResult.getOrDefault(LumiPersonalityPreferences()),
                behavior = behaviorResult.getOrDefault(LumiEmotionalState()),
                initiative = initiativeResult.getOrDefault(LumiInitiativeSnapshot()),
                restoredMessages = historyResult.first,
                historyRecoveryError = historyResult.second,
                reminders = remindersResult.getOrDefault(emptyList()),
                failedStores = failedStores,
                memoriesHealthy = memoriesResult.isSuccess,
                relationshipHealthy = relationshipResult.isSuccess,
                personalityHealthy = personalityResult.isSuccess,
                behaviorHealthy = behaviorResult.isSuccess,
                remindersHealthy = remindersResult.isSuccess,
                initiativeHealthy = initiativeResult.isSuccess,
            )
        }

        savedMemories = startup.memories
        relationshipProfile = startup.relationship
        memoryStorageHealthy = startup.memoriesHealthy
        relationshipStorageHealthy = startup.relationshipHealthy
        personalityPreferencesHealthy = startup.personalityHealthy
        behaviorStateHealthy = startup.behaviorHealthy
        initiativeStorageHealthy = startup.initiativeHealthy
        val failedStores = startup.failedStores.toMutableList()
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
        // Re-arm future reminders and notify overdue ones; a reminder stays
        // persisted until Android accepts its notification. Unreadable
        // reminder storage is never rewritten because its load failed closed.
        val restoredReminders = if (startup.remindersHealthy) {
            try {
                withContext(Dispatchers.IO) { LumiReminderScheduler.rescheduleAll(appContext) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Reminder reschedule failed", error = e)
                loadedReminders
            }
        } else {
            loadedReminders
        }
        var archiveRecoveryError: String? = null
        val archivedSessions = try {
            withContext(Dispatchers.IO) { chatArchiveStore.load() }
        } catch (error: Exception) {
            chatArchiveHealthy = false
            archiveRecoveryError = error.message ?: error.javaClass.simpleName
            LumiDiagnostics.record(appContext, "Chat archive load failed", error = error)
            emptyList()
        }
        activeChatSessionId = restoredMessages.firstOrNull { it.fromUser }?.id ?: UUID.randomUUID().toString()
        _uiState.update {
            it.copy(
                memories = savedMemories,
                chatSessions = archivedSessions,
                chatArchiveRecoveryError = archiveRecoveryError,
                messages = when {
                    historyRecoveryError != null -> emptyList()
                    restoredMessages.isEmpty() -> listOf(greetingMessage())
                    else -> restoredMessages + continuityMessages(
                        restoredMessages,
                        startup.initiative.lastChatAtMillis ?: 0L,
                        nowMillis,
                    ) + specialDayMessages(nowMillis)
                },
                historyRecoveryRequired = historyRecoveryError != null,
                historyRecoveryError = historyRecoveryError,
                reminders = restoredReminders,
                personality = loadedPersonality,
                behaviorState = loadedBehavior,
                closeness = relationshipProfile.closeness,
                unlockedExpressions = LumiExpressionCollection.load(appContext),
                awareness = LumiAwarenessStore.load(appContext),
            )
        }
        stateLoaded = true
        if (restoredMessages.any { it.fromUser } &&
            LumiDayRhythm.isLongAbsence(startup.initiative.lastChatAtMillis, nowMillis)
        ) {
            flashExpression(LumiAvatarExpression.SURPRISED)
        }
        runCatching { withContext(Dispatchers.IO) { LumiMorningScheduler.rescheduleStored(appContext) } }
            .onFailure { LumiDiagnostics.record(appContext, "Morning summary schedule failed", error = it) }
        if (initiativeStorageHealthy) {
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
        } else {
            LumiDiagnostics.record(
                appContext,
                "Initiative schedule skipped because stored context is unreadable",
            )
        }
        val prefs = readPrefs()
        preferencesLoaded = prefs != null
        if (prefs == null) failedStores += "preferensi"
        val restoredMood = LumiEmotionEngine.restore(
            emotionName = prefs?.get(LumiPrefKeys.MOOD_EMOTION),
            intensity = prefs?.get(LumiPrefKeys.MOOD_INTENSITY),
            reason = prefs?.get(LumiPrefKeys.MOOD_REASON),
            updatedAtMillis = prefs?.get(LumiPrefKeys.MOOD_UPDATED_AT),
            nowMillis = System.currentTimeMillis(),
        )
        _uiState.update { it.copy(mood = restoredMood) }
        if (prefs != null &&
            (prefs.get(LumiPrefKeys.MOOD_EMOTION) != restoredMood.emotion.name ||
                prefs.get(LumiPrefKeys.MOOD_UPDATED_AT) != restoredMood.updatedAtMillis)
        ) {
            persistMood(restoredMood)
        }
        val storedPrompt = prefs?.get(LumiPrefKeys.SYSTEM_PROMPT)
            ?.takeIf { it.isNotBlank() }
        val adultModeEnabled = prefs?.get(LumiPrefKeys.ADULT_MODE_ENABLED) == true
        val basePrompt = when {
            storedPrompt == null -> DEFAULT_SYSTEM_PROMPT
            LumiPersona.isLegacyDefaultPrompt(storedPrompt) -> DEFAULT_SYSTEM_PROMPT
            else -> LumiAdultMode.removeInstructions(storedPrompt)
        }
        val savedPrompt = LumiAdultMode.apply(basePrompt, adultModeEnabled)
        if (PersistenceHealthPolicy.preferenceWriteAllowed(preferencesLoaded) &&
            (savedPrompt != storedPrompt ||
                prefs.get(LumiPrefKeys.SYSTEM_PROMPT_VERSION) != LumiPersona.VERSION)
        ) {
            persistPrompt(savedPrompt)
        }
        val storedPath = prefs?.get(LumiPrefKeys.ACTIVE_MODEL_PATH)
        val savedPath = storedPath?.takeIf { storage.exists(it) }
        val models = withContext(Dispatchers.IO) { storage.listModels() }
        val cloudLoad = attemptLoad("Cloud API profile load failed") { cloudApiKeyStore.load() }
        val cloudLoadFailed = cloudLoad.isFailure
        if (cloudLoadFailed) failedStores += "profil API"
        cloudConfig = cloudLoad.getOrNull()
        cloudEngine = cloudConfig?.let { config ->
            try {
                CloudLlmEngine(config, savedPrompt)
            } catch (e: Exception) {
                LumiDiagnostics.record(appContext, "Cloud API engine setup failed", error = e)
                failedStores += "profil API"
                null
            }
        }
        val useCloud = prefs?.get(LumiPrefKeys.USE_CLOUD_API) == true && cloudConfig != null
        val storageWarning = PersistenceHealthPolicy.warning(failedStores)
        val warningSuffix = storageWarning?.let { " · $it" }.orEmpty()
        val storageWarningIsError = storageWarning != null

        _uiState.update {
            it.copy(
                cloudConfigured = cloudConfig != null,
                cloudApiSaving = false,
                cloudApiError = if (cloudLoadFailed) {
                    "Profil API tersimpan tidak dapat dibaca; konfigurasi lama dipertahankan."
                } else {
                    null
                },
                useCloudApi = useCloud,
                adultModeEnabled = adultModeEnabled,
                cloudProvider = cloudConfig?.provider ?: CloudApiProvider.OPENAI,
                cloudModel = cloudConfig?.model ?: CloudApiProvider.OPENAI.defaultModel,
                cloudFallbackModel = cloudConfig?.fallbackModel ?: "",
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
                    status = "Lumi aktif · cloud ${cloudConfig?.provider?.displayName} · API key tersimpan ✓$warningSuffix",
                    statusIsError = storageWarningIsError,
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
                    status = "Roh Lumi belum bisa bangun · periksa logcat$warningSuffix",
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
                    status = (if (models.isEmpty()) {
                        "Lumi siap · belum ada model"
                    } else {
                        "Lumi siap · pilih atau impor model"
                    }) + warningSuffix,
                    statusIsError = storageWarningIsError,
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
        val outcome = loadIntoRuntime(savedPath, savedPrompt, preserveConversation = true)
        val error = outcome.error
        if (error == null) {
            // Keep the transcript restored before model loading. Replacing it with
            // a greeting here made every relaunch appear to erase chat history.
            _uiState.update {
                it.copy(
                    isBusy = false,
                    isModelReady = true,
                    status = "Lumi aktif · mode lokal di perangkat$warningSuffix",
                    statusIsError = storageWarningIsError,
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
                    status = "Gagal memuat model terakhir (${error.message ?: error.javaClass.simpleName}) · pilih model untuk memuat ulang$warningSuffix",
                    statusIsError = true,
                )
            }
        }
    }

    private suspend fun saveChatHistory() {
        try {
            chatHistoryMutex.withLock {
                if (!ChatHistoryRecoveryPolicy.canPersist(_uiState.value.historyRecoveryRequired)) {
                    return@withLock
                }
                val messages = _uiState.value.messages
                chatHistoryStore.save(messages)
                messages.firstOrNull { it.fromUser }?.let { activeChatSessionId = it.id }
                if (messages.any { it.fromUser }) {
                    val session = sessionFrom(messages, activeChatSessionId)
                    val updated = (_uiState.value.chatSessions.filterNot { it.id == session.id } + session)
                    if (!chatArchiveHealthy) return@withLock
                    try {
                        chatArchiveStore.save(updated)
                    } catch (error: Exception) {
                        chatArchiveHealthy = false
                        _uiState.update { it.copy(chatArchiveRecoveryError = error.message ?: "Arsip chat gagal disimpan.") }
                        throw error
                    }
                    _uiState.update { it.copy(chatSessions = updated.sortedByDescending(LumiChatSession::updatedAt)) }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LumiDiagnostics.record(appContext, "Chat history save failed", error = e)
            _uiState.update { it.copy(status = "Riwayat chat gagal disimpan", statusIsError = true) }
        }
    }


    private fun sessionFrom(messages: List<ChatMessage>, id: String): LumiChatSession {
        val firstPrompt = messages.firstOrNull { it.fromUser }?.text.orEmpty()
        val title = firstPrompt.lineSequence().firstOrNull()?.trim().orEmpty()
            .ifBlank { "Percakapan baru" }.take(72)
        return LumiChatSession(
            id = id,
            title = title,
            updatedAt = System.currentTimeMillis(),
            messages = messages,
            pinned = _uiState.value.chatSessions.firstOrNull { it.id == id }?.pinned ?: false,
        )
    }

    private suspend fun archiveCurrentConversation(): Boolean {
        val messages = _uiState.value.messages
        if (messages.none { it.fromUser }) return true
        if (!chatArchiveHealthy) return false
        return try {
            chatHistoryMutex.withLock {
                val session = sessionFrom(messages, activeChatSessionId)
                val updated = (_uiState.value.chatSessions.filterNot { it.id == session.id } + session)
                chatArchiveStore.save(updated)
                _uiState.update { it.copy(chatSessions = updated.sortedWith(compareByDescending<LumiChatSession> { it.pinned }.thenByDescending { it.updatedAt })) }
            }
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            chatArchiveHealthy = false
            _uiState.update { it.copy(chatArchiveRecoveryError = error.message ?: "Arsip chat gagal disimpan.") }
            LumiDiagnostics.record(appContext, "Chat archive save failed", error = error)
            false
        }
    }

    fun openChatSession(sessionId: String) {
        val snapshot = _uiState.value
        if (snapshot.isBusy || snapshot.isGenerating || snapshot.historyRecoveryRequired) return
        if (sessionId == activeChatSessionId) return
        val target = snapshot.chatSessions.firstOrNull { it.id == sessionId } ?: return
        _uiState.update { it.copy(isBusy = true, status = "Membuka percakapan…", statusIsError = false) }
        viewModelScope.launch {
            try {
                if (!archiveCurrentConversation()) {
                    _uiState.update { it.copy(status = "Percakapan aktif gagal diarsipkan.", statusIsError = true) }
                    return@launch
                }
                chatHistoryMutex.withLock { chatHistoryStore.save(target.messages) }
                activeChatSessionId = target.id
                restoreHistoryOnNextPrompt = target.messages.any { it.fromUser }
                val updated = _uiState.value.chatSessions
                _uiState.update {
                    it.copy(
                        messages = target.messages,
                        chatSessions = updated,
                        status = "Percakapan dibuka: ${target.title}",
                        statusIsError = false,
                    )
                }
                if (!itIsCloudMode()) {
                    val path = _uiState.value.activeModelPath
                    if (path != null && runtimeLoaded && runtime != null) {
                        val outcome = loadIntoRuntime(path, _uiState.value.systemPrompt)
                        if (outcome.error != null) LumiDiagnostics.record(appContext, "Chat session runtime reset failed", error = outcome.error)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LumiDiagnostics.record(appContext, "Chat session open failed", error = error)
                _uiState.update { it.copy(status = "Gagal membuka percakapan: ${error.message ?: "error"}", statusIsError = true) }
            } finally {
                _uiState.update { it.copy(isBusy = false) }
            }
        }
    }

    private fun itIsCloudMode(): Boolean = _uiState.value.useCloudApi

    fun deleteChatSession(sessionId: String) {
        if (!chatArchiveHealthy || _uiState.value.isBusy || _uiState.value.isGenerating || sessionId == activeChatSessionId) return
        viewModelScope.launch {
            try {
                val updated = _uiState.value.chatSessions.filterNot { it.id == sessionId }
                chatArchiveStore.save(updated)
                _uiState.update { it.copy(chatSessions = updated, status = "Percakapan dihapus", statusIsError = false) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LumiDiagnostics.record(appContext, "Chat session delete failed", error = error)
                _uiState.update { it.copy(status = "Gagal menghapus percakapan", statusIsError = true) }
            }
        }
    }

    fun togglePinChatSession(sessionId: String) {
        if (!chatArchiveHealthy || _uiState.value.isBusy || _uiState.value.isGenerating) return
        viewModelScope.launch {
            try {
                val updated = _uiState.value.chatSessions.map {
                    if (it.id == sessionId) it.copy(pinned = !it.pinned) else it
                }
                chatArchiveStore.save(updated)
                _uiState.update { it.copy(chatSessions = updated.sortedWith(compareByDescending<LumiChatSession> { it.pinned }.thenByDescending { it.updatedAt })) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                LumiDiagnostics.record(appContext, "Chat session pin failed", error = error)
                _uiState.update { it.copy(status = "Gagal memperbarui pin percakapan", statusIsError = true) }
            }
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

    private fun restoreHistoryFlagAfterReset(historyCleared: Boolean) {
        restoreHistoryOnNextPrompt = if (ChatSessionPolicy.canResetVisibleTranscript(historyCleared)) {
            false
        } else {
            ChatSessionPolicy.shouldRestoreHistoryOnNextPrompt(
                historyPreserved = true,
                hasUserMessages = _uiState.value.messages.any { it.fromUser },
            )
        }
    }

    /**
     * Presents the greeting only when clearing the persisted transcript
     * succeeded; otherwise keeps the old transcript visible so UI and disk
     * never disagree.
     */
    private fun afterFreshConversation(
        state: ChatUiState,
        historyCleared: Boolean,
        baseStatus: String,
        baseError: Boolean = false,
    ): ChatUiState {
        val resetVisible = ChatSessionPolicy.canResetVisibleTranscript(historyCleared)
        return state.copy(
            messages = if (resetVisible) listOf(greetingMessage()) else state.messages,
            status = if (resetVisible) {
                baseStatus
            } else {
                "$baseStatus · riwayat lama belum bisa dihapus, riwayat dipertahankan"
            },
            statusIsError = baseError || !resetVisible,
        )
    }

    private fun recordPerformance(event: String) {
        LumiPerformance.record(event)
        viewModelScope.launch(Dispatchers.IO) {
            LumiDiagnostics.record(appContext, event)
        }
    }

    /**
     * Unloads whatever the runtime currently holds and loads [path] with [prompt].
     * Callers are responsible for updating UI state; [runtimeLoaded] always
     * reflects what happened here. When [preserveConversation] is false the
     * outcome reports whether the old transcript was actually cleared.
     */
    private suspend fun loadIntoRuntime(
        path: String,
        prompt: String,
        preserveConversation: Boolean = false,
    ): RuntimeLoadOutcome {
        modelLoadStartMs = System.currentTimeMillis()
        val engine = runtime
            ?: return RuntimeLoadOutcome(IllegalStateException("Native runtime tidak tersedia"))
        val modelFile = File(path)
        val preflightError = withContext(Dispatchers.IO) {
            if (!modelFile.isFile) return@withContext IOException("File model tidak ditemukan.")
            val warning = modelMemoryError(modelFile.length())
            _uiState.update { it.copy(modelWarning = warning) }
            if (warning != null) {
                LumiDiagnostics.record(appContext, "Large model load (warning only): $warning", modelFile = modelFile)
            }
            null
        }
        if (preflightError != null) return RuntimeLoadOutcome(preflightError)

        val isCold = ChatSessionPolicy.isColdModelLoad(runtimeLoaded)
        return try {
            engine.unloadModel()
            engine.loadModel(path, prompt)
            runtimeLoaded = true
            hasGeneratedSinceModelLoad = false
            val historyCleared = if (preserveConversation) true else clearChatHistory()
            if (!preserveConversation && !historyCleared) {
                restoreHistoryOnNextPrompt = ChatSessionPolicy.shouldRestoreHistoryOnNextPrompt(
                    historyPreserved = true,
                    hasUserMessages = _uiState.value.messages.any { it.fromUser },
                )
            }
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
            RuntimeLoadOutcome(error = null, historyCleared = historyCleared)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            runtimeLoaded = false
            withContext(Dispatchers.IO) {
                LumiDiagnostics.record(appContext, "Model load failed", error = e, modelFile = modelFile)
            }
            RuntimeLoadOutcome(error = e, historyCleared = false)
        }
    }

    private fun modelMemoryError(modelSizeBytes: Long): String? {
        val activityManager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return null
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memoryInfo)
        return ModelMemoryGuard.warningReason(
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
            val onProgress = { total: Long ->
                if (declaredSize != null && declaredSize > 0L) {
                    val percent = ((total * 100L) / declaredSize).toInt().coerceIn(0, 100)
                    if (percent != lastPercent && (percent % 2 == 0 || percent == 100)) {
                        lastPercent = percent
                        _uiState.update { it.copy(importProgress = percent / 100f) }
                    }
                }
            }
            // Fast path: copy file-descriptor to file-descriptor in large chunks (no per-128 KB read through the
            // content provider). Falls back to a plain stream copy when the provider has no descriptor.
            val pfd = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull()
            if (pfd != null) {
                pfd.use { descriptor ->
                    java.io.FileInputStream(descriptor.fileDescriptor).channel.use { source ->
                        java.io.FileOutputStream(temporary).channel.use { target ->
                            val size = source.size()
                            var position = 0L
                            if (size > 0L) {
                                while (position < size) {
                                    currentCoroutineContext().ensureActive()
                                    val n = source.transferTo(position, minOf(FAST_IMPORT_CHUNK_BYTES, size - position), target)
                                    if (n <= 0L) break
                                    position += n
                                    copied = position
                                    onProgress(copied)
                                }
                            }
                        }
                    }
                }
            }
            if (copied == 0L) {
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
                            onProgress(copied)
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

    private suspend fun persistActiveModel(path: String?): Boolean {
        if (!PersistenceHealthPolicy.preferenceWriteAllowed(preferencesLoaded)) {
            LumiDiagnostics.record(appContext, "Active model preference save skipped: preferences unreadable")
            return false
        }
        return try {
            appContext.lumiDataStore.edit { prefs ->
                if (path == null) prefs.remove(LumiPrefKeys.ACTIVE_MODEL_PATH)
                else prefs[LumiPrefKeys.ACTIVE_MODEL_PATH] = path
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Preference persistence is best effort; it must never break chat.
            LumiDiagnostics.record(appContext, "Active model preference save failed", error = e)
            false
        }
    }

    private suspend fun persistMood(mood: LumiMoodState) {
        if (!PersistenceHealthPolicy.preferenceWriteAllowed(preferencesLoaded)) return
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

    private suspend fun persistPrompt(prompt: String): Boolean {
        if (!PersistenceHealthPolicy.preferenceWriteAllowed(preferencesLoaded)) {
            LumiDiagnostics.record(
                appContext,
                "System prompt preference save skipped because preferences are unreadable",
            )
            return false
        }
        return try {
            appContext.lumiDataStore.edit { prefs ->
                prefs[LumiPrefKeys.SYSTEM_PROMPT] = prompt
                prefs[LumiPrefKeys.SYSTEM_PROMPT_VERSION] = LumiPersona.VERSION
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Preference persistence failure is surfaced by explicit prompt edits.
            LumiDiagnostics.record(appContext, "System prompt preference save failed", error = e)
            false
        }
    }
}
