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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import java.io.File

private val Background = Color(0xFF10121B)
private val Panel = Color(0xFF1B1E2B)
private val Accent = Color(0xFFAA91FF)
private val Muted = Color(0xFF9CA3B8)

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

    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                "Hai! Aku Lumi-chan. Impor model GGUF untuk memulai chat AI sepenuhnya di perangkat ini.",
                false
            )
        )
    }

    var input by remember { mutableStateOf("") }
    var modelName by remember { mutableStateOf<String?>(null) }
    var loadedModelPath by remember { mutableStateOf<String?>(null) }
    var isModelReady by remember { mutableStateOf(false) }
    var isGenerating by remember { mutableStateOf(false) }
    var generationJob by remember { mutableStateOf<Job?>(null) }
    var status by remember {
        mutableStateOf(
            if (engine == null) "Native runtime gagal diinisialisasi"
            else "Native runtime siap · belum ada model"
        )
    }
    var systemPrompt by remember {
        mutableStateOf(
            "You are Lumi-chan, a helpful multilingual assistant. " +
                "Follow the user's custom personality instructions."
        )
    }
    var settingsOpen by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val previousModelPath = loadedModelPath
                val hadReadyModel = isModelReady
                isModelReady = false
                status = "Mengimpor model…"

                val file = try {
                    withContext(Dispatchers.IO) {
                        val destination = File(
                            context.filesDir,
                            "models/${System.currentTimeMillis()}-model.gguf"
                        )
                        destination.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(uri).use { source ->
                            requireNotNull(source) { "Tidak dapat membuka file." }
                            destination.outputStream().use { target -> source.copyTo(target) }
                        }
                        destination
                    }
                } catch (error: Exception) {
                    isModelReady = hadReadyModel
                    status = "Impor gagal: ${error.message ?: "unknown error"}"
                    return@launch
                }

                modelName = file.name
                status = "Memuat model ke llama.cpp…"

                try {
                    val runtime = requireNotNull(engine) {
                        "Native runtime tidak berhasil dimuat. Periksa logcat."
                    }
                    // cleanUp is also required to reset an upstream Error state
                    // after a previous model failed to load.
                    runtime.unloadModel()
                    runtime.loadModel(file.absolutePath, systemPrompt)
                    loadedModelPath = file.absolutePath
                    isModelReady = true
                    status = "Model aktif · inference lokal"
                } catch (error: Exception) {
                    loadedModelPath = null
                    status = "Gagal memuat model: ${error.message ?: error.javaClass.simpleName}"
                }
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
                    TextButton(onClick = { settingsOpen = true }) { Text("Settings") }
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
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) }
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
                    Button(
                        onClick = {
                            picker.launch(arrayOf("application/octet-stream", "*/*"))
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isGenerating
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (isModelReady) "Switch GGUF model" else "Import GGUF model")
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
                            status = "Memuat ulang system prompt…"
                            scope.launch {
                                runCatching {
                                    engine.unloadModel()
                                    engine.loadModel(path, systemPrompt)
                                }.onSuccess {
                                    isModelReady = true
                                    status = "Model aktif · system prompt diperbarui"
                                }.onFailure { error ->
                                    status = "Gagal menerapkan prompt: ${error.message}"
                                }
                            }
                        }
                    }
                ) { Text("Save") }
            }
        )
    }
}
