package com.codetrio.spatialflow.ui.lastfm

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy

@Composable
internal fun LastFmWebLogin(authUrl: String, onCancel: () -> Unit, onToken: (String) -> Unit) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding()) {
                TextButton(onClick = onCancel) { Text("Cancel sign-in") }
                AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        webViewClient = object : WebViewClient() {
                            private var delivered = false
                            private fun callback(url: android.net.Uri): Boolean {
                                if (url.scheme != "https" || url.host != "www.last.fm" || url.path != "/") return false
                                val token = url.getQueryParameter("token")?.takeIf { it.isNotBlank() } ?: return false
                                if (!delivered) { delivered = true; onToken(token) }
                                return true
                            }
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame) return false
                                val url = request.url
                                return callback(url) || url.scheme != "https" || url.host !in setOf("www.last.fm", "last.fm", "secure.last.fm")
                            }
                            override fun onPageFinished(view: WebView, url: String) { callback(android.net.Uri.parse(url)) }
                        }
                        loadUrl(authUrl)
                    }
                }, onRelease = { it.stopLoading(); it.destroy() })
            }
        }
    }
}
