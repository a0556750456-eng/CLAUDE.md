package com.manul.lock

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

private const val BROWSER_SITES = "stage7_browser_sites"

@Composable
fun BrowserSitesScreen(preferences: SharedPreferences, hebrew: Boolean, onBack: () -> Unit) {
    var sites by remember { mutableStateOf(preferences.getStringSet(BROWSER_SITES, emptySet()).orEmpty().toSet()) }
    var input by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val addSite = {
        val site = normalizeBrowserSite(input)
        if (site == null) error = true else {
            sites = sites + site
            preferences.edit().putStringSet(BROWSER_SITES, sites).apply()
            input = ""
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = onBack, modifier = Modifier.controllerActivation(onBack).focusRing().focusable()) { Text(if (hebrew) "חזרה" else "Back") }
        Text(if (hebrew) "ניהול אתרים מותרים" else "Manage allowed sites", style = MaterialTheme.typography.headlineSmall)
        Text(if (hebrew) "רק HTTPS; אישור דומיין מתיר גם את כל תתי-הדומיינים והנתיבים שלו." else "HTTPS only; approving a domain also permits all its subdomains and paths.")
        OutlinedTextField(input, { input = it; error = false }, Modifier.fillMaxWidth().focusRing(), label = { Text(if (hebrew) "דומיין או כתובת" else "Domain or URL") }, singleLine = true, isError = error)
        if (error) Text(if (hebrew) "כתובת HTTPS לא תקינה" else "Invalid HTTPS address", color = MaterialTheme.colorScheme.error)
        Button(onClick = addSite, modifier = Modifier.controllerActivation(addSite).focusRing().focusable()) { Text(if (hebrew) "הוספה" else "Add") }
        sites.sorted().forEach { site ->
            val removeSite = {
                sites = sites - site
                preferences.edit().putStringSet(BROWSER_SITES, sites).apply()
                Unit
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(site, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = removeSite, modifier = Modifier.controllerActivation(removeSite).focusRing().focusable()) { Text(if (hebrew) "הסרה" else "Remove") }
            }
        }
    }
}

@Composable
fun ManulBrowserScreen(
    preferences: SharedPreferences,
    hebrew: Boolean,
    onBack: () -> Unit,
    onManageSites: () -> Unit,
) {
    val sites = remember { preferences.getStringSet(BROWSER_SITES, emptySet()).orEmpty().toSet() }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var blocked by remember { mutableStateOf(false) }
    var blockedPage by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { webView?.stopLoading(); webView?.destroy(); webView = null }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        val controlsMaxHeight = maxHeight * 0.5f
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = controlsMaxHeight).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Button(onClick = onBack, modifier = Modifier.controllerActivation(onBack).focusRing().focusable()) { Text(if (hebrew) "חזרה להגדרות" else "Back to settings") }
                Text(if (hebrew) "HTTPS בלבד; JavaScript כבוי ולכן אתרים מסוימים לא יעבדו. הסינון כמיטב יכולת WebView ואינו חומת אש מובטחת." else "HTTPS only; JavaScript is disabled so some sites will not work. Filtering is best effort and not a guaranteed firewall.", style = MaterialTheme.typography.bodySmall)
                if (blocked) Text(if (hebrew) "הכתובת או משאב באתר חסומים" else "The address or a site resource was blocked", color = MaterialTheme.colorScheme.error)
                if (sites.isEmpty()) {
                    Text(if (hebrew) "אין אתרים מאושרים ברשימה." else "There are no approved sites.")
                    Button(onClick = onManageSites, modifier = Modifier.controllerActivation(onManageSites).focusRing().focusable()) {
                        Text(if (hebrew) "ניהול אתרים מותרים" else "Manage allowed sites")
                    }
                }
                if (sites.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val back = { blocked = false; blockedPage = false; webView?.takeIf { it.canGoBack() }?.goBack(); Unit }
                    val forward = { blocked = false; blockedPage = false; webView?.takeIf { it.canGoForward() }?.goForward(); Unit }
                    val refresh = { blocked = false; blockedPage = false; webView?.reload(); Unit }
                    OutlinedButton(onClick = back, modifier = Modifier.controllerActivation(back).focusRing().focusable()) { Text(if (hebrew) "אחורה" else "Back") }
                    OutlinedButton(onClick = forward, modifier = Modifier.controllerActivation(forward).focusRing().focusable()) { Text(if (hebrew) "קדימה" else "Forward") }
                    OutlinedButton(onClick = refresh, modifier = Modifier.controllerActivation(refresh).focusRing().focusable()) { Text(if (hebrew) "רענון" else "Refresh") }
                    sites.sorted().forEach { site ->
                        val openSite = {
                            if (isBrowserUrlAllowed(site, sites)) {
                                blocked = false
                                blockedPage = false
                                webView?.loadUrl(site)
                            } else {
                                blocked = true
                                blockedPage = true
                            }
                            Unit
                        }
                        OutlinedButton(onClick = openSite, modifier = Modifier.controllerActivation(openSite).focusRing().focusable()) { Text(site) }
                    }
                }
            }
            if (sites.isNotEmpty()) Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().focusRing().focusable(),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = false
                            settings.domStorageEnabled = false
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.setGeolocationEnabled(false)
                            settings.setSupportMultipleWindows(false)
                            settings.javaScriptCanOpenWindowsAutomatically = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            setDownloadListener { _, _, _, _, _ ->
                                Toast.makeText(context, if (hebrew) "הורדות חסומות" else "Downloads are blocked", Toast.LENGTH_SHORT).show()
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val denied = !isBrowserUrlAllowed(request.url.toString(), sites)
                                    if (denied) {
                                        blocked = true
                                        if (request.isForMainFrame) blockedPage = true
                                    }
                                    return denied
                                }
                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                                    val denied = !isBrowserUrlAllowed(url, sites)
                                    if (denied) { blocked = true; blockedPage = true }
                                    return denied
                                }
                                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                    if (!isBrowserUrlAllowed(url, sites)) {
                                        view.stopLoading()
                                        blocked = true
                                        blockedPage = true
                                    }
                                }
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    if (isBrowserUrlAllowed(request.url.toString(), sites)) return null
                                    view.post {
                                        blocked = true
                                        if (request.isForMainFrame) blockedPage = true
                                    }
                                    return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                }
                            }
                            webView = this
                            sites.sorted().firstOrNull { isBrowserUrlAllowed(it, sites) }?.let { loadUrl(it) }
                        }
                    },
                )
                if (blockedPage) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(24.dp)) {
                            Text(
                                if (hebrew) "הכתובת חסומה — האתר אינו ברשימת האתרים המותרים" else
                                    "Address blocked — the site is not on the allowlist",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                }
            }
        }
    }
}
