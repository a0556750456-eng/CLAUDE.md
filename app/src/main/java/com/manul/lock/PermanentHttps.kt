package com.manul.lock

import android.net.Network
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.Certificate
import java.util.Collections
import java.util.Locale
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * HTTPS for Manul's permanent infrastructure domains (GitHub and
 * Supabase) and DNS-over-HTTPS on port 443 for allowed domains.
 *
 * The normal Android resolver is tried first. If it cannot resolve or
 * reach a permanent host — for example a router blocks DNS on ports
 * 53 and 853 while the VPN is on — the name is resolved with DoH on
 * port 443 and the TLS connection is opened directly to that address
 * with the original SNI and hostname verification. This is only a
 * name-resolution fallback for the permanent allowlist; it never
 * proxies arbitrary traffic and never opens the rest of the internet.
 */
internal object PermanentHttps {
    /**
     * Exact infrastructure hosts only -- never a whole suffix.
     * "github.com" as a suffix also exempted gist/pages/user-content
     * subdomains, and "supabase.co" exempted every other customer's
     * project; both bypassed a fully blocked app and Strict for any
     * app on the device. The update/management chain needs exactly:
     * the GitHub API, the release-download entry point and its two
     * redirect hosts, raw blocklists, and Manul's own configured
     * Supabase project host (below).
     */
    val infrastructureHosts = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "raw.githubusercontent.com",
        // Blocklist mirror fallback, Manul's own downloads only.
        "cdn.jsdelivr.net",
    )

    /** Manul's configured Supabase project host, or null if unset. */
    fun configuredSupabaseHost(): String? = runCatching {
        URL(BuildConfig.SUPABASE_URL.trim()).host
            ?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT)
            ?.takeIf { it.endsWith(".supabase.co") && it.count { c -> c == '.' } == 2 }
    }.getOrNull()

    fun isPermanentHost(host: String?): Boolean {
        val normalized = host?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT).orEmpty()
        return normalized in infrastructureHosts ||
            (normalized.isNotEmpty() && normalized == configuredSupabaseHost())
    }

    fun open(url: URL): HttpURLConnection =
        if (url.protocol == "https" && isPermanentHost(url.host)) {
            PermanentHttpsURLConnection(url)
        } else {
            url.openConnection() as HttpURLConnection
        }

    fun open(url: String): HttpURLConnection = open(URL(url))
}

/**
 * One DoH endpoint must never consume the whole deadline: a silently
 * dropped first endpoint (filtered network, dead anycast route) used
 * to eat the entire budget as its connect timeout, so the remaining
 * endpoints were never tried and the check reported "DNS blocked in
 * the router" even on a working network.
 */
internal fun dohEndpointTimeoutMillis(remainingMillis: Int, endpointsLeft: Int): Int {
    if (remainingMillis <= 0 || endpointsLeft <= 0) return 0
    return (remainingMillis / endpointsLeft).coerceAtLeast(250)
}

/**
 * Connect candidates for a permanent host: IPv4 first. A broken or
 * unreachable IPv6 route must not burn a full connect timeout per
 * AAAA record before the working IPv4 address is tried.
 */
internal fun orderAddressesForConnect(addresses: List<InetAddress>): List<InetAddress> =
    addresses.distinct().sortedBy { if (it is java.net.Inet6Address) 1 else 0 }

/** Per-address connect cap inside the manual client (see above). */
internal fun manualConnectTimeoutMillis(requestedMillis: Int, candidateCount: Int): Int =
    if (candidateCount > 1) {
        requestedMillis.coerceAtMost(6_000).coerceAtLeast(1_000)
    } else {
        requestedMillis.coerceAtLeast(1_000)
    }

/**
 * Honest, evidence-based description of one network failure. The old
 * message claimed "no internet or DNS blocked in the router" for
 * every failure, including Manul's own tunnel/DNS path failing while
 * the network worked fine — a diagnosis nothing had proven.
 */
internal fun describeNetworkFailure(error: Throwable): String {
    var current: Throwable? = error
    var deepest: Throwable = error
    while (current != null) {
        deepest = current
        val kind = when (current) {
            is UnknownHostException -> "שם המארח לא נפתר לכתובת"
            is SocketTimeoutException -> "פג זמן ההמתנה לחיבור/לתשובה"
            is ConnectException -> "החיבור לשרת נדחה או לא הושלם"
            is NoRouteToHostException -> "אין נתיב רשת לשרת"
            is SSLException -> "אימות ה־TLS/התעודה נכשל"
            is SocketException -> "החיבור נקטע"
            else -> null
        }
        if (kind != null) {
            val detail = current.message?.takeIf { it.isNotBlank() }
            return if (detail != null) {
                "$kind (${current.javaClass.simpleName}: $detail)"
            } else {
                "$kind (${current.javaClass.simpleName})"
            }
        }
        current = current.cause
    }
    val detail = deepest.message?.takeIf { it.isNotBlank() }
    return if (detail != null) {
        "${deepest.javaClass.simpleName}: $detail"
    } else {
        deepest.javaClass.simpleName
    }
}

/** Final failure text: what was tried and what actually failed. */
internal fun permanentHttpsFailureMessage(
    host: String,
    attempts: List<Pair<String, Throwable>>,
): String {
    val detail = attempts.joinToString("; ") { (label, error) ->
        "$label: ${describeNetworkFailure(error)}"
    }
    return "אי אפשר להגיע ל־$host. $detail. " +
        "לא הוכח שאין אינטרנט או שה־DNS חסום בראוטר; נסה שוב, " +
        "ואם זה חוזר שלח את ההודעה הזאת בדיוק."
}

internal class PermanentHttpsURLConnection(url: URL) : HttpsURLConnection(url) {
    private val requestHeaders = LinkedHashMap<String, MutableList<String>>()
    private val requestBody = ByteArrayOutputStream()
    private var executed = false
    private var disconnected = false
    private var delegate: HttpsURLConnection? = null
    private var manual: ManualHttpsResponse? = null
    private var statusCode = -1
    private var statusMessage: String? = null
    private var responseHeaders: Map<String?, List<String>> = emptyMap()
    private var customHostnameVerifier: HostnameVerifier? = null
    private var customSocketFactory: SSLSocketFactory? = null

    // HttpURLConnection.setRequestMethod rejects PATCH (and any other
    // extension method) with ProtocolException "Invalid HTTP method".
    // Supabase PostgREST updates need PATCH, so the method is kept here
    // and PATCH is sent through the manual TLS client, which writes the
    // request line itself.
    private var customRequestMethod: String = "GET"

    override fun setRequestMethod(method: String) {
        check(!executed) { "Already connected" }
        customRequestMethod = method.uppercase(Locale.ROOT)
    }

    override fun getRequestMethod(): String = customRequestMethod

    init {
        doInput = true
        instanceFollowRedirects = true
    }

    override fun setRequestProperty(key: String, value: String) {
        check(!executed) { "Already connected" }
        val existing = requestHeaders.keys.firstOrNull { it.equals(key, ignoreCase = true) }
        if (existing != null && existing != key) requestHeaders.remove(existing)
        requestHeaders[key] = mutableListOf(value)
    }

    override fun addRequestProperty(key: String, value: String) {
        check(!executed) { "Already connected" }
        val existing = requestHeaders.keys.firstOrNull { it.equals(key, ignoreCase = true) }
        requestHeaders.getOrPut(existing ?: key) { mutableListOf() }.add(value)
    }

    override fun getRequestProperty(key: String): String? =
        requestHeaders.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
            ?.value?.lastOrNull()

    override fun getRequestProperties(): Map<String, List<String>> =
        Collections.unmodifiableMap(
            requestHeaders.mapValues { Collections.unmodifiableList(it.value.toList()) },
        )

    override fun getOutputStream(): OutputStream {
        if (!doOutput) throw ProtocolException("doOutput is false")
        if (executed) throw ProtocolException("Already connected")
        return requestBody
    }

    override fun connect() {
        execute()
    }

    override fun disconnect() {
        disconnected = true
        runCatching { delegate?.disconnect() }
        runCatching { manual?.close() }
    }

    override fun usingProxy(): Boolean = delegate?.usingProxy() ?: false

    override fun getResponseCode(): Int {
        execute()
        return statusCode
    }

    override fun getResponseMessage(): String? {
        execute()
        return statusMessage
    }

    override fun getInputStream(): InputStream {
        execute()
        delegate?.let { return it.inputStream }
        val response = manual ?: throw IOException("אין חיבור לשרת.")
        if (statusCode >= 400) {
            throw IOException("השרת החזיר HTTP $statusCode")
        }
        return response.body
    }

    override fun getErrorStream(): InputStream? {
        execute()
        delegate?.let { return it.errorStream }
        return if (statusCode >= 400) manual?.body else null
    }

    override fun getHeaderField(name: String?): String? {
        execute()
        if (name == null) return responseHeaders[null]?.firstOrNull()
        return responseHeaders.entries
            .firstOrNull { it.key?.equals(name, ignoreCase = true) == true }
            ?.value?.lastOrNull()
    }

    override fun getHeaderFields(): Map<String?, List<String>> {
        execute()
        return responseHeaders
    }

    override fun getContentLengthLong(): Long =
        getHeaderField("Content-Length")?.toLongOrNull() ?: -1L

    override fun getContentType(): String? = getHeaderField("Content-Type")

    override fun getContentEncoding(): String? = getHeaderField("Content-Encoding")

    override fun setHostnameVerifier(verifier: HostnameVerifier?) {
        customHostnameVerifier = verifier
        delegate?.hostnameVerifier = verifier
    }

    override fun getHostnameVerifier(): HostnameVerifier? =
        customHostnameVerifier ?: delegate?.hostnameVerifier

    override fun setSSLSocketFactory(factory: SSLSocketFactory?) {
        customSocketFactory = factory
        delegate?.sslSocketFactory = factory
    }

    override fun getSSLSocketFactory(): SSLSocketFactory? =
        customSocketFactory ?: delegate?.sslSocketFactory

    override fun getCipherSuite(): String =
        manual?.session?.cipherSuite ?: delegate?.cipherSuite ?: ""

    override fun getLocalCertificates(): Array<Certificate>? =
        manual?.session?.localCertificates ?: delegate?.localCertificates

    override fun getServerCertificates(): Array<Certificate> =
        manual?.session?.peerCertificates ?: delegate?.serverCertificates
            ?: throw SSLPeerUnverifiedException("אין חיבור TLS פעיל.")

    override fun setFixedLengthStreamingMode(contentLength: Int) {
        // The body is buffered so a DNS failure can be retried through
        // DoH without asking the caller to write it again.
    }

    override fun setFixedLengthStreamingMode(contentLength: Long) {
        // See above.
    }

    override fun setChunkedStreamingMode(chunkLength: Int) {
        // See above.
    }

    private fun execute() {
        if (executed) return
        if (disconnected) throw IOException("החיבור נסגר.")
        executed = true
        val body = requestBody.toByteArray()
        // Methods HttpURLConnection cannot send (PATCH above all) go
        // straight to the manual client instead of failing locally.
        if (customRequestMethod !in DELEGATE_METHODS) {
            executeManual(body)
            return
        }
        // While Manul's own tunnel is up, the delegate connection is
        // the suspect path: its DNS goes through Manul's tunnel
        // resolver and its socket cannot be protect()ed or bound to
        // the physical network, so Manul could block its own update
        // check while every other app browsed fine — and then blame
        // the router. The manual client protect()s its socket, binds
        // the underlay and falls back to DoH, so it goes first then;
        // the delegate remains the fallback. Without a tunnel the
        // normal Android resolver/connection goes first, then manual,
        // then one delegate retry (a transient SERVFAIL/reset must
        // not fail the whole check on a working network).
        val attempts = mutableListOf<Pair<String, Throwable>>()
        // Tunnel up: manual, delegate, then manual once more. The
        // first manual attempt can fail transiently while the tunnel
        // is being re-established (protect() returns false for a
        // session Android already tore down, #193); by the retry the
        // replacement tunnel is up and protect() works again, while
        // the delegate in between covers a merely slow resolver.
        val order = if (ManulVpnService.isTunnelActive()) {
            listOf("manual", "delegate", "manual")
        } else {
            listOf("delegate", "manual", "delegate")
        }
        for ((index, kind) in order.withIndex()) {
            try {
                if (kind == "manual") {
                    executeManual(body)
                } else {
                    executeDelegate(body)
                }
                return
            } catch (error: Exception) {
                if (error is IOException && !isRetryableNetworkFailure(error)) {
                    throw error
                }
                if (error !is IOException && error !is RuntimeException) throw error
                attempts += (if (kind == "manual" && index > 0 &&
                    order.first() == "manual"
                ) {
                    "ניסיון ישיר מוגן חוזר (כולל DNS דרך HTTPS)"
                } else if (kind == "manual") {
                    "ניסיון ישיר מוגן (כולל DNS דרך HTTPS)"
                } else if (index == 0) {
                    "חיבור רגיל"
                } else {
                    "חיבור רגיל חוזר"
                }) to error
                runCatching { delegate?.disconnect() }
                delegate = null
                runCatching { manual?.close() }
                manual = null
                statusCode = -1
                // Brief pause before a retry so a transient resolver
                // failure is not retried into the same instant.
                if (index < order.lastIndex) {
                    runCatching { Thread.sleep(400L) }
                }
            }
        }
        throw IOException(
            permanentHttpsFailureMessage(url.host, attempts),
            attempts.lastOrNull()?.second,
        ).apply {
            attempts.dropLast(1).forEach { addSuppressed(it.second) }
        }
    }

    private fun executeDelegate(body: ByteArray) {
        val connection = url.openConnection() as HttpsURLConnection
        delegate = connection
        connection.connectTimeout = connectTimeout
        connection.readTimeout = readTimeout
        connection.requestMethod = requestMethod
        connection.doInput = doInput
        connection.doOutput = doOutput
        connection.useCaches = useCaches
        connection.instanceFollowRedirects = instanceFollowRedirects
        customHostnameVerifier?.let { connection.hostnameVerifier = it }
        customSocketFactory?.let { connection.sslSocketFactory = it }
        requestHeaders.forEach { (name, values) ->
            values.forEachIndexed { index, value ->
                if (index == 0) connection.setRequestProperty(name, value)
                else connection.addRequestProperty(name, value)
            }
        }
        if (doOutput) {
            connection.outputStream.use { it.write(body) }
        }
        statusCode = connection.responseCode
        statusMessage = connection.responseMessage
        responseHeaders = connection.headerFields
    }

    private fun executeManual(body: ByteArray) {
        val response = ManualHttpsClient.execute(
            url = url,
            method = requestMethod,
            headers = requestHeaders,
            body = if (doOutput) body else null,
            connectTimeoutMillis = connectTimeout.takeIf { it > 0 } ?: 15_000,
            readTimeoutMillis = readTimeout.takeIf { it > 0 } ?: 20_000,
            followRedirects = instanceFollowRedirects,
            sslSocketFactory = customSocketFactory,
            hostnameVerifier = customHostnameVerifier,
            protectSocket = { socket -> ManulVpnService.protectInfrastructureSocket(socket) },
            // Bind the physical underlay as well as protect()ing:
            // protect alone left the socket on the VPN default
            // network on some devices, so Manul's own tunnel could
            // still swallow its update check.
            bindNetwork = ManulVpnService.infrastructureNetwork(),
            allowedHost = { host -> PermanentHttps.isPermanentHost(host) },
        )
        manual = response
        statusCode = response.statusCode
        statusMessage = response.statusMessage
        responseHeaders = response.headers
    }

    private companion object {
        /** The only methods java.net.HttpURLConnection accepts. */
        val DELEGATE_METHODS = setOf("GET", "POST", "HEAD", "OPTIONS", "PUT", "DELETE", "TRACE")
    }

    private fun isRetryableNetworkFailure(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is UnknownHostException ||
                current is ConnectException ||
                current is NoRouteToHostException ||
                current is SocketTimeoutException ||
                current is SocketException ||
                current is SSLException
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }
}

internal class ManualHttpsResponse(
    val statusCode: Int,
    val statusMessage: String?,
    val headers: Map<String?, List<String>>,
    val body: InputStream,
    val session: SSLSession?,
    private val closeAction: () -> Unit,
) {
    fun close() {
        runCatching { body.close() }
        runCatching { closeAction() }
    }
}

internal object ManualHttpsClient {
    fun execute(
        url: URL,
        method: String,
        headers: Map<String, List<String>>,
        body: ByteArray?,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        followRedirects: Boolean,
        sslSocketFactory: SSLSocketFactory? = null,
        hostnameVerifier: HostnameVerifier? = null,
        protectSocket: (Socket) -> Boolean = { true },
        bindNetwork: Network? = null,
        allowedHost: (String) -> Boolean = { true },
        redirectCount: Int = 0,
    ): ManualHttpsResponse {
        require(url.protocol == "https") { "Only HTTPS is supported" }
        require(allowedHost(url.host)) { "Host is not allowed: ${url.host}" }
        // Normal resolver first (this client is also the PATCH path, not
        // only the DNS-blocked fallback); DoH on 443 is the fallback
        // when the system resolver cannot answer. The resolver error
        // is kept for diagnosis instead of being swallowed and later
        // reported as a proven router block.
        var systemError: Exception? = null
        val systemAddresses = if (isIpLiteral(url.host)) {
            listOf(InetAddress.getByName(url.host))
        } else {
            try {
                InetAddress.getAllByName(url.host).toList()
            } catch (error: Exception) {
                systemError = error
                emptyList()
            }
        }
        var dohError: Exception? = null
        fun dohAddresses(): List<InetAddress> = if (isIpLiteral(url.host)) {
            emptyList()
        } else {
            try {
                DohClient.resolveAddresses(
                    host = url.host,
                    timeoutMillis = connectTimeoutMillis.coerceAtLeast(1_000),
                    protectSocket = protectSocket,
                    bindNetwork = bindNetwork,
                )
            } catch (error: Exception) {
                dohError = error
                emptyList()
            }
        }
        var lastError: Exception? = null
        // DoH is only queried after every system-resolved address
        // failed. IPv4 candidates go first and each connect is
        // capped, so one dead address cannot eat the whole check.
        fun tryAddresses(addresses: List<InetAddress>): ManualHttpsResponse? {
            val ordered = orderAddressesForConnect(addresses)
            val perAddressConnectTimeout =
                manualConnectTimeoutMillis(connectTimeoutMillis, ordered.size)
            for (address in ordered) {
                try {
                    val response = executeAtAddress(
                        url = url,
                        address = address,
                        method = method,
                        headers = headers,
                        body = body,
                        connectTimeoutMillis = perAddressConnectTimeout,
                        readTimeoutMillis = readTimeoutMillis,
                        sslSocketFactory = sslSocketFactory,
                        hostnameVerifier = hostnameVerifier,
                        protectSocket = protectSocket,
                        bindNetwork = bindNetwork,
                    )
                    val location = response.headers.entries
                        .firstOrNull { it.key?.equals("Location", ignoreCase = true) == true }
                        ?.value?.lastOrNull()
                    if (followRedirects && response.statusCode in 300..399 && location != null &&
                        (method.equals("GET", true) || method.equals("HEAD", true))
                    ) {
                        if (redirectCount >= 5) {
                            response.close()
                            throw IOException("יותר מדי הפניות מהשרת.")
                        }
                        val next = URL(url, location)
                        response.close()
                        return execute(
                            url = next,
                            method = method,
                            headers = headers,
                            body = null,
                            connectTimeoutMillis = connectTimeoutMillis,
                            readTimeoutMillis = readTimeoutMillis,
                            followRedirects = followRedirects,
                            sslSocketFactory = sslSocketFactory,
                            hostnameVerifier = hostnameVerifier,
                            protectSocket = protectSocket,
                            bindNetwork = bindNetwork,
                            allowedHost = allowedHost,
                            redirectCount = redirectCount + 1,
                        )
                    }
                    return response
                } catch (error: Exception) {
                    lastError = error
                }
            }
            return null
        }
        tryAddresses(systemAddresses)?.let { return it }
        val doh = dohAddresses().filterNot { candidate ->
            systemAddresses.any { it.hostAddress == candidate.hostAddress }
        }
        tryAddresses(doh)?.let { return it }
        val attempts = mutableListOf<Pair<String, Throwable>>()
        systemError?.let { attempts += "פתרון שם רגיל" to it }
        lastError?.let { attempts += "חיבור ישיר לכתובת" to it }
        dohError?.let { attempts += "DNS דרך HTTPS" to it }
        if (attempts.isEmpty()) {
            attempts += "חיבור ישיר" to IOException("לא נמצאה כתובת עבור ${url.host}.")
        }
        throw IOException(
            permanentHttpsFailureMessage(url.host, attempts),
            attempts.last().second,
        ).apply {
            attempts.dropLast(1).forEach { addSuppressed(it.second) }
        }
    }

    internal fun openTlsSocket(
        host: String,
        address: InetAddress,
        port: Int,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        sslSocketFactory: SSLSocketFactory?,
        hostnameVerifier: HostnameVerifier?,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
    ): SSLSocket {
        val plain = Socket()
        try {
            if (!protectSocket(plain)) {
                throw IOException("אי אפשר להוציא את החיבור מה־VPN המקומי בלי לולאה.")
            }
            // Binding to the physical underlay is belt-and-braces on
            // top of protect(); a stale underlay (network just lost in
            // a transition) must not kill an already-protected socket.
            runCatching { bindNetwork?.bindSocket(plain) }
            plain.connect(InetSocketAddress(address, port), connectTimeoutMillis)
            plain.soTimeout = readTimeoutMillis
            val factory = sslSocketFactory ?: SSLSocketFactory.getDefault() as SSLSocketFactory
            val tls = factory.createSocket(plain, host, port, true) as SSLSocket
            tls.soTimeout = readTimeoutMillis
            tls.sslParameters = tls.sslParameters.apply {
                serverNames = listOf(SNIHostName(host))
                endpointIdentificationAlgorithm = "HTTPS"
            }
            tls.startHandshake()
            val verifier = hostnameVerifier ?: HttpsURLConnection.getDefaultHostnameVerifier()
            if (!verifier.verify(host, tls.session)) {
                tls.close()
                throw SSLPeerUnverifiedException("תעודת ה־TLS לא מתאימה ל־$host.")
            }
            return tls
        } catch (error: Exception) {
            runCatching { plain.close() }
            throw error
        }
    }

    internal fun writeRequest(
        output: OutputStream,
        url: URL,
        method: String,
        headers: Map<String, List<String>>,
        body: ByteArray?,
        keepAlive: Boolean,
    ) {
        val path = buildString {
            append(url.path.ifBlank { "/" })
            url.query?.let { append('?').append(it) }
        }
        val writer = BufferedOutputStream(output)
        fun line(value: String) {
            writer.write(value.toByteArray(Charsets.ISO_8859_1))
            writer.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        }
        line("$method $path HTTP/1.1")
        val hostHeader = if (url.port == -1 || url.port == 443) url.host else "${url.host}:${url.port}"
        line("Host: $hostHeader")
        val sent = mutableSetOf("host", "content-length", "connection", "accept-encoding")
        headers.forEach { (name, values) ->
            if (name.lowercase(Locale.ROOT) !in sent) {
                values.forEach { value -> line("$name: $value") }
                sent += name.lowercase(Locale.ROOT)
            }
        }
        if ("user-agent" !in sent) line("User-Agent: Manul-Android/${BuildConfig.VERSION_NAME}")
        line("Accept-Encoding: identity")
        if (body != null || method in setOf("POST", "PUT", "PATCH")) {
            line("Content-Length: ${body?.size ?: 0}")
        }
        line(if (keepAlive) "Connection: keep-alive" else "Connection: close")
        line("")
        if (body != null) writer.write(body)
        writer.flush()
    }

    internal fun readResponse(
        input: BufferedInputStream,
        method: String,
        session: SSLSession?,
        closeAction: () -> Unit,
    ): ManualHttpsResponse {
        val statusLine = readAsciiLine(input)
            ?: throw IOException("השרת סגר את החיבור בלי תשובה.")
        val parts = statusLine.split(' ', limit = 3)
        if (parts.size < 2 || !parts[0].startsWith("HTTP/")) {
            throw IOException("תשובת שרת לא תקינה.")
        }
        val status = parts[1].toIntOrNull() ?: throw IOException("קוד תשובת שרת לא תקין.")
        val message = parts.getOrNull(2)
        val headers = LinkedHashMap<String?, MutableList<String>>()
        headers[null] = mutableListOf(statusLine)
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            headers.getOrPut(name) { mutableListOf() }.add(value)
        }
        val noBody = method.equals("HEAD", true) || status in 100..199 || status == 204 || status == 304
        val transferEncoding = headers.entries
            .firstOrNull { it.key?.equals("Transfer-Encoding", true) == true }
            ?.value?.joinToString(",")?.lowercase(Locale.ROOT).orEmpty()
        val contentLength = headers.entries
            .firstOrNull { it.key?.equals("Content-Length", true) == true }
            ?.value?.lastOrNull()?.toLongOrNull()
        val body: InputStream = when {
            noBody -> ByteArray(0).inputStream()
            "chunked" in transferEncoding -> ChunkedInputStream(input, closeAction)
            contentLength != null -> LimitedInputStream(input, contentLength, closeAction)
            else -> CloseOnCloseInputStream(input, closeAction)
        }
        return ManualHttpsResponse(
            statusCode = status,
            statusMessage = message,
            headers = headers.mapValues { it.value.toList() },
            body = body,
            session = session,
            closeAction = closeAction,
        )
    }

    private fun executeAtAddress(
        url: URL,
        address: InetAddress,
        method: String,
        headers: Map<String, List<String>>,
        body: ByteArray?,
        connectTimeoutMillis: Int,
        readTimeoutMillis: Int,
        sslSocketFactory: SSLSocketFactory?,
        hostnameVerifier: HostnameVerifier?,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
    ): ManualHttpsResponse {
        val port = if (url.port == -1) 443 else url.port
        val socket = openTlsSocket(
            host = url.host,
            address = address,
            port = port,
            connectTimeoutMillis = connectTimeoutMillis,
            readTimeoutMillis = readTimeoutMillis,
            sslSocketFactory = sslSocketFactory,
            hostnameVerifier = hostnameVerifier,
            protectSocket = protectSocket,
            bindNetwork = bindNetwork,
        )
        try {
            writeRequest(socket.outputStream, url, method, headers, body, keepAlive = false)
            return readResponse(
                input = BufferedInputStream(socket.inputStream),
                method = method,
                session = socket.session,
                closeAction = { runCatching { socket.close() } },
            )
        } catch (error: Exception) {
            runCatching { socket.close() }
            throw error
        }
    }

    internal fun isIpLiteral(host: String): Boolean =
        host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}""")) || ':' in host

    private fun readAsciiLine(input: InputStream): String? {
        val bytes = ByteArrayOutputStream()
        var previous = -1
        while (true) {
            val value = input.read()
            if (value < 0) {
                return if (bytes.size() == 0) null else bytes.toString(Charsets.ISO_8859_1.name())
            }
            if (previous == '\r'.code && value == '\n'.code) {
                val raw = bytes.toByteArray()
                return String(raw, 0, (raw.size - 1).coerceAtLeast(0), Charsets.ISO_8859_1)
            }
            bytes.write(value)
            if (bytes.size() > 65_536) throw IOException("כותרת תשובה גדולה מדי.")
            previous = value
        }
    }
}

private class LimitedInputStream(
    input: InputStream,
    private var remaining: Long,
    private val onClose: () -> Unit,
) : FilterInputStream(input) {
    override fun read(): Int {
        if (remaining <= 0) return -1
        val value = super.read()
        if (value >= 0) remaining--
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining <= 0) return -1
        val count = super.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (count > 0) remaining -= count
        return count
    }

    override fun close() {
        onClose()
    }
}

private class CloseOnCloseInputStream(
    input: InputStream,
    private val onClose: () -> Unit,
) : FilterInputStream(input) {
    override fun close() {
        onClose()
    }
}

private class ChunkedInputStream(
    private val input: BufferedInputStream,
    private val onClose: () -> Unit,
) : InputStream() {
    private var remainingInChunk = 0L
    private var finished = false

    override fun read(): Int {
        val buffer = ByteArray(1)
        val count = read(buffer, 0, 1)
        return if (count < 0) -1 else buffer[0].toInt() and 0xff
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (finished) return -1
        if (remainingInChunk == 0L && !nextChunk()) return -1
        val count = input.read(buffer, offset, minOf(length.toLong(), remainingInChunk).toInt())
        if (count < 0) {
            finished = true
            return -1
        }
        remainingInChunk -= count
        if (remainingInChunk == 0L) {
            // Consume the CRLF after the chunk; trailers are read by
            // nextChunk() when it sees the zero chunk.
            readLine()
        }
        return count
    }

    override fun close() {
        onClose()
    }

    private fun nextChunk(): Boolean {
        val line = readLine() ?: run {
            finished = true
            return false
        }
        val size = line.substringBefore(';').trim().toLongOrNull(16)
            ?: throw IOException("תשובת שרת לא תקינה.")
        if (size == 0L) {
            while (true) {
                val trailer = readLine()
                if (trailer.isNullOrEmpty()) break
            }
            finished = true
            return false
        }
        remainingInChunk = size
        return true
    }

    private fun readLine(): String? {
        val bytes = ByteArrayOutputStream()
        var previous = -1
        while (true) {
            val value = input.read()
            if (value < 0) return if (bytes.size() == 0) null else bytes.toString(Charsets.ISO_8859_1.name())
            if (previous == '\r'.code && value == '\n'.code) {
                val raw = bytes.toByteArray()
                return String(raw, 0, (raw.size - 1).coerceAtLeast(0), Charsets.ISO_8859_1)
            }
            bytes.write(value)
            previous = value
        }
    }
}

/**
 * DNS-over-HTTPS on port 443 only. Bootstrap addresses are IP
 * literals, so no regular DNS (53) or Private DNS (853) is needed to
 * reach the resolver. Sockets are protected from Manul's own VPN and
 * bound to the physical underlay when the VPN service provides one,
 * so the DoH connection cannot loop back into the tunnel or be
 * blocked by the strict DoH rule that applies to other apps.
 */
internal object DohClient {
    private data class Endpoint(
        val ip: String,
        val host: String,
        val path: String,
    )

    private val endpoints = listOf(
        // Cloudflare Family first: the same filtered resolver Manul
        // already offers as its Private DNS default.
        Endpoint("1.1.1.3", "family.cloudflare-dns.com", "/dns-query"),
        Endpoint("1.0.0.3", "family.cloudflare-dns.com", "/dns-query"),
        Endpoint("1.1.1.1", "cloudflare-dns.com", "/dns-query"),
        Endpoint("8.8.8.8", "dns.google", "/dns-query"),
        Endpoint("9.9.9.9", "dns.quad9.net", "/dns-query"),
    )

    private class PooledConnection(
        val endpoint: Endpoint,
        val poolKey: String,
        val socket: SSLSocket,
        val input: BufferedInputStream,
        var lastUsedMillis: Long,
        var busy: Boolean = false,
        var reused: Boolean = false,
    )

    private val poolLock = Any()
    private val pool = mutableListOf<PooledConnection>()
    private val addressCache = mutableMapOf<String, Pair<Long, List<InetAddress>>>()

    fun closePool() {
        synchronized(poolLock) {
            pool.forEach { runCatching { it.socket.close() } }
            pool.clear()
            addressCache.clear()
        }
    }

    fun resolveWire(
        query: ByteArray,
        timeoutMillis: Int,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
    ): ByteArray {
        val deadline = System.nanoTime() + timeoutMillis.coerceAtLeast(250) * 1_000_000L
        var lastError: Exception? = null
        var tried = 0
        for ((index, endpoint) in endpoints.withIndex()) {
            val remaining = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
            if (remaining <= 0) break
            tried++
            try {
                return queryEndpoint(
                    endpoint = endpoint,
                    query = query,
                    // Cap each endpoint's share of the deadline: the
                    // first endpoint used to receive all remaining
                    // time as its connect timeout, so one silently
                    // dropped endpoint meant the other four were
                    // never tried at all.
                    timeoutMillis = dohEndpointTimeoutMillis(
                        remaining, endpoints.size - index,
                    ),
                    protectSocket = protectSocket,
                    bindNetwork = bindNetwork,
                )
            } catch (error: Exception) {
                lastError = error
            }
        }
        throw IOException(
            "DNS דרך HTTPS בפורט 443 לא הגיב (נוסו $tried שרתים" +
                (lastError?.let { "; שגיאה אחרונה: ${describeNetworkFailure(it)}" } ?: "") +
                ").",
            lastError,
        )
    }

    fun resolveAddresses(
        host: String,
        timeoutMillis: Int,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
        depth: Int = 0,
    ): List<InetAddress> {
        val normalized = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        synchronized(poolLock) {
            addressCache[normalized]?.let { (expiresAt, addresses) ->
                if (expiresAt > System.currentTimeMillis()) return addresses
                addressCache.remove(normalized)
            }
        }
        val addresses = mutableListOf<InetAddress>()
        var cname: String? = null
        var minTtlSeconds = Long.MAX_VALUE
        var lastError: Exception? = null
        // A and AAAA share one deadline and fail independently: an
        // AAAA failure used to throw away a successful A answer and
        // fail the whole resolution, and each type got a fresh full
        // timeout so the pair could take twice the intended budget.
        val deadline = System.nanoTime() +
            timeoutMillis.coerceAtLeast(250) * 1_000_000L
        for (type in listOf(1, 28)) {
            val remaining = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
            if (remaining <= 0) break
            // Keep some budget for AAAA only while A found nothing;
            // once IPv4 answers exist they are enough to connect.
            val budget = if (type == 1) {
                (remaining * 2 / 3).coerceAtLeast(250)
            } else {
                remaining
            }
            try {
                val query = buildDnsQuery(normalized, type)
                val response = resolveWire(query, budget, protectSocket, bindNetwork)
                val parsed = parseDnsAnswers(response)
                addresses += parsed.addresses
                if (parsed.cname != null) cname = parsed.cname
                if (parsed.minTtlSeconds < minTtlSeconds) {
                    minTtlSeconds = parsed.minTtlSeconds
                }
            } catch (error: Exception) {
                lastError = error
            }
        }
        if (addresses.isEmpty() && cname != null && depth < 3) {
            val remaining = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
            if (remaining > 0) {
                return resolveAddresses(
                    cname, remaining, protectSocket, bindNetwork, depth + 1,
                )
            }
        }
        if (addresses.isEmpty()) {
            throw UnknownHostException(
                "לא נמצאה כתובת עבור $host דרך DNS over HTTPS" +
                    (lastError?.let { " (${describeNetworkFailure(it)})" } ?: "") +
                    ".",
            ).apply { lastError?.let { initCause(it) } }
        }
        val distinct = addresses.distinctBy { it.hostAddress }
        val ttlMillis = (if (minTtlSeconds == Long.MAX_VALUE) 60 else minTtlSeconds)
            .coerceIn(30, 300) * 1_000L
        synchronized(poolLock) {
            addressCache[normalized] = System.currentTimeMillis() + ttlMillis to distinct
        }
        return distinct
    }

    private fun queryEndpoint(
        endpoint: Endpoint,
        query: ByteArray,
        timeoutMillis: Int,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
        allowPooledRetry: Boolean = true,
    ): ByteArray {
        val poolKey = bindNetwork?.networkHandle?.toString() ?: "default"
        val pooled = borrow(endpoint, poolKey, timeoutMillis, protectSocket, bindNetwork)
        try {
            pooled.socket.soTimeout = timeoutMillis
            val url = URL("https://${endpoint.host}${endpoint.path}")
            ManualHttpsClient.writeRequest(
                output = pooled.socket.outputStream,
                url = url,
                method = "POST",
                headers = mapOf(
                    "Content-Type" to listOf("application/dns-message"),
                    "Accept" to listOf("application/dns-message"),
                ),
                body = query,
                keepAlive = true,
            )
            val response = ManualHttpsClient.readResponse(
                input = pooled.input,
                method = "POST",
                session = pooled.socket.session,
                closeAction = {},
            )
            val bytes = response.body.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(4096)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 65_535) {
                        throw IOException("תשובת DNS גדולה מדי.")
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            if (response.statusCode !in 200..299) {
                throw IOException("שרת DNS over HTTPS החזיר HTTP ${response.statusCode}.")
            }
            val connectionHeader = response.headers.entries
                .firstOrNull { it.key?.equals("Connection", true) == true }
                ?.value?.joinToString(",")?.lowercase(Locale.ROOT).orEmpty()
            release(pooled, reusable = "close" !in connectionHeader)
            return bytes
        } catch (error: Exception) {
            val wasReused = pooled.reused
            release(pooled, reusable = false)
            // A pooled keep-alive socket the server already closed
            // fails the first write/read; that is not an endpoint
            // failure. Retry once on a fresh connection.
            if (wasReused && allowPooledRetry) {
                return queryEndpoint(
                    endpoint, query, timeoutMillis,
                    protectSocket, bindNetwork, allowPooledRetry = false,
                )
            }
            throw error
        }
    }

    private fun borrow(
        endpoint: Endpoint,
        poolKey: String,
        timeoutMillis: Int,
        protectSocket: (Socket) -> Boolean,
        bindNetwork: Network?,
    ): PooledConnection {
        val now = System.currentTimeMillis()
        synchronized(poolLock) {
            val iterator = pool.iterator()
            while (iterator.hasNext()) {
                val candidate = iterator.next()
                if (candidate.socket.isClosed || now - candidate.lastUsedMillis > 60_000) {
                    runCatching { candidate.socket.close() }
                    iterator.remove()
                }
            }
            pool.firstOrNull {
                it.endpoint == endpoint && it.poolKey == poolKey && !it.busy
            }?.let {
                it.busy = true
                it.reused = true
                it.lastUsedMillis = now
                return it
            }
        }
        val socket = ManualHttpsClient.openTlsSocket(
            host = endpoint.host,
            address = InetAddress.getByName(endpoint.ip),
            port = 443,
            connectTimeoutMillis = timeoutMillis,
            readTimeoutMillis = timeoutMillis,
            sslSocketFactory = null,
            hostnameVerifier = null,
            protectSocket = protectSocket,
            bindNetwork = bindNetwork,
        )
        val created = PooledConnection(
            endpoint = endpoint,
            poolKey = poolKey,
            socket = socket,
            input = BufferedInputStream(socket.inputStream),
            lastUsedMillis = now,
            busy = true,
        )
        synchronized(poolLock) {
            if (pool.size < 8) pool.add(created)
        }
        return created
    }

    private fun release(connection: PooledConnection, reusable: Boolean) {
        synchronized(poolLock) {
            connection.busy = false
            connection.lastUsedMillis = System.currentTimeMillis()
            if (!reusable || connection.socket.isClosed) {
                pool.remove(connection)
                runCatching { connection.socket.close() }
            }
        }
    }

    private data class ParsedAnswers(
        val addresses: List<InetAddress>,
        val cname: String?,
        val minTtlSeconds: Long,
    )

    private fun buildDnsQuery(host: String, qtype: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val id = (System.nanoTime() and 0xffff).toInt()
        fun u16(value: Int) {
            output.write((value ushr 8) and 0xff)
            output.write(value and 0xff)
        }
        u16(id)
        u16(0x0100) // recursion desired
        u16(1)
        u16(0)
        u16(0)
        u16(0)
        host.split('.').forEach { label ->
            val bytes = label.toByteArray(Charsets.UTF_8)
            output.write(bytes.size)
            output.write(bytes)
        }
        output.write(0)
        u16(qtype)
        u16(1) // IN
        return output.toByteArray()
    }

    private fun parseDnsAnswers(response: ByteArray): ParsedAnswers {
        if (response.size < 12) return ParsedAnswers(emptyList(), null, Long.MAX_VALUE)
        fun u16(offset: Int): Int =
            ((response[offset].toInt() and 0xff) shl 8) or (response[offset + 1].toInt() and 0xff)
        val questionCount = u16(4)
        val answerCount = u16(6)
        var index = 12
        repeat(questionCount) {
            index = skipName(response, index) ?: return ParsedAnswers(emptyList(), null, Long.MAX_VALUE)
            index += 4
            if (index > response.size) return ParsedAnswers(emptyList(), null, Long.MAX_VALUE)
        }
        val addresses = mutableListOf<InetAddress>()
        var cname: String? = null
        var minTtl = Long.MAX_VALUE
        repeat(answerCount) {
            index = skipName(response, index) ?: return ParsedAnswers(addresses, cname, minTtl)
            if (index + 10 > response.size) return ParsedAnswers(addresses, cname, minTtl)
            val type = u16(index)
            val ttl = ((response[index + 4].toLong() and 0xff) shl 24) or
                ((response[index + 5].toLong() and 0xff) shl 16) or
                ((response[index + 6].toLong() and 0xff) shl 8) or
                (response[index + 7].toLong() and 0xff)
            val rdLength = u16(index + 8)
            val rdata = index + 10
            if (rdata + rdLength > response.size) return ParsedAnswers(addresses, cname, minTtl)
            if (ttl < minTtl) minTtl = ttl
            when {
                type == 1 && rdLength == 4 ->
                    addresses += InetAddress.getByAddress(response.copyOfRange(rdata, rdata + 4))
                type == 28 && rdLength == 16 ->
                    addresses += InetAddress.getByAddress(response.copyOfRange(rdata, rdata + 16))
                type == 5 -> cname = readName(response, rdata)
            }
            index = rdata + rdLength
        }
        return ParsedAnswers(addresses, cname, minTtl)
    }

    private fun skipName(packet: ByteArray, start: Int): Int? {
        var index = start
        while (index < packet.size) {
            val length = packet[index].toInt() and 0xff
            if (length == 0) return index + 1
            if ((length and 0xc0) == 0xc0) return if (index + 2 <= packet.size) index + 2 else null
            if ((length and 0xc0) != 0) return null
            index += 1 + length
        }
        return null
    }

    private fun readName(packet: ByteArray, start: Int): String? {
        val labels = mutableListOf<String>()
        var index = start
        var jumps = 0
        while (index < packet.size && jumps < 10) {
            val length = packet[index].toInt() and 0xff
            if (length == 0) break
            if ((length and 0xc0) == 0xc0) {
                if (index + 2 > packet.size) return null
                index = ((length and 0x3f) shl 8) or (packet[index + 1].toInt() and 0xff)
                jumps++
                continue
            }
            if ((length and 0xc0) != 0 || index + 1 + length > packet.size) return null
            labels += String(packet, index + 1, length, Charsets.UTF_8)
            index += 1 + length
        }
        return labels.joinToString(".").ifBlank { null }
    }
}
