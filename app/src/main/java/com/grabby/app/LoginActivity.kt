package com.grabby.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay

/** The site's own sign-in page. Grabby never sees the password; it only notices when the site has set its sign-in cookie. */
class LoginActivity : ComponentActivity() {
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        val site = Site.named(intent.getStringExtra("site")); val start = site.login ?: return finish()
        setContent {
            var host by remember { mutableStateOf(site.hosts[0]) }; var web by remember { mutableStateOf<WebView?>(null) }
            BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: finish() }
            LaunchedEffect(Unit) {
                while (!Accounts.signedIn(site)) delay(700)
                delay(900); CookieManager.getInstance().flush(); Downloads.retryAfterLogin(site); setResult(RESULT_OK); finish()
            }
            Column(Modifier.fillMaxSize().background(Ink.black).safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(Icons.close, "Close") { finish() }
                    Icon(Icons.lock, Modifier.padding(end = 8.dp), 16.dp, Ink.dim); T(host, Type.strong, lines = 1)
                }
                AndroidView({ c -> WebView(c).apply {
                    // Without a full height, pages sized to the screen come out blank.
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun doUpdateVisitedHistory(v: WebView, u: String, r: Boolean) { host = android.net.Uri.parse(u).host ?: host }
                        // Stay in the page; don't jump out to the site's own app.
                        override fun shouldOverrideUrlLoading(v: WebView, r: android.webkit.WebResourceRequest) = !r.url.scheme.orEmpty().startsWith("http")
                    }
                    setBackgroundColor(0xFF000000.toInt()); loadUrl(start); web = this
                } }, Modifier.fillMaxSize(), onRelease = { it.destroy() })
            }
        }
    }
    companion object { fun open(c: Context, site: Site) = c.startActivity(Intent(c, LoginActivity::class.java).putExtra("site", site.name)) }
}
