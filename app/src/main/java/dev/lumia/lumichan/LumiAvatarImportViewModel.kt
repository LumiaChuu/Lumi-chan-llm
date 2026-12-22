package dev.lumia.lumichan

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lumia.lumichan.avatar.LumiAvatarArchiveOpener
import dev.lumia.lumichan.avatar.LumiAvatarImportController
import dev.lumia.lumichan.avatar.LumiAvatarImportUiState
import dev.lumia.lumichan.avatar.LumiAvatarStartupRecovery
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/**
 * Android host for [LumiAvatarImportController].
 *
 * Owns only Android-specific wiring: where packages live (app-private `filesDir`), how a
 * picked `content://` URI becomes a stream (`ContentResolver.openInputStream`, never a file
 * path), and where diagnostics go. The state machine itself is plain JVM code.
 *
 * The ViewModel survives configuration changes, so an import keeps running and its state is
 * not lost on rotation. Clearing the ViewModel cancels the import and cleans up.
 */
class LumiAvatarImportViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext
    private val packagesDirectory = File(appContext.filesDir, PACKAGES_PATH)

    private val recovery = LumiAvatarRecoveryHolder.get(packagesDirectory) { event ->
        LumiDiagnostics.record(appContext, event)
    }

    private val controller = LumiAvatarImportController(
        scope = viewModelScope,
        ioDispatcher = Dispatchers.IO,
        packagesDirectory = packagesDirectory,
        awaitRecovery = recovery::awaitCompleted,
        onDiagnostic = { event -> LumiDiagnostics.record(appContext, event) },
    )

    val uiState: StateFlow<LumiAvatarImportUiState> = controller.state

    init {
        // Off the main thread and non-blocking: the first import simply waits for it.
        recovery.ensureStarted()
    }

    /** Returns true if the caller may now launch the document picker. */
    fun requestPick(): Boolean = controller.requestPick()

    /** Delivers the picker result; `null` means the user backed out. */
    fun onDocumentPicked(uri: Uri?) {
        controller.onPicked(
            uri?.let { picked ->
                LumiAvatarArchiveOpener { appContext.contentResolver.openInputStream(picked) }
            },
        )
    }

    fun cancel() = controller.cancel()

    fun acknowledgeResult() = controller.acknowledgeResult()

    companion object {
        /** `filesDir/avatar/packages`: app-private, never shared storage. */
        const val PACKAGES_PATH = "avatar/packages"
    }
}

/**
 * Process-wide holder so interrupted-import cleanup runs once per process, before any import
 * in that process, no matter how many ViewModel instances come and go.
 */
internal object LumiAvatarRecoveryHolder {
    private val processScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var instance: LumiAvatarStartupRecovery? = null

    @Synchronized
    fun get(packagesDirectory: File, onDiagnostic: (String) -> Unit): LumiAvatarStartupRecovery =
        instance ?: LumiAvatarStartupRecovery(
            packagesDirectory = packagesDirectory,
            scope = processScope,
            ioDispatcher = Dispatchers.IO,
            onDiagnostic = onDiagnostic,
        ).also { instance = it }
}
