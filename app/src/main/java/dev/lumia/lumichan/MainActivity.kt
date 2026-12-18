package dev.lumia.lumichan

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumia.lumichan.data.ModelEntry
import java.util.Locale

private val Background = Color(0xFF10121B)
private val Panel = Color(0xFF1B1E2B)
private val Accent = Color(0xFFAA91FF)
private val Muted = Color(0xFF9CA3B8)
private val Track = Color(0xFF2D3142)
private val Ready = Color(0xFF63D69A)
private val Warning = Color(0xFFFFC857)
private val Danger = Color(0xFFFF6B6B)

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
            onSurface = Color.White,
        ),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LumiChatScreen(viewModel: LumiChatViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsState()
    var input by remember { mutableStateOf("") }
    var settingsOpen by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    var memoriesOpen by remember { mutableStateOf(false) }
    var cloudApiOpen by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    val logExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportDiagnostics(uri)
    }

    val canInteract = !state.isBusy && !state.isGenerating
    val canType = state.isModelReady && !state.isGenerating && !state.isBusy
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size, state.messages.lastOrNull()?.text?.length) {
        if (state.messages.isNotEmpty()) {
            listState.scrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        containerColor = Background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Lumi-chan ✦", fontWeight = FontWeight.Bold)
                        Text("IDOL AI · LOCAL + CLOUD · PRIBADI", color = Muted, fontSize = 10.sp)
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.startNewChat() },
                        enabled = canInteract && state.isModelReady,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Chat baru")
                    }
                    TextButton(
                        onClick = { modelsOpen = true },
                        enabled = !state.isGenerating,
                    ) { Text("Model") }
                    IconButton(
                        onClick = { memoriesOpen = true },
                        enabled = !state.isGenerating,
                    ) {
                        Icon(
                            Icons.Default.Bookmark,
                            contentDescription = "Memori (${state.memories.size})",
                            tint = Accent,
                        )
                    }
                    TextButton(
                        onClick = { cloudApiOpen = true },
                        enabled = canInteract,
                    ) { Text("API") }
                    TextButton(
                        onClick = { settingsOpen = true },
                        enabled = canInteract,
                    ) { Text("Pengaturan") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Background),
            )
        },
        bottomBar = {
            Surface(color = Panel) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = canInteract && state.engineAvailable,
                    ) {
                        Icon(Icons.Default.AttachFile, contentDescription = "Impor GGUF", tint = Accent)
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(if (state.isModelReady) "Cerita atau ngobrol bareng Lumi…" else "Impor model dulu, yuk…")
                        },
                        enabled = canType,
                        maxLines = 4,
                    )
                    FilledIconButton(
                        enabled = if (state.isGenerating) true else input.isNotBlank() && state.isModelReady && !state.isBusy,
                        onClick = {
                            if (state.isGenerating) {
                                viewModel.stopGeneration()
                            } else if (input.isNotBlank() && state.isModelReady && !state.isBusy) {
                                viewModel.sendMessage(input)
                                input = ""
                            }
                        },
                    ) {
                        Icon(
                            if (state.isGenerating) Icons.Default.Stop else Icons.Default.Send,
                            contentDescription = if (state.isGenerating) "Stop generation" else "Send",
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(
                            Modifier.size(8.dp).background(
                                when {
                                    state.statusIsError -> Danger
                                    state.isModelReady -> Ready
                                    else -> Warning
                                },
                                CircleShape,
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(state.status, color = Muted, fontSize = 12.sp)
                    }
                    Text(
                        state.modelName ?: "Belum ada model diimpor",
                        fontWeight = FontWeight.SemiBold,
                    )

                    val progress = state.importProgress
                    if (progress != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                Modifier.fillMaxWidth().height(6.dp)
                                    .background(Track, RoundedCornerShape(3.dp))
                            ) {
                                Box(
                                    Modifier.fillMaxWidth(progress.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .background(Accent, RoundedCornerShape(3.dp))
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${(progress * 100).toInt()}%", color = Muted, fontSize = 11.sp)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { viewModel.cancelImport() }) { Text("Batal") }
                            }
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                            modifier = Modifier.weight(1f),
                            enabled = canInteract && state.engineAvailable,
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (state.isModelReady) "Ganti model GGUF" else "Impor model GGUF")
                        }
                        if (!state.isModelReady && state.activeModelPath != null) {
                            OutlinedButton(
                                onClick = { viewModel.reloadActiveModel() },
                                enabled = canInteract && state.engineAvailable,
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Muat ulang")
                            }
                        }
                    }
                }
            }

            Text("Obrolan", color = Muted, fontSize = 12.sp)
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.messages, key = { it.id }) { message ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = if (message.fromUser) Arrangement.End else Arrangement.Start,
                    ) {
                        Surface(
                            color = if (message.fromUser) Color(0xFF3C315A) else Panel,
                            shape = RoundedCornerShape(16.dp),
                        ) {
                            Text(
                                (if (message.fromUser) message.text else LumiResponseFilter.sanitizeComplete(message.text))
                    .ifEmpty { if (state.isGenerating) "…" else "" },
                                Modifier.padding(12.dp),
                                color = Color.White,
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
            }
        }
    }

    if (modelsOpen) {
        ModelsDialog(
            state = state,
            onSwitch = { entry -> viewModel.switchModel(entry) },
            onDelete = { entry -> viewModel.deleteModel(entry) },
            onDismiss = { modelsOpen = false },
        )
    }

    if (memoriesOpen) {
        MemoriesDialog(
            memories = state.memories,
            onDelete = viewModel::deleteMemory,
            onClearAll = viewModel::clearMemories,
            onDismiss = { memoriesOpen = false },
        )
    }

    if (settingsOpen) {
        SettingsDialog(
            state = state,
            onSave = { prompt -> viewModel.saveSystemPrompt(prompt) },
            onExportLog = { logExporter.launch("lumi-debug.log") },
            onDismiss = { settingsOpen = false },
        )
    }

    if (cloudApiOpen) {
        CloudApiDialog(
            state = state,
            onSave = viewModel::saveCloudApiConfig,
            onUseCloud = viewModel::selectCloudApi,
            onUseLocal = viewModel::selectLocalModel,
            onDelete = viewModel::deleteCloudApiConfig,
            onDismiss = { cloudApiOpen = false },
        )
    }
}

@Composable
private fun ModelsDialog(
    state: ChatUiState,
    onSwitch: (ModelEntry) -> Unit,
    onDelete: (ModelEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Model tersimpan") },
        text = {
            if (state.models.isEmpty()) {
                Text("Belum ada model GGUF yang diimpor.", color = Muted)
            } else {
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    state.models.forEach { model ->
                        val isActive = !state.useCloudApi &&
                            model.path == state.activeModelPath && state.isModelReady
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    model.name,
                                    fontWeight = if (model.path == state.activeModelPath) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 14.sp,
                                    maxLines = 2,
                                )
                                Text(
                                    buildString {
                                        append(formatBytes(model.sizeBytes))
                                        if (isActive) append(" · aktif")
                                        else if (model.path == state.activeModelPath) append(" · tidak siap")
                                    },
                                    color = Muted,
                                    fontSize = 11.sp,
                                )
                            }
                            if (!isActive) {
                                TextButton(
                                    enabled = !state.isBusy && !state.isGenerating,
                                    onClick = { onSwitch(model) },
                                ) { Text("Pakai") }
                            }
                            IconButton(
                                enabled = !state.isBusy && !state.isGenerating,
                                onClick = { onDelete(model) },
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = "Hapus ${model.name}",
                                    tint = Muted,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

@Composable
private fun MemoriesDialog(
    memories: List<LumiMemory>,
    onDelete: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var confirmClearAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Memori Lumi") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Lumi hanya menyimpan hal yang kamu minta secara eksplisit. Data disimpan terenkripsi di perangkat.",
                    color = Muted,
                    fontSize = 12.sp,
                )
                if (memories.isEmpty()) {
                    Text("Belum ada memori. Coba ketik: Ingat: aku sedang mengembangkan proyek Lumi.")
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(memories, key = { it.id }) { memory ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = Panel),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(memory.category, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(memory.content, color = Color.White, fontSize = 13.sp)
                                    }
                                    IconButton(onClick = { onDelete(memory.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Hapus memori", tint = Muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai") } },
        dismissButton = {
            TextButton(enabled = memories.isNotEmpty(), onClick = { confirmClearAll = true }) {
                Text("Hapus semua")
            }
        },
    )

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Hapus semua memori?") },
            text = { Text("Semua catatan personal Lumi akan dihapus permanen dari penyimpanan lokal.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        confirmClearAll = false
                    },
                ) { Text("Hapus permanen") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Batal") }
            },
        )
    }
}

@Composable
private fun SettingsDialog(
    state: ChatUiState,
    onSave: (String) -> Unit,
    onExportLog: () -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(state.systemPrompt) { mutableStateOf(state.systemPrompt) }
    val blocked = state.isBusy || state.isGenerating
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Kepribadian") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("System prompt kustom", fontSize = 13.sp)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !blocked,
                )
                Text(
                    if (state.useCloudApi) {
                        "Prompt cloud diperbarui tanpa memuat ulang model. Riwayat percakapan tetap digunakan."
                    } else {
                        "Menyimpan prompt akan memuat ulang model dan memulai percakapan baru karena konteks native ikut direset. Temperature dan context size masih memakai default upstream."
                    },
                    color = Muted,
                    fontSize = 11.sp,
                )
                TextButton(
                    enabled = !blocked && draft != DEFAULT_SYSTEM_PROMPT,
                    onClick = { draft = DEFAULT_SYSTEM_PROMPT },
                ) { Text("Kembalikan ke default") }
                TextButton(
                    enabled = !blocked,
                    onClick = {
                        onExportLog()
                        onDismiss()
                    },
                ) { Text("Ekspor log diagnostik") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !blocked && draft.isNotBlank() && draft.trim() != state.systemPrompt,
                onClick = {
                    onSave(draft)
                    onDismiss()
                },
            ) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@Composable
private fun CloudApiDialog(
    state: ChatUiState,
    onSave: (CloudApiConfig) -> Unit,
    onUseCloud: () -> Unit,
    onUseLocal: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var provider by remember(state.cloudProvider) { mutableStateOf(state.cloudProvider) }
    var model by remember(state.cloudModel, provider) {
        mutableStateOf(if (provider == state.cloudProvider) state.cloudModel else provider.defaultModel)
    }
    var baseUrl by remember(state.cloudBaseUrl, provider) {
        mutableStateOf(if (provider == state.cloudProvider) state.cloudBaseUrl else provider.defaultBaseUrl)
    }
    var apiKey by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(false) }
    val blocked = state.isBusy || state.isGenerating

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Provider AI & API Key") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Pilih provider cloud. API key disimpan terenkripsi di perangkat.", color = Muted, fontSize = 12.sp)
                Box {
                    OutlinedButton(onClick = { expanded = true }, enabled = !blocked) {
                        Text(provider.displayName)
                    }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        CloudApiProvider.entries.forEach { option ->
                            DropdownMenuItem(
                                text = { Text(option.displayName) },
                                onClick = {
                                    provider = option
                                    model = option.defaultModel
                                    baseUrl = option.defaultBaseUrl
                                    expanded = false
                                },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model ID") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !blocked,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL (HTTPS)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 1,
                    maxLines = 2,
                    enabled = !blocked,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (state.cloudConfigured && provider == state.cloudProvider) "API key (kosongkan untuk memakai key tersimpan)" else "API key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    enabled = !blocked,
                )
                if (state.cloudConfigured) {
                    Text(
                        "Tersimpan: ${state.cloudProvider.displayName} · ${state.cloudModel}" +
                            if (state.useCloudApi) " · sedang digunakan" else " · tidak aktif",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                }
                Text(
                    "Gemini menggunakan endpoint OpenAI-compatible Google. Custom API harus mendukung /chat/completions dan streaming SSE.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onUseLocal, enabled = !blocked) { Text("Pakai Local") }
                    if (state.cloudConfigured) {
                        OutlinedButton(onClick = onUseCloud, enabled = !blocked) { Text("Pakai Cloud") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !blocked &&
                    (apiKey.isNotBlank() || (state.cloudConfigured && provider == state.cloudProvider)) &&
                    model.isNotBlank() && baseUrl.startsWith("https://"),
                onClick = {
                    onSave(CloudApiConfig(provider, baseUrl.trim(), model.trim(), apiKey.trim()))
                    onDismiss()
                },
            ) { Text("Simpan & gunakan") }
        },
        dismissButton = {
            Row {
                if (state.cloudConfigured) {
                    TextButton(enabled = !blocked, onClick = onDelete) { Text("Hapus API") }
                }
                TextButton(onClick = onDismiss) { Text("Tutup") }
            }
        },
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    if (bytes < 1024L) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var unitIndex = -1
    while (value >= 1024.0 && unitIndex < units.lastIndex) {
        value /= 1024.0
        unitIndex++
    }
    return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
}
