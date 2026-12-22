package dev.lumia.lumichan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.lumia.lumichan.avatar.LumiAvatarImportPhase
import dev.lumia.lumichan.avatar.LumiAvatarImportUiState

/** MIME types offered to the system picker. Content is still verified after extraction. */
internal val AvatarArchiveMimeTypes = arrayOf("application/zip", "application/x-zip-compressed")

/**
 * Import dialog for a Cubism model archive. Pure rendering: every decision lives in the
 * controller. Dismissing the dialog never cancels a running import; use "Batalkan".
 */
@Composable
internal fun AvatarImportDialog(
    state: LumiAvatarImportUiState,
    onPick: () -> Unit,
    onCancel: () -> Unit,
    onAcknowledge: () -> Unit,
    onDismiss: () -> Unit,
) {
    val busy = state.isBusy
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Impor avatar") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (state.phase) {
                    LumiAvatarImportPhase.IDLE -> Text(
                        "Pilih arsip ZIP berisi model Cubism milikmu. Lumi hanya membuka berkas " +
                            "yang kamu pilih, menyimpannya di penyimpanan privat aplikasi, dan " +
                            "memeriksa strukturnya. Model belum ditampilkan.",
                    )

                    LumiAvatarImportPhase.PICKING -> {
                        Text("Menunggu kamu memilih berkas…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    LumiAvatarImportPhase.IMPORTING -> {
                        Text("Membuka arsip dengan aman…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    LumiAvatarImportPhase.VALIDATING -> {
                        Text("Memeriksa kelengkapan paket…")
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    LumiAvatarImportPhase.SUCCESS -> Text(
                        "Paket berhasil diimpor dan lengkap secara struktur. " +
                            "Model belum dimuat atau ditampilkan, karena pemuat Cubism belum tersedia.",
                    )

                    LumiAvatarImportPhase.ERROR -> {
                        Text(state.error?.userMessage ?: "Impor gagal.")
                        if (state.issueCodes.isNotEmpty() || state.manifestFailure != null) {
                            Text(
                                "Periksa bahwa arsip memuat berkas .model3.json, .moc3, dan tekstur .png " +
                                    "yang dirujuk manifest.",
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (state.phase) {
                LumiAvatarImportPhase.IDLE -> TextButton(onClick = onPick) { Text("Pilih ZIP") }
                LumiAvatarImportPhase.ERROR -> TextButton(onClick = onPick) { Text("Coba lagi") }
                LumiAvatarImportPhase.SUCCESS -> TextButton(onClick = {
                    onAcknowledge()
                    onDismiss()
                }) { Text("Selesai") }

                else -> TextButton(onClick = onCancel) { Text("Batalkan") }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                if (!busy) onAcknowledge()
                onDismiss()
            }) { Text(if (busy) "Sembunyikan" else "Tutup") }
        },
    )
}
