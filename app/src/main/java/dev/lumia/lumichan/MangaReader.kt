package dev.lumia.lumichan

import android.content.Intent
import android.graphics.Color
import android.webkit.SafeBrowsingResponse
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private const val LUMI_MANGA_URL = "https://lumi-ai-snowy.vercel.app/manga"
private const val LUMI_MANGA_HOST = "lumi-ai-snowy.vercel.app"

@Composable
internal fun MangaReaderDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var loadFailed by remember { mutableStateOf(false) }
    var pageReady by remember { mutableStateOf(false) }

    BackHandler(enabled = webView?.canGoBack() == true) {
        webView?.goBack()
    }

    DisposableEffect(webView) {
        onDispose {
            webView?.apply {
                stopLoading()
                webChromeClient = null
                webViewClient = WebViewClient()
                destroy()
            }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Lumi Manga ID",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Katalog, chapter, favorit, riwayat, dan reader web",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { webView?.reload() }) { Text("Muat ulang") }
                    TextButton(onClick = onClose) { Text("Tutup") }
                }

                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (loadFailed) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Halaman manga tidak berhasil ditampilkan. Periksa koneksi atau WebView Android, lalu coba muat ulang.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                loadFailed = false
                                progress = 0
                                webView?.clearCache(false)
                                webView?.reload()
                            }) { Text("Coba lagi") }
                            TextButton(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(LUMI_MANGA_URL)))
                            }) { Text("Buka di browser") }
                        }
                    }
                }

                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { viewContext ->
                        WebView(viewContext).apply {
                            webView = this
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.loadsImagesAutomatically = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            // Avoid stale/empty cached documents after a web deployment.
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.databaseEnabled = true
                            setBackgroundColor(Color.WHITE)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.setSupportMultipleWindows(false)
                            settings.safeBrowsingEnabled = true

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    progress = newProgress
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                    loadFailed = false
                                    pageReady = false
                                    progress = 0
                                }

                                override fun onPageFinished(view: WebView, url: String?) {
                                    progress = 100
                                    // A successful navigation can still leave an empty document in WebView.
                                    view.evaluateJavascript("(document.body?.innerText || document.body?.textContent || '').trim().length.toString()") { value ->
                                        pageReady = value != null && value != "null" && value.trim('"').toIntOrNull()?.let { it > 0 } == true
                                        if (!pageReady) loadFailed = true
                                    }
                                }

                                override fun onReceivedHttpError(
                                    view: WebView,
                                    request: WebResourceRequest,
                                    errorResponse: android.webkit.WebResourceResponse,
                                ) {
                                    if (request.isForMainFrame) loadFailed = true
                                }

                                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                    loadFailed = true
                                    webView = null
                                    return true
                                }

                                override fun onReceivedError(
                                    view: WebView,
                                    request: WebResourceRequest,
                                    error: android.webkit.WebResourceError,
                                ) {
                                    if (request.isForMainFrame) loadFailed = true
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView,
                                    request: WebResourceRequest,
                                ): Boolean {
                                    val target = request.url
                                    if (target.scheme == "https" && target.host == LUMI_MANGA_HOST) {
                                        return false
                                    }
                                    if (target.scheme == "https" || target.scheme == "http") {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, target))
                                        }
                                        return true
                                    }
                                    return true
                                }
                            }
                            loadUrl(LUMI_MANGA_URL)
                        }
                    },
                    update = { view ->
                        if (view.url == null) view.loadUrl(LUMI_MANGA_URL)
                    },
                )
            }
        }
    }
}

@Composable
internal fun AboutDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tentang Lumi-chan ♡", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Lumi-chan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Teman AI Android dengan dukungan model cloud dan lokal, memori percakapan, avatar, serta berbagai alat produktivitas.")
                Text("Created by Ororaiss", fontWeight = FontWeight.SemiBold)
                Text("Email: LumiaChuu@hotmail.com", color = MaterialTheme.colorScheme.primary)
                Text("Version 0.20.0", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}
