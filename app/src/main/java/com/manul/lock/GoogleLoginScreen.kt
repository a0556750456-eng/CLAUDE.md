package com.manul.lock

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceError
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

private const val GOOGLE_LOGIN_URL = "https://accounts.google.com/EmbeddedSetup"

/**
 * Wipes every WebView session trace in the app. CookieManager and
 * WebStorage are process-wide singletons shared by all WebViews, so
 * clearing only the oauth_token cookie (the old behaviour) left the
 * full Google session (SID and friends, localStorage) alive for the
 * next WebView anyone opened. [onCleared] runs after the async cookie
 * removal finishes, so a fresh login page never loads on top of the
 * previous account's session.
 */
private fun clearWebViewSessionData(webView: WebView?, onCleared: () -> Unit = {}) {
    webView?.apply {
        clearCache(true)
        clearHistory()
        clearFormData()
        clearSslPreferences()
    }
    WebStorage.getInstance().deleteAllData()
    val cookies = CookieManager.getInstance()
    cookies.removeAllCookies {
        cookies.flush()
        onCleared()
    }
}

@Composable
fun GoogleLoginScreen(
    hebrew: Boolean,
    busy: Boolean,
    error: String,
    onToken: (String, String) -> Unit,
    onError: (String) -> Unit,
    onCancel: () -> Unit,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var submitted by remember { mutableStateOf(false) }
    var disposed by remember { mutableStateOf(false) }
    BackHandler { if (!busy) onCancel() }
    DisposableEffect(Unit) {
        onDispose {
            disposed = true
            val view = webView
            webView = null
            view?.apply {
                stopLoading()
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                loadUrl("about:blank")
            }
            // Full session wipe, not just oauth_token: no Google
            // session may survive into the next WebView.
            clearWebViewSessionData(view)
            view?.destroy()
        }
    }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = onCancel, enabled = !busy) {
            Text(if (hebrew) "ביטול" else "Cancel")
        }
        if (busy) Text(if (hebrew) "מחבר חשבון..." else "Connecting account...")
        if (error.isNotBlank()) {
            Text(error, color = MaterialTheme.colorScheme.error)
            Button(onClick = {
                submitted = false
                val view = webView
                // Retry from a clean session, not the failed one.
                clearWebViewSessionData(view) {
                    if (!disposed) view?.loadUrl(GOOGLE_LOGIN_URL)
                }
            }, enabled = !busy) {
                Text(if (hebrew) "נסה שוב" else "Try again")
            }
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { context ->
                WebView(context).apply {
                    webView = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val blocked = request.isForMainFrame && !isGoogleLoginPage(request.url)
                            if (blocked) {
                                onError(if (hebrew) "דף ההתחברות הפנה לכתובת לא צפויה." else "Sign-in redirected to an unexpected address.")
                            }
                            return blocked
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) {
                                onError(if (hebrew) "טעינת ההתחברות נכשלה." else "Could not load Google sign-in.")
                            }
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            if (disposed || submitted || !isGoogleLoginPage(Uri.parse(url))) return
                            val cookies = CookieManager.getInstance().getCookie(url).orEmpty()
                            val token = try {
                                googleOAuthCookie(cookies) ?: return
                            } catch (_: IllegalArgumentException) {
                                onError(if (hebrew) "אסימון ההתחברות אינו תקין." else "Invalid sign-in token.")
                                return
                            }
                            submitted = true
                            view.evaluateJavascript(
                                "(function(){var e=document.querySelector('[data-profile-identifier][data-email]');return e?e.getAttribute('data-email'):null;})()",
                            ) { value ->
                                if (disposed) return@evaluateJavascript
                                if (!isGoogleLoginPage(Uri.parse(view.url.orEmpty()))) {
                                    submitted = false
                                    return@evaluateJavascript
                                }
                                val email = try {
                                    JSONObject("{\"email\":$value}").optString("email", "")
                                } catch (_: org.json.JSONException) {
                                    ""
                                }
                                if (email.contains('@')) {
                                    onToken(email, token)
                                } else {
                                    submitted = false
                                    onError(if (hebrew) "לא ניתן לזהות את כתובת החשבון." else "Could not identify the account email.")
                                }
                            }
                        }
                    }
                    // Load only after any previous WebView session
                    // in the app is fully cleared, so this login
                    // never starts already signed in as someone else.
                    clearWebViewSessionData(this) {
                        if (!disposed) loadUrl(GOOGLE_LOGIN_URL)
                    }
                }
            },
        )
    }
}

private fun isGoogleLoginPage(uri: Uri): Boolean =
    uri.scheme == "https" && uri.host == "accounts.google.com"

internal fun googleOAuthCookie(cookies: String): String? =
    cookies.split(';').asSequence().map(String::trim)
        .firstOrNull { it.startsWith("oauth_token=") }
        ?.substringAfter('=')?.takeIf(String::isNotBlank)
        ?.let { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }

internal fun parseGoogleAuthResponse(email: String, response: String): Pair<String, String> {
    val result = response.lineSequence().mapNotNull { line ->
        val index = line.indexOf('=')
        if (index < 1) null else line.substring(0, index) to line.substring(index + 1)
    }.toMap()
    val token = result["Token"]?.takeIf(String::isNotBlank)
        ?: throw IOException("Google did not return an AAS token")
    return (result["Email"]?.takeIf { it.contains('@') } ?: email) to token
}

fun exchangeGoogleLoginToken(email: String, oauthToken: String): Pair<String, String> {
    val parameters = mapOf(
        "Email" to email,
        "Token" to oauthToken,
        "service" to "ac2dm",
        "ACCESS_TOKEN" to "1",
        "get_accountid" to "1",
        "add_account" to "1",
        "callerPkg" to "com.google.android.gms",
        "callerSig" to "38918a453d07199354f8b19af05ec6562ced5788",
        "sdk_version" to "28",
        "google_play_services_version" to "19629032",
        "device_country" to Locale.getDefault().country.lowercase(Locale.US),
        "lang" to Locale.getDefault().toLanguageTag(),
        "droidguard_results" to "null",
    )
    val body = parameters.entries.joinToString("&") {
        "${URLEncoder.encode(it.key, "UTF-8")}=${URLEncoder.encode(it.value, "UTF-8")}"
    }
    val connection = (URL("https://android.clients.google.com/auth").openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 20_000
        requestMethod = "POST"
        doOutput = true
        instanceFollowRedirects = false
        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        setRequestProperty("app", "com.google.android.gms")
    }
    try {
        connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body) }
        if (connection.responseCode !in 200..299) throw IOException("Google sign-in exchange failed")
        val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        return parseGoogleAuthResponse(email, response)
    } finally {
        connection.disconnect()
    }
}
