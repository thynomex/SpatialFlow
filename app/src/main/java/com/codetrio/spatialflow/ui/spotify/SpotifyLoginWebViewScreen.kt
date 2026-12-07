package com.codetrio.spatialflow.ui.spotify

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.codetrio.spatialflow.data.spotify.SpotifyAuthState
import com.codetrio.spatialflow.data.spotify.SpotifyCredential
import com.codetrio.spatialflow.data.spotify.SpotifyWebTokenExchange
import com.codetrio.spatialflow.viewmodel.SpotifyViewModel

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyLoginWebViewScreen(
    onBack: () -> Unit,
    viewModel: SpotifyViewModel = viewModel(),
) {
    val context = LocalContext.current
    val auth by viewModel.authState.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    val currentBack by rememberUpdatedState(onBack)
    var manual by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var webError by remember { mutableStateOf<String?>(null) }
    val webView = remember(context, viewModel) {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.setSupportMultipleWindows(false)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                private val submitted = java.util.concurrent.atomic.AtomicBoolean(false)
                private var pendingCookieFallback: Runnable? = null

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    val blocked = !isLoginHost(uri)
                    if (blocked && request.isForMainFrame) webError = "Use Spotify email login here, or paste a token with Manual login."
                    return blocked
                }

                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                ): android.webkit.WebResourceResponse? {
                    val uri = request?.url ?: return null
                    if (!submitted.get() && isSpotifyApiHost(uri)) {
                        val authHeader = request.requestHeaders?.entries
                            ?.firstOrNull { it.key.equals("Authorization", ignoreCase = true) }
                            ?.value
                        if (authHeader != null && authHeader.startsWith("Bearer ", ignoreCase = true)) {
                            val token = authHeader.substring(7).trim()
                            if (token.length >= 24 && submitted.compareAndSet(false, true)) {
                                post {
                                    pendingCookieFallback?.let { removeCallbacks(it) }
                                    pendingCookieFallback = null
                                    viewModel.connectWithDirectToken(token)
                                }
                            }
                        }
                    }
                    return null
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) { loading = true }

                override fun onPageFinished(view: WebView?, url: String?) {
                    loading = false
                    if (submitted.get() || url == null || !isLoginHost(Uri.parse(url))) return
                    val cookie = CookieManager.getInstance().getCookie("https://open.spotify.com") ?: return
                    val credential = try { SpotifyCredential.extractCookie(cookie) } catch (_: IllegalArgumentException) { return }
                    // Give open.spotify.com a brief window to fire its first authenticated API call so we capture
                    // the live Bearer token directly; otherwise fall back cleanly to sp_dc cookie exchange.
                    val fallback = Runnable {
                        if (submitted.compareAndSet(false, true)) {
                            viewModel.connectWithCookies("sp_dc=$credential")
                        }
                    }
                    pendingCookieFallback?.let { removeCallbacks(it) }
                    pendingCookieFallback = fallback
                    postDelayed(fallback, if (Uri.parse(url).host == "open.spotify.com") 2200L else 500L)
                }

                override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                    handler?.cancel()
                    loading = false
                    webError = "The secure Spotify connection failed. Check your connection and retry."
                }
            }
            loadUrl(SpotifyWebTokenExchange.LOGIN_URL)
        }
    }
    DisposableEffect(webView) {
        onDispose {
            webView.stopLoading()
            webView.webViewClient = WebViewClient()
            webView.webChromeClient = null
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            webView.removeAllViews()
            webView.destroy()
            clearSpotifyWebCookies()
        }
    }
    LaunchedEffect(auth) { if (auth == SpotifyAuthState.Connected) currentBack() }
    BackHandler { if (manual) { manual = false; input = "" } else if (webView.canGoBack()) webView.goBack() else currentBack() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onBack) { Text("Back") }
                TextButton(onClick = { manual = true }) { Text("Manual login") }
            }
            if (loading || auth == SpotifyAuthState.Authenticating) LinearProgressIndicator(Modifier.fillMaxWidth())
            (error ?: webError)?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            AndroidView(factory = { webView }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
    if (manual) {
        ModalBottomSheet(onDismissRequest = { manual = false; input = "" }) {
            Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Connect your Spotify", style = MaterialTheme.typography.headlineSmall)
                Text("Paste sp_dc / Bearer Token. Credentials are encrypted on this device and sent only to Spotify.")
                OutlinedTextField(value = input, onValueChange = { input = it }, label = { Text("Cookie or bearer token") },
                    modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password), singleLine = true)
                Button(enabled = input.isNotBlank() && auth != SpotifyAuthState.Authenticating, onClick = {
                    viewModel.loginWithManualToken(input)
                    input = ""
                    manual = false
                }, modifier = Modifier.fillMaxWidth()) { Text("Connect") }
            }
        }
    }
}

private fun isLoginHost(uri: Uri): Boolean = uri.scheme == "https" && uri.host in setOf(
    "accounts.spotify.com",
    "open.spotify.com",
    "challenge.spotify.com",
    "login5.spotify.com"
) && (uri.port == -1 || uri.port == 443) && uri.userInfo == null

private fun isSpotifyApiHost(uri: Uri): Boolean = uri.scheme == "https" && uri.host in setOf(
    "api.spotify.com",
    "api-partner.spotify.com"
) && (uri.port == -1 || uri.port == 443) && uri.userInfo == null

internal fun clearSpotifyWebCookies() {
    val manager = CookieManager.getInstance()
    for (host in listOf("open.spotify.com", "accounts.spotify.com")) {
        val url = "https://$host"
        manager.getCookie(url)?.split(';')?.map { it.substringBefore('=').trim() }?.filter { it.isNotBlank() }?.forEach { name ->
            for (domain in listOf(host, ".spotify.com")) {
                manager.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Domain=$domain; Path=/; Secure; HttpOnly")
            }
        }
    }
    manager.flush()
}
