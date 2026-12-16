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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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
            primary = Accent, background = Background, surface = Panel,
            onBackground = Color.White, onSurface = Color.White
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
    val messages = remember {
        mutableStateListOf(
            ChatMessage(
                "Hai! Aku Lumi-chan. Impor model GGUF lokal untuk menyiapkan sesi AI. " +
                    "Runtime inference native belum tersedia pada scaffold ini.",
                false
            )
        )
    }
    var input by remember { mutableStateOf("") }
    var modelName by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("Inference engine belum dikonfigurasi") }
    var systemPrompt by remember {
        mutableStateOf("You are Lumi-chan, a helpful multilingual assistant. Follow the user's custom personality instructions.")
    }
    var temperature by remember { mutableFloatStateOf(0.7f) }
    var contextSize by remember { mutableFloatStateOf(2048f) }
    var settingsOpen by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                status = "Mengimpor model…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        val destination = File(context.filesDir, "models/${System.currentTimeMillis()}-model.gguf")
                        destination.parentFile?.mkdirs()
                        context.contentResolver.openInputStream(uri).use { source ->
                            requireNotNull(source) { "Tidak dapat membuka file." }
                            destination.outputStream().use { target -> source.copyTo(target) }
                        }
                        destination
                    }
                }.onSuccess { file ->
                    modelName = file.name
                    status = "Model tersimpan lokal · engine belum aktif"
                }.onFailure { error ->
                    status = "Impor gagal: ${error.message ?: "unknown error"}"
                }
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
                        Text("LOCAL AI • PRIVATE BY DESIGN", color = Muted, fontSize = 10.sp)
                    }
                },
                actions = { TextButton(onClick = { settingsOpen = true }) { Text("Settings") } },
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
                    IconButton(onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) }) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Import GGUF", tint = Accent)
                    }
                    OutlinedTextField(
                        value = input, onValueChange = { input = it },
                        modifier = Modifier.weight(1f), placeholder = { Text("Message Lumi-chan…") },
                        maxLines = 4
                    )
                    FilledIconButton(
                        enabled = input.isNotBlank(),
                        onClick = {
                            val prompt = input.trim()
                            if (prompt.isNotEmpty()) {
                                messages.add(ChatMessage(prompt, true))
                                messages.add(ChatMessage(
                                    "Pesan diterima, tetapi inference belum aktif karena adapter llama.cpp native belum dipasang.",
                                    false
                                ))
                                input = ""
                            }
                        }
                    ) { Icon(Icons.Default.Send, contentDescription = "Send") }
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
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.size(8.dp).background(Color(0xFFFFC857), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(status, color = Muted, fontSize = 12.sp)
                    }
                    Text(modelName ?: "No model imported", fontWeight = FontWeight.SemiBold)
                    Button(
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Import GGUF model")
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
                        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start
                    ) {
                        Surface(
                            color = if (message.fromUser) Color(0xFF3C315A) else Panel,
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Text(message.text, Modifier.padding(12.dp), color = Color.White, fontSize = 14.sp)
                        }
                    }
                }
            }
        }
    }

    if (settingsOpen) {
        AlertDialog(
            onDismissRequest = { settingsOpen = false },
            title = { Text("Model & personality") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Custom system prompt")
                    OutlinedTextField(systemPrompt, { systemPrompt = it }, minLines = 3)
                    Text("Temperature: ${"%.1f".format(temperature)}")
                    Slider(temperature, { temperature = it }, valueRange = 0f..1.5f)
                    Text("Context length: ${contextSize.toInt()} tokens")
                    Slider(contextSize, { contextSize = it }, valueRange = 1024f..4096f, steps = 2)
                    Text("Controls become active when native inference is connected.", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { settingsOpen = false }) { Text("Save") } }
        )
    }
}
