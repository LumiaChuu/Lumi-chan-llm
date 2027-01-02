package dev.lumia.lumichan

import dev.lumia.lumichan.avatar.LumiAvatarExpression
import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.window.Dialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Shapes
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.receiveAsFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumia.lumichan.data.ModelEntry
import dev.lumia.lumichan.gguf.ModelMemoryGuard
import java.util.Locale
import kotlin.math.roundToInt

// Kawaii pastel palette — soft sakura pink, lavender, and cream.
private val BackgroundTop = Color(0xFFF5EEFF)
private val BackgroundMiddle = Color(0xFFFAF6FF)
private val BackgroundBottom = Color(0xFFE9DDFF)
private val Panel = Color(0xFFFFFFFF)
private val PanelSoft = Color(0xFFF8F3FF)
private val Accent = Color(0xFF8A56E8)
private val AccentDeep = Color(0xFF6B38C4)
private val Pink = Color(0xFFB48CFF)
private val Lavender = Color(0xFFB79CFF)
private val TextDark = Color(0xFF2E1B4A)
private val Muted = Color(0xFF7D6B9B)
private val Track = Color(0xFFE6D9FF)
private val LumiBorder = Color(0xFFD9C8FF)
private val Ready = Color(0xFF4FCB9B)
private val Warning = Color(0xFFFFB84D)
private val Danger = Color(0xFFFF6B8B)

private val LumiShapes = Shapes(
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(28.dp),
)

private val LumiColorScheme = lightColorScheme(
    primary = Accent,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE9DDFF),
    onPrimaryContainer = TextDark,
    secondary = Lavender,
    onSecondary = TextDark,
    secondaryContainer = Color(0xFFEDE5FF),
    onSecondaryContainer = TextDark,
    background = BackgroundTop,
    onBackground = TextDark,
    surface = Panel,
    onSurface = TextDark,
    surfaceVariant = PanelSoft,
    onSurfaceVariant = Muted,
    outline = Color(0xFFCDB8FF),
    error = Danger,
    onError = Color.White,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        handleShareIntent(intent)
        setContent { LumiTheme { LumiChatScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    /** Text shared from another app becomes a note; the intent is consumed so rotation does not re-save it. */
    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type?.startsWith("text/") != true) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT)
        intent.action = null
        if (!text.isNullOrBlank()) sharedTextChannel.trySend(text.take(NoteJson.MAX_TEXT_CHARS * 2))
    }
}

/** A channel (not a shared flow) so text shared before the screen starts collecting is kept until consumed. */
private val sharedTextChannel = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)

@Composable
private fun LumiTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LumiColorScheme,
        shapes = LumiShapes,
        content = content,
    )
}

private fun moodTint(mood: LumiMoodState): Color = when (mood.emotion) {
    LumiEmotion.CALM -> Color(0xFFB79CFF)
    LumiEmotion.HAPPY -> Color(0xFFFFC857)
    LumiEmotion.EXCITED -> Color(0xFFFF8FBF)
    LumiEmotion.PLAYFUL -> Color(0xFF6ED6C1)
    LumiEmotion.SHY -> Color(0xFFFFA8C8)
    LumiEmotion.AFFECTIONATE -> Color(0xFFFF6FAE)
    LumiEmotion.CARING -> Color(0xFF8AB8FF)
    LumiEmotion.SAD -> Color(0xFF9FA8DA)
    LumiEmotion.WORRIED -> Color(0xFFFFB84D)
    LumiEmotion.PROUD -> Color(0xFFFFD166)
    LumiEmotion.POUT -> Color(0xFFFF8A80)
}

private fun moodIntensityLabel(intensity: Int): String = when {
    intensity >= 75 -> "sangat kuat"
    intensity >= 50 -> "kuat"
    intensity >= 25 -> "terasa"
    else -> "tipis"
}

private fun hasNotificationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun canScheduleExactAlarms(context: Context): Boolean {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
    return alarmManager.canScheduleExactAlarms()
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private fun openExactAlarmSettings(context: Context) {
    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
        data = Uri.parse("package:${context.packageName}")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                    .setData(Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

@Composable
private fun LumiAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    ringColor: Color = Color.White,
    expression: LumiAvatarExpression = LumiAvatarExpression.NEUTRAL,
    animated: Boolean = false,
    speaking: Boolean = false,
    adultMode: Boolean = false,
) {
    val context = LocalContext.current
    // Respect the system "remove animations" setting.
    val motionAllowed = animated && remember {
        runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver,
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) > 0f
        }.getOrDefault(true)
    }
    var blinking by remember { mutableStateOf(false) }
    if (motionAllowed) {
        LaunchedEffect(expression) {
            blinking = false
            if (!LumiAvatarMotion.canBlink(expression)) return@LaunchedEffect
            while (true) {
                delay(LumiAvatarMotion.nextBlinkDelayMillis(kotlin.random.Random.nextFloat()))
                blinking = true
                delay(LumiAvatarMotion.BLINK_MILLIS)
                blinking = false
            }
        }
    }
    val breath: Float
    val talk: Float
    val action: Float
    val sway: Float
    if (motionAllowed) {
        val transition = rememberInfiniteTransition(label = "lumi-idle")
        breath = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(3_200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "breath",
        ).value
        talk = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(260, easing = LinearEasing), RepeatMode.Reverse),
            label = "talk",
        ).value
        action = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(LumiAvatarMotion.ACTION_PERIOD_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "action",
        ).value
        sway = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(LumiAvatarMotion.SWAY_PERIOD_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "sway",
        ).value
    } else {
        breath = 0f
        talk = 0f
        action = 0f
        sway = 0f
    }
    val shownResource = when {
        adultMode -> R.drawable.lumi_adult_bust
        blinking && motionAllowed -> R.drawable.lumi_waifu_bust_blink
        else -> faceResFor(expression)
    }
    val scale = LumiAvatarMotion.scale(breath, talk, speaking)
    val lift = LumiAvatarMotion.lift(talk, speaking)
    val pop = remember { androidx.compose.animation.core.Animatable(1f) }
    if (motionAllowed) {
        LaunchedEffect(expression) {
            pop.snapTo(LumiAvatarMotion.popStartScale(expression))
            pop.animateTo(
                1f,
                androidx.compose.animation.core.spring(dampingRatio = 0.35f, stiffness = 380f),
            )
        }
    }
    val motion = LumiAvatarMotion.offset(expression, action, sway, speaking)
    androidx.compose.animation.Crossfade(
        targetState = shownResource,
        animationSpec = tween(if (motionAllowed) 90 else 0),
        label = "lumi-face",
        modifier = modifier
            .graphicsLayer {
                val total = scale * pop.value
                scaleX = total
                scaleY = total
                translationX = motion.dx * size.toPx()
                translationY = (lift + motion.dy) * size.toPx()
                rotationZ = motion.rotation
            }
            .size(size)
            .clip(CircleShape)
            .border(2.dp, ringColor, CircleShape),
    ) { face ->
        Image(
            painter = painterResource(face),
            contentDescription = "Avatar Lumi-chan",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun KawaiiChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        color = Color.White.copy(alpha = if (enabled) 0.88f else 0.45f),
        contentColor = AccentDeep,
        shadowElevation = 1.dp,
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LumiChatScreen(viewModel: LumiChatViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsState()
    // Created with the screen so interrupted-import cleanup runs at startup (off the main thread).
    val avatarViewModel: LumiAvatarImportViewModel = viewModel()
    val avatarImportState by avatarViewModel.uiState.collectAsState()
    var avatarOpen by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var settingsOpen by remember { mutableStateOf(false) }
    var notesOpen by remember { mutableStateOf(false) }
    var backupOpen by remember { mutableStateOf(false) }
    var galleryOpen by remember { mutableStateOf(false) }
    var modelsOpen by remember { mutableStateOf(false) }
    var memoriesOpen by remember { mutableStateOf(false) }
    var remindersOpen by remember { mutableStateOf(false) }
    var cloudApiOpen by remember { mutableStateOf(false) }
    var personalityOpen by remember { mutableStateOf(false) }
    var discardHistoryConfirm by remember { mutableStateOf(false) }
    var historyOpen by remember { mutableStateOf(false) }
    var mangaOpen by remember { mutableStateOf(false) }
    var aboutOpen by remember { mutableStateOf(false) }
    var mangaPages by remember { mutableStateOf<List<Uri>>(emptyList()) }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var notificationsGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationsGranted = granted
    }
    var pendingAwareness by remember { mutableStateOf<String?>(null) }
    val awarenessPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        when (pendingAwareness) {
            "calendar" -> viewModel.setAwareness(calendar = granted)
            "weather" -> viewModel.setAwareness(weather = granted)
        }
        pendingAwareness = null
    }
    var focusOpen by remember { mutableStateOf(false) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationsGranted = hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.reminders.size) {
        notificationsGranted = hasNotificationPermission(context)
        if (state.reminders.isNotEmpty() && !notificationsGranted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(notificationsGranted) {
        viewModel.refreshInitiativeSchedule()
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importModel(uri)
    }
    // SAF only: the system picker grants a one-off read of the chosen document. No storage
    // permission is requested and the URI is never treated as a file path.
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        avatarViewModel.onDocumentPicked(uri)
    }
    val mangaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        mangaPages = uris.distinct()
        mangaOpen = true
    }
    val logExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) viewModel.exportDiagnostics(uri)
    }

    // The password only lives here between the dialog and the system file picker's result.
    var pendingBackupPassword by remember { mutableStateOf<CharArray?>(null) }
    val backupExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val password = pendingBackupPassword
        pendingBackupPassword = null
        if (uri != null && password != null) viewModel.exportBackup(uri, password) else password?.fill('\u0000')
    }
    val backupImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val password = pendingBackupPassword
        pendingBackupPassword = null
        if (uri != null && password != null) viewModel.importBackup(uri, password) else password?.fill('\u0000')
    }

    LaunchedEffect(Unit) {
        sharedTextChannel.receiveAsFlow().collect { text ->
            viewModel.addSharedNote(text)
            notesOpen = true
        }
    }

    val canInteract = !state.isBusy && !state.isGenerating && state.pendingAgentAction == null
    val canType = !state.historyRecoveryRequired && !state.isBusy && !state.isGenerating && state.pendingAgentAction == null
    val listState = rememberLazyListState()

    if (discardHistoryConfirm) {
        AlertDialog(
            onDismissRequest = { discardHistoryConfirm = false },
            title = { Text("Mulai percakapan baru?") },
            text = {
                Text(
                    "Riwayat lama tidak bisa dibaca. Lumi akan menggantinya dengan riwayat kosong. " +
                        "Pilih ini hanya jika kamu tidak ingin mencoba pemulihan lagi."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        discardHistoryConfirm = false
                        viewModel.discardUnreadableHistoryAndStartNewChat()
                    },
                ) {
                    Text("Ganti riwayat")
                }
            },
            dismissButton = {
                TextButton(onClick = { discardHistoryConfirm = false }) {
                    Text("Batal")
                }
            },
        )
    }

    state.pendingAgentAction?.let { action ->
        AlertDialog(
            onDismissRequest = viewModel::rejectPendingAgentAction,
            title = { Text("Persetujuan tindakan agent") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(action.title, color = AccentDeep, fontWeight = FontWeight.Bold)
                    Text(action.description, color = TextDark)
                    Text(
                        "Lumi belum menjalankan tindakan ini. Tidak ada akses atau aksi yang dilakukan sebelum kamu menyetujui.",
                        color = Muted,
                        fontSize = 12.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::approvePendingAgentAction) {
                    Text("Setujui & jalankan")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::rejectPendingAgentAction) {
                    Text("Tolak")
                }
            },
        )
    }

    // Track whether the user manually scrolled away from the bottom.
    val userScrolledUp = remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()
            val atBottom = info.totalItemsCount == 0 || lastVisible == null ||
                lastVisible.index >= info.totalItemsCount - 1
            listState.isScrollInProgress to atBottom
        }
            .distinctUntilChanged()
            .collect { (scrolling, atBottom) ->
                if (atBottom) {
                    userScrolledUp.value = false
                } else if (scrolling) {
                    userScrolledUp.value = true
                }
            }
    }

    // Auto-scroll on new messages or streamed text only while the user stays at the bottom.
    val lastMessageLength = state.messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(state.messages.size, lastMessageLength) {
        if (state.messages.isNotEmpty() && !userScrolledUp.value) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(BackgroundTop, BackgroundMiddle, BackgroundBottom)
                )
            ),
        containerColor = Color.Transparent,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        brush = Brush.horizontalGradient(
                            listOf(Color(0xFFFFD9EC), Color(0xFFE9DCFF))
                        ),
                        shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LumiAvatar(
                        size = 46.dp,
                        ringColor = moodTint(state.mood),
                        expression = state.displayExpression(),
                        animated = true,
                        speaking = state.isGenerating,
                        adultMode = state.adultModeEnabled,
                        modifier = Modifier.clip(CircleShape).clickable(onClick = viewModel::pokeAvatar),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Lumi-chan ♡",
                            color = TextDark,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 19.sp,
                        )
                        Text(
                            text = "Entitas Lumi · ${state.mood.emotion.emoji} ${state.mood.emotion.label} · Avatar ${state.avatarState.expression.label} · ${state.behaviorState.behavior.emoji} ${state.behaviorState.behavior.label}",
                            color = Color(0xFF8D6E9E),
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val level = LumiLevel.of(state.closeness)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { galleryOpen = true }.padding(top = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("♡ Lv${level.index} ${level.name}", color = AccentDeep, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.width(6.dp))
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { level.progress },
                                modifier = Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(3.dp)),
                                color = Accent,
                                trackColor = Track,
                            )
                        }
                    }
                    IconButton(
                        onClick = { historyOpen = true },
                        enabled = !state.isBusy && !state.isGenerating,
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.White.copy(alpha = 0.78f), CircleShape),
                    ) {
                        Icon(Icons.Default.History, contentDescription = "Riwayat chat", tint = AccentDeep)
                    }
                    IconButton(
                        onClick = {
                            if (state.historyRecoveryRequired) {
                                discardHistoryConfirm = true
                            } else {
                                viewModel.startNewChat()
                            }
                        },
                        enabled = canInteract && (state.isModelReady || state.historyRecoveryRequired),
                        modifier = Modifier
                            .size(40.dp)
                            .background(Color.White.copy(alpha = 0.78f), CircleShape),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Chat baru",
                            tint = AccentDeep,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KawaiiChip("Model", enabled = !state.isGenerating, onClick = { modelsOpen = true })
                    KawaiiChip(
                        "Memori ${state.memories.size}",
                        enabled = !state.isGenerating,
                        onClick = { memoriesOpen = true },
                    )
                    KawaiiChip(
                        "Pengingat ${state.reminders.size}",
                        enabled = !state.isGenerating,
                        onClick = {
                            notificationsGranted = hasNotificationPermission(context)
                            remindersOpen = true
                        },
                    )
                    KawaiiChip(
                        "Catatan ${state.notes.size}",
                        enabled = !state.isGenerating,
                        onClick = { notesOpen = true },
                    )
                    KawaiiChip(
                        if (state.focusRemainingSeconds > 0) "Fokus ${LumiFocus.format(state.focusRemainingSeconds)}" else "Fokus",
                        enabled = !state.isGenerating,
                        onClick = { focusOpen = true },
                    )
                    KawaiiChip("API", enabled = canInteract, onClick = { cloudApiOpen = true })
                    KawaiiChip("Avatar", enabled = !state.isGenerating, onClick = { avatarOpen = true })
                    KawaiiChip("Manga", enabled = !state.isGenerating, onClick = { mangaOpen = true })
                    KawaiiChip("About", enabled = true, onClick = { aboutOpen = true })
                    KawaiiChip(
                        "Kepribadian",
                        enabled = canInteract,
                        onClick = {
                            personalityOpen = true
                            settingsOpen = false
                        },
                    )
                    KawaiiChip("Pengaturan", enabled = canInteract, onClick = { settingsOpen = true })
                }
            }
        },
        bottomBar = {
            Surface(
                color = Color.White.copy(alpha = 0.96f),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, LumiBorder),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(
                        onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                        enabled = canInteract && state.engineAvailable,
                        modifier = Modifier
                            .size(44.dp)
                            .background(Color(0xFFFFE4F1), CircleShape),
                    ) {
                        Icon(
                            Icons.Default.AttachFile,
                            contentDescription = "Impor GGUF",
                            tint = AccentDeep,
                        )
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                if (state.isModelReady) {
                                    "Cerita atau perintah ke Lumi…"
                                } else {
                                    "Perintah Lumi: ingatkan, buka, alarm…"
                                },
                                fontSize = 13.sp,
                            )
                        },
                        enabled = canType,
                        maxLines = 4,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Pink,
                            unfocusedBorderColor = LumiBorder,
                            disabledBorderColor = LumiBorder.copy(alpha = 0.6f),
                            focusedContainerColor = PanelSoft,
                            unfocusedContainerColor = PanelSoft,
                            disabledContainerColor = PanelSoft,
                            cursorColor = AccentDeep,
                            focusedTextColor = TextDark,
                            unfocusedTextColor = TextDark,
                            disabledTextColor = Muted,
                        ),
                    )
                    FilledIconButton(
                        enabled = if (state.isGenerating) true else input.isNotBlank() && !state.isBusy,
                        onClick = {
                            if (state.isGenerating) {
                                viewModel.stopGeneration()
                            } else if (input.isNotBlank() && !state.isBusy) {
                                viewModel.sendMessage(input)
                                input = ""
                            }
                        },
                        modifier = Modifier.size(46.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = Accent,
                            contentColor = Color.White,
                            disabledContainerColor = Track,
                            disabledContentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            if (state.isGenerating) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                            contentDescription = if (state.isGenerating) "Stop generation" else "Send",
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(24.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 5.dp),
                border = BorderStroke(1.dp, LumiBorder),
            ) {
                Column(
                    Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(
                            Modifier
                                .size(9.dp)
                                .background(
                                    when {
                                        state.statusIsError -> Danger
                                        state.isModelReady -> Ready
                                        else -> Warning
                                    },
                                    CircleShape,
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            state.status,
                            color = Muted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text("♡", color = Pink, fontSize = 14.sp)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        LumiAvatar(size = 36.dp, ringColor = moodTint(state.mood), expression = state.displayExpression(), adultMode = state.adultModeEnabled)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Lumi-chan",
                                color = AccentDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = state.modelName ?: "Belum ada model diimpor",
                                color = TextDark,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Suasana hati Lumi",
                            color = Muted,
                            fontSize = 11.sp,
                        )
                        Spacer(Modifier.weight(1f))
                        val tint = moodTint(state.mood)
                        Surface(
                            color = tint.copy(alpha = 0.22f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, tint.copy(alpha = 0.55f)),
                        ) {
                            Text(
                                text = "${state.mood.emotion.emoji} ${state.mood.emotion.label} · ${moodIntensityLabel(state.mood.intensity)}",
                                color = AccentDeep,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }

                    val progress = state.importProgress
                    if (progress != null) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .background(Track, RoundedCornerShape(50))
                            ) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                                        .fillMaxHeight()
                                        .background(
                                            Brush.horizontalGradient(listOf(Pink, Lavender)),
                                            RoundedCornerShape(50),
                                        )
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("${(progress * 100).toInt()}%", color = Muted, fontSize = 11.sp)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { viewModel.cancelImport() }) {
                                    Text("Batal", color = AccentDeep)
                                }
                            }
                        }
                    }

                    state.modelWarning?.let { Text(it, color = Muted, fontSize = 11.sp) }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { picker.launch(arrayOf("application/octet-stream", "*/*")) },
                            modifier = Modifier.weight(1f),
                            enabled = canInteract && state.engineAvailable,
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Accent,
                                contentColor = Color.White,
                                disabledContainerColor = Track,
                                disabledContentColor = Muted,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                Icons.Default.AttachFile,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (state.isModelReady) "Ganti model GGUF" else "Impor model GGUF",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (!state.isModelReady && state.activeModelPath != null) {
                            OutlinedButton(
                                onClick = { viewModel.reloadActiveModel() },
                                enabled = canInteract && state.engineAvailable,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, LumiBorder),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentDeep),
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Muat ulang", fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            if (state.historyRecoveryRequired) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    color = Color(0xFFFFF3E0),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, Color(0xFFFFD59A)),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Riwayat chat belum bisa dibuka",
                            color = Color(0xFF80521A),
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                        )
                        Text(
                            "File lama tetap dipertahankan. Penyimpanan otomatis dijeda agar riwayat tidak tertimpa.",
                            color = Color(0xFF80521A),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.retryChatHistoryRestore() },
                                enabled = canInteract,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Text("Coba pulihkan", fontSize = 12.sp)
                            }
                            Button(
                                onClick = { discardHistoryConfirm = true },
                                enabled = canInteract,
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            ) {
                                Text("Chat baru", fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Obrolan", color = AccentDeep, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text("✧", color = Lavender, fontSize = 12.sp)
                Spacer(Modifier.weight(1f))
                if (state.isGenerating) {
                    Text("Lumi sedang mengetik…", color = Muted, fontSize = 11.sp)
                }
            }

            val lastMessageIndex = state.messages.lastIndex
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
            ) {
                itemsIndexed(state.messages, key = { _, item -> item.id }) { index, message ->
                    val isLumi = !message.fromUser
                    val showTypingEllipsis = isLumi && state.isGenerating && index == lastMessageIndex
                    // Sanitize per message so unchanged bubbles skip work during streaming.
                    val displayText = remember(message.id, message.text, isLumi, showTypingEllipsis) {
                        val sanitized = if (isLumi) {
                            LumiResponseFilter.sanitizeComplete(message.text)
                        } else {
                            message.text
                        }
                        sanitized.ifEmpty { if (showTypingEllipsis) "…" else "" }
                    }
                    if (isLumi) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            LumiAvatar(
                                size = 34.dp,
                                ringColor = moodTint(state.mood),
                                expression = state.displayExpression(),
                                adultMode = state.adultModeEnabled,
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = "Lumi-chan",
                                    color = AccentDeep,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = 5.dp, bottom = 3.dp),
                                )
                                Surface(
                                    color = Panel,
                                    shape = RoundedCornerShape(
                                        topStart = 6.dp,
                                        topEnd = 20.dp,
                                        bottomEnd = 20.dp,
                                        bottomStart = 20.dp,
                                    ),
                                    shadowElevation = 2.dp,
                                    border = BorderStroke(1.dp, LumiBorder),
                                ) {
                                    LumiRichMessageContent(
                                        text = displayText,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            Box(
                                modifier = Modifier
                                    .widthIn(max = 310.dp)
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            listOf(Color(0xFFFF8FBF), Color(0xFFB79CFF))
                                        ),
                                        shape = RoundedCornerShape(
                                            topStart = 20.dp,
                                            topEnd = 6.dp,
                                            bottomEnd = 20.dp,
                                            bottomStart = 20.dp,
                                        ),
                                    )
                                    .padding(horizontal = 13.dp, vertical = 10.dp),
                            ) {
                                Text(
                                    text = displayText,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (historyOpen) {
        ChatHistoryDialog(
            sessions = state.chatSessions,
            archiveError = state.chatArchiveRecoveryError,
            onOpen = { sessionId -> historyOpen = false; viewModel.openChatSession(sessionId) },
            onPin = viewModel::togglePinChatSession,
            onDelete = viewModel::deleteChatSession,
            onDismiss = { historyOpen = false },
        )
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

    if (notesOpen) {
        NotesDialog(
            notes = state.notes,
            onDelete = viewModel::deleteNote,
            onDismiss = { notesOpen = false },
        )
    }

    if (settingsOpen) {
        SettingsDialog(
            state = state,
            onSave = { prompt -> viewModel.saveSystemPrompt(prompt) },
            onExportLog = { logExporter.launch("lumi-debug.log") },
            onOpenBackup = { backupOpen = true },
            onMorningChange = viewModel::setMorningSummary,
            onAdultModeChange = viewModel::setAdultModeEnabled,
            onAwarenessChange = { kind, enabled ->
                when {
                    kind == "battery" -> viewModel.setAwareness(battery = enabled)
                    !enabled -> if (kind == "calendar") viewModel.setAwareness(calendar = false) else viewModel.setAwareness(weather = false)
                    kind == "calendar" -> {
                        if (LumiAwarenessProvider.hasPermission(context, android.Manifest.permission.READ_CALENDAR)) {
                            viewModel.setAwareness(calendar = true)
                        } else {
                            pendingAwareness = "calendar"
                            awarenessPermissionLauncher.launch(android.Manifest.permission.READ_CALENDAR)
                        }
                    }
                    kind == "weather" -> {
                        if (LumiAwarenessProvider.hasPermission(context, android.Manifest.permission.ACCESS_COARSE_LOCATION)) {
                            viewModel.setAwareness(weather = true)
                        } else {
                            pendingAwareness = "weather"
                            awarenessPermissionLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    }
                }
            },
            onDismiss = { settingsOpen = false },
        )
    }

    val shownExpression = state.displayExpression()
    LaunchedEffect(shownExpression) { viewModel.recordExpression(shownExpression) }

    if (focusOpen) {
        FocusDialog(
            remainingSeconds = state.focusRemainingSeconds,
            onStart = { minutes -> viewModel.startFocus(minutes); focusOpen = false },
            onStop = { viewModel.stopFocus(); focusOpen = false },
            onDismiss = { focusOpen = false },
        )
    }

    if (galleryOpen) {
        ExpressionGalleryDialog(unlocked = state.unlockedExpressions, onDismiss = { galleryOpen = false })
    }

    if (backupOpen) {
        BackupDialog(
            busy = state.isBusy || state.isGenerating,
            onExport = { password ->
                pendingBackupPassword = password
                backupOpen = false
                backupExporter.launch("lumi-backup.lumibak")
            },
            onRestore = { password ->
                pendingBackupPassword = password
                backupOpen = false
                backupImporter.launch(arrayOf("*/*"))
            },
            onDismiss = { backupOpen = false },
        )
    }

    if (personalityOpen) {
        PersonalityDialog(
            personality = state.personality,
            onSave = { preferences ->
                viewModel.savePersonalityPreferences(preferences)
                if (preferences.initiative.enabled && !notificationsGranted) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onDismiss = { personalityOpen = false },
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

    if (mangaOpen) {
        MangaReaderDialog(
            pages = mangaPages,
            onPick = { mangaPicker.launch(arrayOf("image/*")) },
            onClose = { mangaOpen = false },
        )
    }

    if (aboutOpen) {
        AboutDialog(onDismiss = { aboutOpen = false })
    }

    if (avatarOpen) {
        AvatarImportDialog(
            state = avatarImportState,
            onPick = {
                if (avatarViewModel.requestPick()) avatarPicker.launch(AvatarArchiveMimeTypes)
            },
            onCancel = avatarViewModel::cancel,
            onAcknowledge = avatarViewModel::acknowledgeResult,
            onDismiss = { avatarOpen = false },
        )
    }

    if (remindersOpen) {
        RemindersDialog(
            reminders = state.reminders,
            notificationsGranted = notificationsGranted,
            onDelete = viewModel::deleteReminder,
            onRequestNotificationPermission = {
                if (notificationsGranted) {
                    notificationsGranted = hasNotificationPermission(context)
                } else {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            },
            onOpenNotificationSettings = { openNotificationSettings(context) },
            onDismiss = { remindersOpen = false },
        )
    }
}


@Composable
private fun ChatHistoryDialog(
    sessions: List<LumiChatSession>,
    archiveError: String?,
    onOpen: (String) -> Unit,
    onPin: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(sessions, query) {
        sessions.filter { session ->
            val term = query.trim()
            term.isBlank() || session.title.contains(term, ignoreCase = true) ||
                session.messages.any { it.text.contains(term, ignoreCase = true) }
        }.sortedWith(compareByDescending<LumiChatSession> { it.pinned }.thenByDescending { it.updatedAt })
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            color = Panel,
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 14.dp),
            border = BorderStroke(1.dp, LumiBorder),
            shadowElevation = 12.dp,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("WORKSPACE", color = AccentDeep, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Text("Riwayat percakapan", color = TextDark, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text("${sessions.size} percakapan tersimpan", color = Muted, fontSize = 11.sp)
                    }
                    TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Cari percakapan") },
                    placeholder = { Text("Judul atau isi pesan") },
                    shape = RoundedCornerShape(14.dp),
                )
                archiveError?.let {
                    Surface(color = Color(0xFFFFE7EA), shape = RoundedCornerShape(12.dp)) {
                        Text("Arsip tidak dapat dibaca atau disimpan. Data lama tidak ditimpa. Detail: $it", color = Danger, fontSize = 11.sp, modifier = Modifier.padding(12.dp))
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Semua percakapan", color = TextDark, fontWeight = FontWeight.SemiBold)
                    Text("${filtered.size} hasil", color = Muted, fontSize = 11.sp)
                }
                if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            if (sessions.isEmpty()) "Belum ada percakapan tersimpan. Chat akan muncul di sini setelah ada pesan."
                            else "Tidak ada percakapan yang cocok.",
                            color = Muted,
                            fontSize = 13.sp,
                        )
                    }
                } else {
                    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                        items(filtered, key = { it.id }) { session ->
                            Surface(
                                color = Color.White.copy(alpha = 0.82f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, LumiBorder),
                                modifier = Modifier.fillMaxWidth().clickable { onOpen(session.id) },
                            ) {
                                Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(session.title, color = TextDark, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${session.messages.size} pesan · " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(session.updatedAt)),
                                            color = Muted,
                                            fontSize = 10.sp,
                                        )
                                    }
                                    IconButton(onClick = { onPin(session.id) }) {
                                        Icon(Icons.Default.PushPin, contentDescription = if (session.pinned) "Lepas pin" else "Sematkan", tint = if (session.pinned) Accent else Muted)
                                    }
                                    IconButton(onClick = { onDelete(session.id) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Hapus percakapan", tint = Muted)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsDialog(
    state: ChatUiState,
    onSwitch: (ModelEntry) -> Unit,
    onDelete: (ModelEntry) -> Unit,
    onDismiss: () -> Unit,
) {
    var pendingDelete by remember { mutableStateOf<ModelEntry?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Model tersimpan ♡", fontWeight = FontWeight.Bold) },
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
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    buildString {
                                        append(ModelMemoryGuard.formatBytes(model.sizeBytes))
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
                                ) { Text("Pakai", color = AccentDeep) }
                            }
                            IconButton(
                                enabled = !state.isBusy && !state.isGenerating,
                                onClick = { pendingDelete = model },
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) } },
    )
    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = Panel,
            titleContentColor = TextDark,
            textContentColor = TextDark,
            shape = RoundedCornerShape(24.dp),
            title = { Text("Hapus model?", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "File ${target.name} (${ModelMemoryGuard.formatBytes(target.sizeBytes)}) akan dihapus permanen dari perangkat.",
                    color = Muted,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.isBusy && !state.isGenerating,
                    onClick = {
                        pendingDelete = null
                        onDelete(target)
                    },
                ) { Text("Hapus", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Batal", color = Muted) }
            },
        )
    }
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
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Memori Lumi ♡", fontWeight = FontWeight.Bold) },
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
                                colors = CardDefaults.cardColors(containerColor = PanelSoft),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(1.dp, LumiBorder),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(memory.category, color = AccentDeep, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        Text(memory.content, color = TextDark, fontSize = 13.sp)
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
        confirmButton = { TextButton(onClick = onDismiss) { Text("Selesai", color = AccentDeep) } },
        dismissButton = {
            TextButton(enabled = memories.isNotEmpty(), onClick = { confirmClearAll = true }) {
                Text("Hapus semua", color = Danger)
            }
        },
    )

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            containerColor = Panel,
            titleContentColor = TextDark,
            textContentColor = TextDark,
            shape = RoundedCornerShape(28.dp),
            title = { Text("Hapus semua memori?", fontWeight = FontWeight.Bold) },
            text = { Text("Semua catatan personal Lumi akan dihapus permanen dari penyimpanan lokal.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onClearAll()
                        confirmClearAll = false
                    },
                ) { Text("Hapus permanen", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) { Text("Batal", color = AccentDeep) }
            },
        )
    }
}

@Composable
private fun NotesDialog(
    notes: List<LumiNote>,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Catatan Lumi 📝", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Tulis \"Catatan: ...\" di chat, atau bagikan teks dari aplikasi lain ke Lumi-chan lewat menu Bagikan.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                if (notes.isEmpty()) {
                    Text("Belum ada catatan.", color = Muted, fontSize = 13.sp)
                }
                notes.forEach { note ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1F6)),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LumiBorder),
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(note.text, fontSize = 13.sp)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    formatReminderTime(note.createdAtMillis) + if (note.shared) " · dibagikan" else "",
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                                TextButton(onClick = { onDelete(note.id) }) { Text("Hapus", color = AccentDeep) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) } },
    )
}

@Composable
private fun BackupDialog(
    busy: Boolean,
    onExport: (CharArray) -> Unit,
    onRestore: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var confirmRestore by remember { mutableStateOf(false) }
    val longEnough = password.length >= LumiBackupCrypto.MIN_PASSWORD_LENGTH
    val matches = password == confirm
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = Pink,
        unfocusedBorderColor = LumiBorder,
        cursorColor = AccentDeep,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Cadangan data Lumi 💾", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Berisi memori, profil hubungan, pengingat, dan kepribadian Lumi. Riwayat chat dan kunci API tidak ikut. " +
                        "Berkas dienkripsi dengan kata sandimu; kata sandi tidak bisa dipulihkan kalau lupa.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Kata sandi (min. ${LumiBackupCrypto.MIN_PASSWORD_LENGTH} karakter)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    colors = fieldColors,
                )
                OutlinedTextField(
                    value = confirm,
                    onValueChange = { confirm = it },
                    label = { Text("Ulangi kata sandi (untuk menyimpan)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    colors = fieldColors,
                )
                if (password.isNotEmpty() && !longEnough) {
                    Text("Kata sandi terlalu pendek.", color = AccentDeep, fontSize = 11.sp)
                } else if (confirm.isNotEmpty() && !matches) {
                    Text("Kata sandi belum sama.", color = AccentDeep, fontSize = 11.sp)
                }
                TextButton(
                    enabled = !busy && longEnough && matches,
                    onClick = { onExport(password.toCharArray()) },
                ) { Text("Simpan cadangan…", color = AccentDeep) }
                if (confirmRestore) {
                    Text(
                        "Pemulihan digabung dengan data sekarang: memori yang lebih baru menang, tidak ada yang dihapus, " +
                            "tetapi pengaturan kepribadian diganti isi cadangan. Lanjutkan?",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            enabled = !busy && longEnough,
                            onClick = { onRestore(password.toCharArray()) },
                        ) { Text("Ya, pilih berkas", color = AccentDeep) }
                        TextButton(onClick = { confirmRestore = false }) { Text("Batal", color = Muted) }
                    }
                } else {
                    TextButton(
                        enabled = !busy && longEnough,
                        onClick = { confirmRestore = true },
                    ) { Text("Pulihkan dari cadangan…", color = AccentDeep) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) } },
    )
}

@Composable
private fun SettingsDialog(
    state: ChatUiState,
    onSave: (String) -> Unit,
    onExportLog: () -> Unit,
    onOpenBackup: () -> Unit,
    onMorningChange: (Boolean, Int) -> Unit,
    onAwarenessChange: (String, Boolean) -> Unit,
    onAdultModeChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(state.systemPrompt) { mutableStateOf(state.systemPrompt) }
    val blocked = state.isBusy || state.isGenerating
    val settingsContext = LocalContext.current
    val settingsScope = rememberCoroutineScope()
    var updateText by remember { mutableStateOf<String?>(null) }
    var updateUrl by remember { mutableStateOf<String?>(null) }
    var updateChecking by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Kepribadian Lumi ♡", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("System prompt kustom", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    minLines = 4,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !blocked,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Pink,
                        unfocusedBorderColor = LumiBorder,
                        cursorColor = AccentDeep,
                    ),
                )
                Text(
                    if (state.useCloudApi) {
                        "Prompt cloud diperbarui tanpa memuat ulang model. Riwayat percakapan tetap digunakan."
                    } else {
                        "Menyimpan prompt akan memuat ulang model dan memulai percakapan baru karena konteks native ikut direset. Konteks 4096 token, batch 256, dan KV cache Q8_0 diatur oleh runtime Lumi."
                    },
                    color = Muted,
                    fontSize = 11.sp,
                )
                TextButton(
                    enabled = !blocked && draft != DEFAULT_SYSTEM_PROMPT,
                    onClick = { draft = DEFAULT_SYSTEM_PROMPT },
                ) { Text("Kembalikan ke default", color = AccentDeep) }
                TextButton(
                    enabled = !blocked,
                    onClick = {
                        onExportLog()
                        onDismiss()
                    },
                ) { Text("Ekspor log diagnostik", color = AccentDeep) }
                TextButton(
                    enabled = !blocked,
                    onClick = {
                        onOpenBackup()
                        onDismiss()
                    },
                ) { Text("Cadangkan & pulihkan data Lumi", color = AccentDeep) }
                TextButton(
                    enabled = !updateChecking,
                    onClick = {
                        updateChecking = true
                        updateText = "Memeriksa…"
                        updateUrl = null
                        val current = runCatching {
                            settingsContext.packageManager.getPackageInfo(settingsContext.packageName, 0).versionName
                        }.getOrNull().orEmpty().ifBlank { "0" }
                        settingsScope.launch {
                            when (val r = LumiUpdateChecker.check(current)) {
                                is LumiUpdateChecker.Result.UpToDate -> updateText = "Sudah versi terbaru (v${r.version})."
                                is LumiUpdateChecker.Result.Available -> {
                                    updateText = "Versi baru v${r.version} tersedia (kamu v$current)."
                                    updateUrl = r.pageUrl
                                }
                                is LumiUpdateChecker.Result.Failed -> updateText = r.message
                            }
                            updateChecking = false
                        }
                    },
                ) { Text("Cek pembaruan", color = AccentDeep) }
                updateText?.let { Text(it, color = Muted, fontSize = 11.sp) }
                updateUrl?.let { url ->
                    TextButton(onClick = {
                        runCatching {
                            settingsContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }) { Text("Buka halaman rilis", color = AccentDeep) }
                }
                Text("Lumi Adult Mode · 18+", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Khusus pengguna dewasa. Mengaktifkan gaya bicara romantis dan sensual non-eksplisit serta arahan ilustrasi untuk karakter fiksi yang jelas berusia 18+. Aset gambar harus ditambahkan terpisah.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mode dewasa", color = TextDark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (state.adultModeEnabled) "Aktif · 18+" else "Nonaktif", color = Muted, fontSize = 11.sp)
                    }
                    Switch(checked = state.adultModeEnabled, enabled = !blocked, onCheckedChange = onAdultModeChange)
                }
                Text("Kesadaran Lumi (opsional)", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Hanya potongan singkat ikut ke prompt. Bila memakai Cloud API, potongan itu ikut terkirim ke provider. Cuaca memakai lokasi kasar (dibulatkan ±11 km) ke Open-Meteo.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                    KawaiiChip(
                        "Baterai: ${if (state.awareness.battery) "Aktif" else "Mati"}",
                        enabled = !blocked,
                        onClick = { onAwarenessChange("battery", !state.awareness.battery) },
                    )
                    KawaiiChip(
                        "Kalender: ${if (state.awareness.calendar) "Aktif" else "Mati"}",
                        enabled = !blocked,
                        onClick = { onAwarenessChange("calendar", !state.awareness.calendar) },
                    )
                    KawaiiChip(
                        "Cuaca: ${if (state.awareness.weather) "Aktif" else "Mati"}",
                        enabled = !blocked,
                        onClick = { onAwarenessChange("weather", !state.awareness.weather) },
                    )
                }
                Text("Ringkasan pagi", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Notifikasi harian berisi sisa pengingat hari ini dan jumlah catatan. Dibuat di perangkat, tanpa internet.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                StyleOptionRow(
                    title = "Waktu",
                    options = listOf<Int?>(null) + MorningSummaryPrefs.PRESET_MINUTES,
                    selected = if (state.morning.enabled) state.morning.minuteOfDay else null,
                    label = { minute -> if (minute == null) "Mati" else MorningSummaryPrefs.formatMinute(minute) },
                    onSelect = { minute ->
                        if (!blocked) {
                            if (minute == null) {
                                onMorningChange(false, state.morning.minuteOfDay)
                            } else {
                                onMorningChange(true, minute)
                            }
                        }
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !blocked && draft.isNotBlank() && draft.trim() != state.systemPrompt,
                onClick = {
                    onSave(draft)
                    onDismiss()
                },
            ) { Text("Simpan", color = AccentDeep) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal", color = Muted) } },
    )
}

@Composable
private fun PersonalityDialog(
    personality: LumiPersonalityPreferences,
    onSave: (LumiPersonalityPreferences) -> Unit,
    onDismiss: () -> Unit,
) {
    var genki by remember(personality) { mutableStateOf(personality.genkiIntensity) }
    var affection by remember(personality) { mutableStateOf(personality.affectionIntensity) }
    var curiosity by remember(personality) { mutableStateOf(personality.curiosityIntensity) }
    var playfulness by remember(personality) { mutableStateOf(personality.playfulnessIntensity) }
    var focus by remember(personality) { mutableStateOf(personality.focusIntensity) }
    var formality by remember(personality) { mutableStateOf(personality.speakingStyle.formality) }
    var emojiLevel by remember(personality) { mutableStateOf(personality.speakingStyle.emoji) }
    var replyLength by remember(personality) { mutableStateOf(personality.speakingStyle.length) }
    var initiativeEnabled by remember(personality) { mutableStateOf(personality.initiative.enabled) }
    var initiativeIntensity by remember(personality) { mutableStateOf(personality.initiative.intensity) }
    var frequency by remember(personality) { mutableStateOf(personality.initiative.frequency) }
    var quietStartHour by remember(personality) {
        mutableStateOf(personality.initiative.quietHoursStartMinute / 60)
    }
    var quietEndHour by remember(personality) {
        mutableStateOf(personality.initiative.quietHoursEndMinute / 60)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = {
            Text(
                "Kepribadian & Inisiatif Lumi ♡",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Atur intensitas gaya Lumi. Mode perilaku dipilih otomatis dari konteks obrolan; Lumi tetap jadi dirinya sendiri di semua model.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                PersonalitySlider("Ceria (Genki)", genki) { genki = it }
                PersonalitySlider("Kelembutan (Affection)", affection) { affection = it }
                PersonalitySlider("Rasa penasaran (Curious)", curiosity) { curiosity = it }
                PersonalitySlider("Kejahilan (Playful)", playfulness) { playfulness = it }
                PersonalitySlider("Fokus & akurasi (Focus)", focus) { focus = it }
                Text(
                    "Gaya bicara",
                    color = AccentDeep,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                StyleOptionRow("Keformalan", LumiFormality.entries, formality, { it.label }) { formality = it }
                StyleOptionRow("Emoji", LumiEmojiLevel.entries, emojiLevel, { it.label }) { emojiLevel = it }
                StyleOptionRow("Panjang balasan", LumiReplyLength.entries, replyLength, { it.label }) {
                    replyLength = it
                }
                Text(
                    "Saat kamu terdengar lelah atau terbebani, Lumi otomatis beralih ke mode Tenang 🌙 yang lembut dan singkat.",
                    color = Muted,
                    fontSize = 10.sp,
                )
                Text(
                    "Inisiatif Lumi",
                    color = AccentDeep,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Notifikasi inisiatif",
                            color = TextDark,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "Sapaan, progres proyek, dan tindak lanjut pengingat.",
                            color = Muted,
                            fontSize = 11.sp,
                        )
                    }
                    Switch(
                        checked = initiativeEnabled,
                        onCheckedChange = { initiativeEnabled = it },
                    )
                }
                PersonalitySlider(
                    label = "Intensitas inisiatif",
                    value = initiativeIntensity,
                    enabled = initiativeEnabled,
                ) { initiativeIntensity = it }
                Text(
                    "Frekuensi inisiatif",
                    color = TextDark,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LumiInitiativeFrequency.entries.forEach { option ->
                        KawaiiChip(
                            label = if (option == frequency) "${option.label} ✓" else option.label,
                            enabled = initiativeEnabled,
                            onClick = { frequency = option },
                        )
                    }
                }
                Text(
                    "Jam tenang (tanpa notifikasi inisiatif)",
                    color = TextDark,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                QuietHourRow("Mulai", quietStartHour, initiativeEnabled) { quietStartHour = it }
                QuietHourRow("Selesai", quietEndHour, initiativeEnabled) { quietEndHour = it }
                Text(
                    "Nilai saat ini: Genki $genki% · Affection $affection% · Curious $curiosity% · Playful $playfulness% · Focus $focus%",
                    color = Muted,
                    fontSize = 10.sp,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        LumiPersonalityPreferences(
                            genkiIntensity = genki,
                            affectionIntensity = affection,
                            curiosityIntensity = curiosity,
                            playfulnessIntensity = playfulness,
                            focusIntensity = focus,
                            initiative = LumiInitiativePreferences(
                                enabled = initiativeEnabled,
                                intensity = initiativeIntensity,
                                frequency = frequency,
                                quietHoursStartMinute = quietStartHour * 60,
                                quietHoursEndMinute = quietEndHour * 60,
                            ),
                            speakingStyle = LumiSpeakingStyle(
                                formality = formality,
                                emoji = emojiLevel,
                                length = replyLength,
                            ),
                        ),
                    )
                    onDismiss()
                },
            ) { Text("Simpan", color = AccentDeep) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Batal", color = Muted) }
        },
    )
}

@Composable
private fun <T> StyleOptionRow(
    title: String,
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, color = TextDark, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            options.forEach { option ->
                KawaiiChip(
                    label = if (option == selected) "${label(option)} ✓" else label(option),
                    enabled = true,
                    onClick = { onSelect(option) },
                )
            }
        }
    }
}

@Composable
private fun PersonalitySlider(
    label: String,
    value: Int,
    enabled: Boolean = true,
    onChange: (Int) -> Unit,
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                color = if (enabled) TextDark else Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "$value%",
                color = if (enabled) AccentDeep else Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt().coerceIn(0, 100)) },
            valueRange = 0f..100f,
            enabled = enabled,
        )
    }
}

@Composable
private fun QuietHourRow(
    label: String,
    hour: Int,
    enabled: Boolean,
    onChange: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (enabled) TextDark else Muted,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            enabled = enabled,
            onClick = { onChange((hour + 23) % 24) },
        ) { Text("−", color = if (enabled) AccentDeep else Muted) }
        Text(
            String.format(Locale.US, "%02d:00", hour),
            color = if (enabled) AccentDeep else Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
        TextButton(
            enabled = enabled,
            onClick = { onChange((hour + 1) % 24) },
        ) { Text("+", color = if (enabled) AccentDeep else Muted) }
    }
}

@Composable
private fun RemindersDialog(
    reminders: List<LumiReminder>,
    notificationsGranted: Boolean,
    onDelete: (String) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var exactAlarmGranted by remember { mutableStateOf(canScheduleExactAlarms(context)) }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                exactAlarmGranted = canScheduleExactAlarms(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Pengingat Lumi ⏰", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!notificationsGranted) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF1F6)),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LumiBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "Izin notifikasi belum aktif",
                                color = AccentDeep,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                            Text(
                                "Lumi butuh izin notifikasi agar pengingat benar-benar muncul di HP.",
                                color = Muted,
                                fontSize = 11.sp,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton(onClick = onRequestNotificationPermission) {
                                    Text("Izinkan", color = AccentDeep)
                                }
                                TextButton(onClick = onOpenNotificationSettings) {
                                    Text("Pengaturan", color = AccentDeep)
                                }
                            }
                        }
                    }
                }
                if (!exactAlarmGranted) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF8E9)),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, LumiBorder),
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                "Alarm tepat belum diizinkan",
                                color = AccentDeep,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                            )
                            Text(
                                "Tanpa izin ini pengingat tetap dijadwalkan, tetapi bisa sedikit terlambat saat HP sedang hemat baterai.",
                                color = Muted,
                                fontSize = 11.sp,
                            )
                            TextButton(onClick = { openExactAlarmSettings(context) }) {
                                Text("Izinkan alarm tepat", color = AccentDeep)
                            }
                        }
                    }
                }
                if (reminders.isEmpty()) {
                    Text("Belum ada pengingat aktif.", color = TextDark, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                } else {
                    reminders.forEach { reminder ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = PanelSoft),
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, LumiBorder),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(start = 10.dp, top = 9.dp, bottom = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        formatReminderSchedule(reminder),
                                        color = AccentDeep,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        reminder.message,
                                        color = TextDark,
                                        fontSize = 13.sp,
                                    )
                                }
                                IconButton(onClick = { onDelete(reminder.id) }) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Hapus pengingat",
                                        tint = Muted,
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    "Perintah cepat di obrolan:",
                    color = AccentDeep,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "• ingatkan aku 10 menit lagi untuk minum obat\n" +
                        "• ingatkan aku besok jam 7 pagi untuk bangun\n" +
                        "• pasang alarm jam 6 pagi\n" +
                        "• pasang timer 5 menit untuk masak\n" +
                        "• buka WhatsApp / buka google.com\n" +
                        "• telepon 0812… / kirim sms ke 0812… isi halo",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) } },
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
    var fallbackModel by remember(state.cloudFallbackModel, provider) {
        mutableStateOf(if (provider == state.cloudProvider) state.cloudFallbackModel else "")
    }
    var baseUrl by remember(state.cloudBaseUrl, provider) {
        mutableStateOf(if (provider == state.cloudProvider) state.cloudBaseUrl else provider.defaultBaseUrl)
    }
    var apiKey by remember { mutableStateOf("") }
    val testScope = rememberCoroutineScope()
    var testText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val blocked = state.isBusy || state.isGenerating || state.cloudApiSaving
    val initialSaveTick = remember { state.cloudApiSaveTick }
    LaunchedEffect(state.cloudApiSaveTick, state.cloudApiError) {
        if (state.cloudApiSaveTick != initialSaveTick && state.cloudApiError == null) {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!state.cloudApiSaving) onDismiss() },
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Provider Cloud & API Key ♡", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Pilih provider cloud. API key disimpan terenkripsi di perangkat.", color = Muted, fontSize = 12.sp)
                Box {
                    OutlinedButton(
                        onClick = { expanded = true },
                        enabled = !blocked,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, LumiBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentDeep),
                    ) {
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
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Pink,
                        unfocusedBorderColor = LumiBorder,
                        cursorColor = AccentDeep,
                    ),
                )
                OutlinedTextField(
                    value = fallbackModel,
                    onValueChange = { fallbackModel = it },
                    label = { Text("Model cadangan (opsional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !blocked,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Pink,
                        unfocusedBorderColor = LumiBorder,
                        cursorColor = AccentDeep,
                    ),
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL (HTTPS)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 1,
                    maxLines = 2,
                    enabled = !blocked,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Pink,
                        unfocusedBorderColor = LumiBorder,
                        cursorColor = AccentDeep,
                    ),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API key (kosongkan jika profil provider ini sudah tersimpan)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    enabled = !blocked,
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Pink,
                        unfocusedBorderColor = LumiBorder,
                        cursorColor = AccentDeep,
                    ),
                )
                TextButton(
                    enabled = !blocked && !testing && apiKey.isNotBlank() && model.isNotBlank(),
                    onClick = {
                        testing = true
                        testText = "Menguji…"
                        val cfg = CloudApiConfig(provider, baseUrl.trim(), model.trim(), apiKey.trim())
                        testScope.launch {
                            testText = when (val r = CloudConnectionTester.test(cfg)) {
                                is CloudConnectionTester.Result.Ok -> "Berhasil: model membalas."
                                is CloudConnectionTester.Result.Failed -> "Gagal: ${r.message}"
                            }
                            testing = false
                        }
                    },
                ) { Text("Tes koneksi model", color = AccentDeep) }
                Text(
                    testText ?: "Isi API key baru untuk bisa menguji; key tersimpan tidak dipakai untuk tes.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                if (state.cloudConfigured) {
                    Text(
                        "✓ API key tersimpan & terenkripsi di perangkat (tidak ditampilkan).",
                        color = AccentDeep,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Tersimpan: ${state.cloudProvider.displayName} · ${state.cloudModel}" +
                            if (state.useCloudApi) " · sedang digunakan" else " · tidak aktif",
                        color = Muted,
                        fontSize = 11.sp,
                    )
                }
                if (state.cloudApiSaving) {
                    Text(
                        "Menyimpan & memverifikasi API key…",
                        color = AccentDeep,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                state.cloudApiError?.let { error ->
                    Text(
                        error,
                        color = Danger,
                        fontSize = 11.sp,
                    )
                }
                Text(
                    "Gemini menggunakan endpoint OpenAI-compatible Google. Custom API harus mendukung /chat/completions dan streaming SSE.",
                    color = Muted,
                    fontSize = 11.sp,
                )
                Text(
                    "Agar biaya tetap Rp0: gunakan kuota gratis Groq/Gemini, atau OpenRouter dengan Model ID berakhiran :free. Model berbayar dan model cadangan berbayar dapat menimbulkan biaya; kuota gratis dapat berubah.",
                    color = AccentDeep,
                    fontSize = 11.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onUseLocal,
                        enabled = !blocked,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, LumiBorder),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentDeep),
                    ) { Text("Pakai Lokal") }
                    if (state.cloudConfigured) {
                        OutlinedButton(
                            onClick = onUseCloud,
                            enabled = !blocked,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, LumiBorder),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentDeep),
                        ) { Text("Pakai Cloud") }
                    }
                }
            }
        },
        confirmButton = {
            val validBaseUrl = remember(provider, model, baseUrl, fallbackModel) {
                val trimmed = baseUrl.trim().trimEnd('/')
                trimmed.isNotEmpty() && runCatching {
                    CloudApiConfig(
                        provider = provider,
                        baseUrl = trimmed,
                        model = model.trim().ifBlank { "placeholder" },
                        apiKey = "placeholder",
                        fallbackModel = fallbackModel.trim(),
                    ).validate()
                }.isSuccess
            }
            TextButton(
                enabled = !blocked &&
                    (apiKey.isNotBlank() || (state.cloudConfigured && provider == state.cloudProvider)) &&
                    model.isNotBlank() && validBaseUrl,
                onClick = {
                    onSave(CloudApiConfig(provider, baseUrl.trim(), model.trim(), apiKey.trim(), fallbackModel.trim()))
                },
            ) {
                Text(
                    if (state.cloudApiSaving) "Menyimpan…" else "Simpan & gunakan",
                    color = if (blocked) Muted else AccentDeep,
                )
            }
        },
        dismissButton = {
            Row {
                if (state.cloudConfigured) {
                    TextButton(enabled = !blocked, onClick = onDelete) { Text("Hapus API", color = Danger) }
                }
                TextButton(enabled = !state.cloudApiSaving, onClick = onDismiss) { Text("Tutup", color = Muted) }
            }
        },
    )
}

private fun ChatUiState.displayExpression(): dev.lumia.lumichan.avatar.LumiAvatarExpression =
    transientExpression ?: LumiDayRhythm.applyRhythm(
        avatarState.expression,
        System.currentTimeMillis(),
        java.time.ZoneId.systemDefault(),
    )

@Composable
private fun ExpressionGalleryDialog(unlocked: Set<LumiAvatarExpression>, onDismiss: () -> Unit) {
    val all = LumiAvatarExpression.values().toList()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Koleksi ekspresi ${unlocked.size}/${all.size} ♡", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                all.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { expr ->
                            val has = expr in unlocked
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                if (has) {
                                    Image(
                                        painter = painterResource(faceResFor(expr)),
                                        contentDescription = expr.label,
                                        modifier = Modifier.size(64.dp).clip(CircleShape),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier.size(64.dp).background(Track, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) { Text("?", color = Muted, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
                                }
                                Text(if (has) expr.label else "???", fontSize = 11.sp, color = if (has) TextDark else Muted)
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                Text("Ketuk avatar, ajak ngobrol, atau tunggu mood Lumi berubah untuk membuka wajah baru.", color = Muted, fontSize = 11.sp)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = AccentDeep) } },
    )
}

@Composable
private fun FocusDialog(
    remainingSeconds: Int,
    onStart: (Int) -> Unit,
    onStop: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        titleContentColor = TextDark,
        textContentColor = TextDark,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Fokus bareng Lumi ♡", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (remainingSeconds > 0) {
                    Text("Sisa waktu ${LumiFocus.format(remainingSeconds)}", fontWeight = FontWeight.SemiBold)
                    Text("Timer berjalan selama aplikasi tetap terbuka.", color = Muted, fontSize = 11.sp)
                } else {
                    Text("Pilih durasi, Lumi menemani sampai selesai.", fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LumiFocus.PRESET_MINUTES.forEach { m -> KawaiiChip("$m mnt", enabled = true, onClick = { onStart(m) }) }
                    }
                    Text("Timer berjalan selama aplikasi tetap terbuka.", color = Muted, fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            if (remainingSeconds > 0) {
                TextButton(onClick = onStop) { Text("Hentikan", color = Danger) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup", color = Muted) } },
    )
}
