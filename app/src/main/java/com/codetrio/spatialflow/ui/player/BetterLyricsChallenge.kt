package com.codetrio.spatialflow.ui.player

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.codetrio.spatialflow.data.lyrics.security.BetterLyricsTokenManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
internal fun BetterLyricsChallenge(onVerified: (String) -> Unit, onFailure: () -> Unit) {
    val context = LocalContext.current
    val fail by rememberUpdatedState(onFailure)
    val verified by rememberUpdatedState(onVerified)
    var proof by remember { mutableStateOf<String?>(null) }
    val challengeToken = proof
    if (challengeToken == null) {
        Text("Complete the BetterLyrics verification.")
        val view = remember(context) {
            runCatching {
                ChallengeView(context) { result -> if (result == null) fail() else proof = result }
            }.getOrNull()
        }
        if (view != null) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(150.dp), onRelease = { it.release() })
        }
        LaunchedEffect(view) {
            if (view != null) delay(120_000)
            fail()
        }
    } else {
        Text("Verifying access…")
        LaunchedEffect(challengeToken) {
            try {
                verified(BetterLyricsTokenManager.exchange(challengeToken))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                fail()
            }
        }
    }
}

private const val PAGE_ORIGIN = "https://appassets.androidplatform.net"
private const val PROVIDER_ORIGIN = BetterLyricsTokenManager.ORIGIN
private const val CHALLENGE_PAGE = """
<!doctype html>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>body { margin: 0 } iframe { width: 100%; height: 140px; border: 0 }</style>
<iframe title="BetterLyrics verification"></iframe>
<script>
    const frame = document.querySelector('iframe');
    let port;
    window.addEventListener('message', event => {
        if (!port && event.data === 'connect' && event.ports.length === 1) {
            port = event.ports[0];
            frame.src = '$PROVIDER_ORIGIN/challenge';
            return;
        }
        if (!port || event.origin !== '$PROVIDER_ORIGIN' || event.source !== frame.contentWindow || !event.data) return;
        if (event.data.type === 'turnstile-token' && typeof event.data.token === 'string') {
            port.postMessage(event.data.token);
        } else if (['turnstile-error', 'turnstile-expired', 'turnstile-timeout'].includes(event.data.type)) {
            port.postMessage('');
        }
    });
</script>
"""

private class ChallengeView(context: Context, private val onResult: (String?) -> Unit) : WebView(context) {
    private var channel: WebMessagePort? = null
    private var started = false
    private var finished = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame || request.url.scheme != "https"

            override fun onPageFinished(view: WebView, url: String) {
                if (finished || channel != null || url != "$PAGE_ORIGIN/") return
                val ports = view.createWebMessageChannel()
                channel = ports[0]
                ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, message: WebMessage) {
                        finish(message.data?.takeIf { it.length in 1..2048 })
                    }
                })
                view.postWebMessage(WebMessage("connect", arrayOf(ports[1])), Uri.parse(PAGE_ORIGIN))
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame || request.url.toString() == "$PROVIDER_ORIGIN/challenge") finish(null)
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.url.toString() == "$PROVIDER_ORIGIN/challenge") finish(null)
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (started) return
        started = true
        loadDataWithBaseURL("$PAGE_ORIGIN/", CHALLENGE_PAGE, "text/html", "UTF-8", "$PAGE_ORIGIN/")
    }

    private fun finish(proof: String?) {
        if (finished) return
        finished = true
        onResult(proof)
    }

    fun release() {
        finished = true
        channel?.close()
        stopLoading()
        destroy()
    }
}
