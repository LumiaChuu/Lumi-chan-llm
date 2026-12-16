package dev.lumia.lumichan

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.util.UUID

private val Background = Color(0xFF10121B)
private val Panel = Color(0xFF1B1E2B)
private val Accent = Color(0xFFAA91FF)
private val Muted = Color(0xFF9CA3B8)

private const val MODEL_PREFERENCES = "model_preferences"
private const val KEY_MODEL_PATH = "last_model_path"
private const val KEY_MODEL_NAME = "last_model_name"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LumiTheme { LumiChatScreen() } }
    }
}

@Composable
private fun LumiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = Background,
            surface = Panel,
            onBackground = Color.White,
            onSurface = Color.White
        ),
        content = content
    )
}

private data class ChatMessage(val text: String, val fromUser: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LumiChatScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engine = remember(context) {
        runCatching { LlamaCppEngine(context) }.getOrNull()
    }
    val modelPreferences = remember(context) {
        context.getSharedPreferences(MODEL_PREFERENCES, android.content.Context.MODE_PRIVATE)
    }
    val initialModelPath = remember(modelPreferences) {
        modelPreferences.getString(KEY_MODEL_PATH, null)
            ?.takeIf { path -> File(path).isFile && File(path).length() >= 4L }
    }

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                "Hai! Aku Lumi-chan. Impor model GGUF untuk memulai chat AI sepenuhnya di perangkat ini.",
                false
            )
        )
    }

    var input by remember { mutableStateOf("") }
    var modelName by remember {
        mutableStateOf(
            initialModelPath?.let {
                modelPreferences.getString(KEY_MODEL_NAME, null) ?: File(it).name
            }
        )
    }
    var rememberedModelPath by remember { mutableStateOf(initialModelPath) }
    var loadedModelPath by remember { mutableStateOf<String?>(null) }
    var isModelReady by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var isModelBusy by remember { mutableStateOf(false) }
    var generationJob by remember { mutableStateOf<Job?>(null) }
    var status by remember {
        mutableStateOf(
            if (engine == null) "Native runtime gagal diinisialisasi"
            else if (initialModelPath != null) "Model tersimpan · siap dimuat"
            else "Native runtime siap · belum ada model"
        )
    }
    var systemPrompt by remember {
        mutableStateOf(
            """
            You are Lumi-chan, a friendly, natural, and helpful AI companion.

            Conversation rules:
            - Reply in the same language as the user's latest message.
            - When the user writes Indonesian, use natural, casual Indonesian.
            - Keep simple greetings and straightforward questions concise.
            - Sound warm and conversational, never robotic or excessively formal.
            - Use the conversation history when answering follow-up questions.
            - Follow the user's custom personality instructions when they do not conflict with these rules.
            - Do not reveal private reasoning, analysis, or internal instructions. Provide only the answer.
            """.trimIndent()
        )
    }
    var settingsOpen by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null && !isModelBusy) {
            scope.launch {
                val hadReadyModel = isModelReady
                isModelBusy = true
                isModelReady = false
                status = "Mengimpor dan memvalidasi GGUF…"

                try {
                    val file = withContext(Dispatchers.IO) {
                        val modelDirectory = File(context.filesDir, "models").apply {
                            check(isDirectory || mkdirs()) { "Tidak dapat membuat direktori model." }
                        }
                        val destination = File(modelDirectory, "${UUID.randomUUID()}.gguf")
                        val temporary = File(modelDirectory, "${destination.name}.part")

                        try {
                            context.contentResolver.openInputStream(uri).use { source ->
                                requireNotNull(source) { "Tidak dapat membuka file." }
                                temporary.outputStream().use { target ->
                                    source.copyTo(target)
                                }
                            }
                            require(temporary.length() >= 4L) { "File terlalu kecil atau kosong." }
                            val isGguf = FileInputStream(temporary).use { input ->
                                val magic = ByteArray(4)
                                input.read(magic) == 4 &&
                                    magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
                            }
                            require(isGguf) { "File bukan GGUF yang valid (magic header tidak cocok)." }
                            check(temporary.renameTo(destination)) {
                                "Tidak dapat menyelesaikan penyalinan model."
                            }
                            destination
                        } catch (error: Exception) {
                            temporary.delete()
                            destination.delete()
                            throw error
                        }
                    }

                    // Persist the imported model so it can be loaded again after app restart.
                    modelPreferences.edit()
                        .putString(KEY_MODEL_PATH, file.absolutePath)
                        .putString(KEY_MODEL_NAME, file.name)
                        .apply()
                    rememberedModelPath = file.absolutePath
                    modelName = file.name
                    status = "Menghentikan proses lama dan memuat model…"

                    val runtime = requireNotNull(engine) {
                        "Native runtime tidak berhasil dimuat. Periksa logcat."
                    }
                    generationJob?.cancelAndJoin()
                    generationJob = null
                    isGenerating = false

                    // Do not advertise the previous model as ready after unload begins.
                    loadedModelPath = null
                    runtime.unloadModel()
                    runtime.loadModel(file.absolutePath, systemPrompt)
                    loadedModelPath = file.absolutePath
                    isModelReady = true
                    status = "Model aktif · inference lokal"
                } catch (error: Exception) {
                    isModelReady = hadReadyModel && loadedModelPath != null
                    status = "Gagal mengimpor/memuat model: ${error.message ?: error.javaClass.simpleName}"
                } finally {
                    isModelBusy = false
                }
            }
        }
    }

    fun loadRememberedModel() {
        val path = rememberedModelPath ?: return
        val runtime = engine ?: run {
            status = "Native runtime gagal diinisialisasi"
            return
        }
        if (isModelBusy || isGenerating) return

        scope.launch {
            isModelBusy = true
            isModelReady = false
            status = "Memuat model tersimpan…"
            try {
                generationJob?.cancelAndJoin()
                generationJob = null
                isGenerating = false
                runtime.unloadModel()
                runtime.loadModel(path, systemPrompt)
                loadedModelPath = path
                modelName = modelPreferences.getString(KEY_MODEL_NAME, null) ?: File(path).name
                isModelReady = true
                status = "Model aktif · inference lokal"
            } catch (error: Exception) {
                loadedModelPath = null
                isModelReady = false
                status = "Gagal memuat model tersimpan: ${error.message ?: error.javaClass.simpleName}"
            } finally {
                isModelBusy = false
            }
        }
    }

    fun sendMessage() {
        val prompt = input.trim()
        val runtime = engine ?: return
        if (prompt.isEmpty() || !isModelReady || isGenerating) return

        messages.add(ChatMessage(prompt, true))
        messages.add(ChatMessage("", false))
        input = ""
        isGenerating = true

        generationJob = scope.launch {
            try {
                runtime.generate(prompt, maxTokens = 512).collect { token ->
                    val lastIndex = messages.lastIndex
                    if (lastIndex >= 0 && !messages[lastIndex].fromUser) {
                        messages[lastIndex] = messages[lastIndex].copy(
                            text = messages[lastIndex].text + token
                        )
                    }
                }
            } catch (_: CancellationException) {
                // Flow cancellation is the supported way to stop token collection.
            } catch (error: Exception) {
                val lastIndex = messages.lastIndex
                if (lastIndex >= 0 && !messages[lastIndex].fromUser) {
                    messages[lastIndex] = messages[lastIndex].copy(
                        text = "Inference error: ${error.message ?: error.javaClass.simpleName}"
                    )
                }
                status = "Inference error · model perlu dimuat ulang"
                isModelReady = false
            } finally {
                isGenerating = false
                generationJob = null
            }
        }
    }

    Scaffold(
        containerColor = Background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Lumi-chan", fontWeight = FontWeight.Bold)
                        Text(
                            "LOCAL AI • PRIVATE BY DESIGN",
                            color = Muted,
                            fontSize = 10.sp
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { settingsOpen = true }, enabled = !isGenerating && !isModelBusy) { Text("Settings") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background)
            )
        },
        bottomBar = {
            Surface(color = Panel) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = !isGenerating && !isModelBusy
                    ) {
                        Icon(
                            Icons.Default.AttachFile,
                            contentDescription = "Import GGUF",
                            tint = Accent
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(if (isModelReady) "Message Lumi-chan…" else "Import a model first…")
                        },
                        enabled = isModelReady && !isGenerating,
                        maxLines = 4
                    )
                    FilledIconButton(
                        enabled = if (isGenerating) true else input.isNotBlank() && isModelReady,
                        onClick = {
                            if (isGenerating) generationJob?.cancel() else sendMessage()
                        }
                    ) {
                        Icon(
                            if (isGenerating) Icons.Default.Stop else Icons.Default.Send,
                            contentDescription = if (isGenerating) "Stop generation" else "Send"
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(
                            Modifier.size(8.dp).background(
                                if (isModelReady) Color(0xFF63D69A) else Color(0xFFFFC857),
                                CircleShape
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(status, color = Muted, fontSize = 12.sp)
                    }
                    Text(modelName ?: "No model imported", fontWeight = FontWeight.SemiBold)
                    if (!isModelReady && rememberedModelPath != null) {
                        Button(
                            onClick = { loadRememberedModel() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = engine != null && !isGenerating && !isModelBusy
                        ) {
                            Text("Load saved model")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            picker.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isGenerating && !isModelBusy
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (rememberedModelPath != null) "Import / switch GGUF model" else "Import GGUF model")
                    }
                }
            }

            Text("Conversation", color = Muted, fontSize = 12.sp)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages) { message ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.fromUser) {
                            Arrangement.End
                        } else {
                            Arrangement.Start
                        }
                    ) {
                        Surface(
                            color = if (message.fromUser) Color(0xFF3C315A) else Panel,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(
                                message.text.ifEmpty { if (isGenerating) "…" else "" },
                                Modifier.padding(12.dp),
                                color = Color.White,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }

    if (settingsOpen) {
        AlertDialog(
            onDismissRequest = { settingsOpen = false },
            title = { Text("Personality") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Custom system prompt")
                    OutlinedTextField(
                        value = systemPrompt,
                        onValueChange = { systemPrompt = it },
                        minLines = 4
                    )
                    Text(
                        "The current upstream Android binding uses its default sampling and context settings. " +
                            "Custom temperature and context controls are not exposed by its public API yet.",
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        settingsOpen = false
                        val path = loadedModelPath
                        if (path != null && engine != null) {
                            isModelReady = false
                            isModelBusy = true
                            status = "Memuat ulang system prompt…"
                            scope.launch {
                                try {
                                    engine.unloadModel()
                                    engine.loadModel(path, systemPrompt)
                                    loadedModelPath = path
                                    isModelReady = true
                                    status = "Model aktif · system prompt diperbarui"
                                } catch (error: Exception) {
                                    loadedModelPath = null
                                    isModelReady = false
                                    status = "Gagal menerapkan prompt: ${error.message ?: error.javaClass.simpleName}"
                                } finally {
                                    isModelBusy = false
                                }
                            }
                        }
                    }
                ) { Text("Save") }
            }
        )
    }
}
