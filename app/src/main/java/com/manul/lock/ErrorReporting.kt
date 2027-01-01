package com.manul.lock

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Automatic error reports, privacy-first.
 *
 * No GitHub token ever lives in the app. Sanitized reports wait in a
 * local queue and are sent, only with the user's explicit consent
 * toggle, to the Manul server (Supabase Edge Function `report-error`),
 * which creates/updates the GitHub issue server-side. Offline errors
 * stay queued; WorkManager retries when connectivity returns.
 *
 * A report contains only: app version, Android SDK level, screen,
 * action, error type, a sanitized message and sanitized stack frames
 * (class/method/file:line). No passwords, tokens, phone numbers, chat
 * content, precise location, URLs or domains the user tried to open
 * are ever included.
 */
internal object ErrorReporting {
    private const val PREFS = "manul_error_reporting"
    private const val KEY_CONSENT = "consent"
    private const val KEY_SENT_DAY = "sent_day"
    private const val KEY_SENT_COUNT = "sent_count"
    private const val QUEUE_FILE = "error_report_queue.json"
    private const val MAX_QUEUED = 50
    private const val MAX_PER_RUN = 5
    private const val MAX_PER_DAY = 20
    private val lock = Any()
    private val DOMAIN_REGEX = Regex(
        "(?U)(?i)\\b(?:[\\p{L}0-9](?:[\\p{L}0-9-]{0,61}[\\p{L}0-9])?\\.)+" +
            "(?:[\\p{L}]{2,63}|xn--[a-z0-9-]{2,59})\\b",
    )
    private val CODE_NAME_PREFIXES = listOf(
        "com.manul.", "android.", "androidx.", "java.", "javax.",
        "kotlin.", "kotlinx.", "org.json.", "com.google.android.",
        "com.android.",
    )
    private val FILE_EXTENSIONS = setOf(
        "kt", "kts", "java", "class", "json", "xml", "txt", "log",
        "apk", "aab", "properties", "gradle", "md", "png", "jpg",
        "jpeg", "so", "dex",
    )

    fun consent(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CONSENT, false)

    fun setConsent(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CONSENT, enabled).apply()
        if (enabled) {
            ErrorReportWorker.schedule(context)
        } else {
            // Turning consent off also drops everything still queued:
            // nothing the user revoked may be sent later.
            clearQueue(context)
            WorkManager.getInstance(context).cancelUniqueWork(ErrorReportWorker.WORK_NAME)
        }
    }

    fun pendingCount(context: Context): Int = synchronized(lock) { readQueue(context).length() }

    fun clearQueue(context: Context) {
        synchronized(lock) {
            runCatching { File(context.filesDir, QUEUE_FILE).delete() }
        }
    }

    /** Queues a handled error. No-op without consent. */
    fun enqueue(
        context: Context,
        screen: String,
        action: String,
        error: Throwable,
    ) {
        if (!consent(context)) return
        val type = error.javaClass.name
        val message = sanitize(error.message.orEmpty()).take(500)
        val stack = sanitize(
            error.stackTrace.take(40).joinToString("\n") { frame ->
                "${frame.className}.${frame.methodName}(${frame.fileName ?: "?"}:${frame.lineNumber})"
            },
        )
        enqueueReport(context, screen, action, type, message, stack)
    }

    /** Queues an ERROR log line (no stack available). */
    fun enqueueLog(context: Context, description: String) {
        if (!consent(context)) return
        enqueueReport(
            context,
            screen = "log",
            action = "error_log",
            type = "ManulErrorLog",
            message = sanitize(description).take(500),
            stack = "",
        )
    }

    /** Queues an uncaught crash. Safe to call from the crash handler. */
    fun enqueueCrash(context: Context, error: Throwable) {
        runCatching { enqueue(context, "crash", "uncaught", error) }
    }

    /** Queues a crash trace file imported on the next start. */
    fun enqueueCrashTrace(context: Context, trace: String) {
        if (!consent(context) || trace.isBlank()) return
        val firstLine = trace.lineSequence().firstOrNull().orEmpty()
        val type = firstLine.substringBefore(':').trim().ifBlank { "Crash" }
        val message = sanitize(firstLine.substringAfter(':', "")).take(500)
        val stack = trace.lineSequence()
            .filter { it.trimStart().startsWith("at ") }
            .take(40)
            .joinToString("\n") { sanitize(it.trim().removePrefix("at ")) }
        enqueueReport(context, "crash", "imported_trace", type, message, stack)
    }

    private fun enqueueReport(
        context: Context,
        screen: String,
        action: String,
        type: String,
        message: String,
        stack: String,
    ) {
        val now = System.currentTimeMillis()
        val safeScreen = sanitizeLabel(screen)
        val safeAction = sanitizeLabel(action)
        val fingerprint = fingerprint(type, message, stack)
        synchronized(lock) {
            val queue = readQueue(context)
            var merged = false
            for (index in 0 until queue.length()) {
                val item = queue.optJSONObject(index) ?: continue
                if (item.optString("fingerprint") == fingerprint) {
                    item.put("count", item.optInt("count", 1) + 1)
                    item.put("lastSeenMillis", now)
                    merged = true
                    break
                }
            }
            if (!merged) {
                queue.put(
                    JSONObject()
                        .put("id", UUID.randomUUID().toString())
                        .put("fingerprint", fingerprint)
                        .put("count", 1)
                        .put("firstSeenMillis", now)
                        .put("lastSeenMillis", now)
                        .put("versionName", BuildConfig.VERSION_NAME)
                        .put("versionCode", BuildConfig.VERSION_CODE)
                        .put("androidSdk", Build.VERSION.SDK_INT)
                        .put("screen", safeScreen)
                        .put("action", safeAction)
                        .put("type", sanitize(type).take(200))
                        .put("message", message)
                        .put("stack", sanitize(stack).take(6_000)),
                )
                while (queue.length() > MAX_QUEUED) queue.remove(0)
            }
            writeQueue(context, queue)
        }
        ErrorReportWorker.schedule(context)
    }

    internal fun fingerprint(type: String, message: String, stack: String): String {
        val firstFrame = stack.lineSequence().firstOrNull().orEmpty()
        val normalized = message.replace(Regex("\\d+"), "#")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$type|$firstFrame|$normalized".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    internal fun sanitize(raw: String): String {
        var text = raw
        // Credentials and secrets in any common shape.
        text = text.replace(
            Regex("(?i)(password|passwd|pin|token|secret|api[_-]?key|authorization|bearer)\\s*[:=]?\\s*\\S+"),
            "$1=[redacted]",
        )
        text = text.replace(Regex("(?i)sb_(publishable|secret)_[A-Za-z0-9_-]+"), "[redacted]")
        text = text.replace(Regex("(?i)gh[pousr]_[A-Za-z0-9_]{20,}"), "[redacted]")
        text = text.replace(Regex("eyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"), "[redacted]")
        // Network identifiers: hotspot/DNS/VPN logs carry client
        // IP and MAC addresses, which identify a device/person.
        text = text.replace(Regex("(?i)\\b(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}\\b"), "[mac]")
        text = text.replace(Regex("(?i)\\b(?:[0-9a-f]{4}\\.){2}[0-9a-f]{4}\\b"), "[mac]")
        text = text.replace(Regex("(?i)::ffff:(?:\\d{1,3}\\.){3}\\d{1,3}"), "[ip]")
        text = text.replace(Regex("(?i)\\[(?:[0-9a-f]{0,4}:){2,7}[0-9a-f]{0,4}\\](?::\\d{1,5})?"), "[ip]")
        text = text.replace(Regex("(?i)\\b(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}\\b"), "[ip]")
        text = text.replace(
            Regex("(?i)\\b[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*::(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?(?![0-9a-z])"),
            "[ip]",
        )
        text = text.replace(
            Regex("(?i)(?<![0-9a-z:])::[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*(?![0-9a-z])"),
            "[ip]",
        )
        text = text.replace(Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d{1,5})?\\b"), "[ip]")
        // Personal data.
        text = text.replace(Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}"), "[email]")
        // URLs are removed whole, host included: the host is exactly
        // the domain the user tried to open, which must never reach
        // the error-report server.
        text = text.replace(Regex("(?i)https?://\\S+"), "[url]")
        // Bare domains too (DNS/VPN logs name the queried domain
        // without a scheme). Code identifiers and file names are
        // kept so stack traces stay useful; every other dotted name
        // is treated as a domain someone tried to reach.
        text = text.replace(DOMAIN_REGEX) { match ->
            val value = match.value
            val lower = value.lowercase()
            when {
                CODE_NAME_PREFIXES.any { lower.startsWith(it) } -> value
                lower.substringAfterLast('.') in FILE_EXTENSIONS -> value
                else -> "[domain]"
            }
        }
        text = text.replace(Regex("(?<!\\d)(\\+?\\d[\\d\\s-]{7,}\\d)(?!\\d)"), "[phone]")
        text = text.replace(Regex("-?\\d{1,3}\\.\\d{4,}"), "[coordinate]")
        // Local file paths can carry user names.
        text = text.replace(Regex("/(data|storage|home)/\\S+"), "/[path]")
        // Long opaque blobs (keys, hashes, encoded payloads).
        text = text.replace(Regex("[A-Za-z0-9+/=_-]{40,}"), "[redacted]")
        return text.trim()
    }

    private fun sanitizeLabel(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == ' ' }
            .trim().take(80).ifBlank { "unknown" }

    private fun readQueue(context: Context): JSONArray {
        val file = File(context.filesDir, QUEUE_FILE)
        if (!file.exists()) return JSONArray()
        return runCatching { JSONArray(file.readText()) }.getOrDefault(JSONArray())
    }

    private fun writeQueue(context: Context, queue: JSONArray) {
        runCatching {
            File(context.filesDir, QUEUE_FILE).writeText(queue.toString())
        }.onFailure { Log.w("ErrorReporting", "Could not persist error queue", it) }
    }

    /** Takes up to [MAX_PER_RUN] reports, respecting the daily cap. */
    internal fun takeBatch(context: Context): JSONArray {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val sentToday = if (prefs.getString(KEY_SENT_DAY, "") == today) {
            prefs.getInt(KEY_SENT_COUNT, 0)
        } else {
            0
        }
        val allowance = (MAX_PER_DAY - sentToday).coerceAtLeast(0)
        if (allowance == 0) return JSONArray()
        return synchronized(lock) {
            val queue = readQueue(context)
            val batch = JSONArray()
            var index = 0
            while (index < queue.length() && batch.length() < minOf(MAX_PER_RUN, allowance)) {
                batch.put(queue.optJSONObject(index))
                index++
            }
            batch
        }
    }

    internal fun markSent(context: Context, sentIds: Set<String>) {
        if (sentIds.isEmpty()) return
        synchronized(lock) {
            val queue = readQueue(context)
            val kept = JSONArray()
            for (index in 0 until queue.length()) {
                val item = queue.optJSONObject(index) ?: continue
                if (item.optString("id") !in sentIds) kept.put(item)
            }
            writeQueue(context, kept)
        }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = LocalDate.now().toString()
        val sentToday = if (prefs.getString(KEY_SENT_DAY, "") == today) {
            prefs.getInt(KEY_SENT_COUNT, 0)
        } else {
            0
        }
        prefs.edit()
            .putString(KEY_SENT_DAY, today)
            .putInt(KEY_SENT_COUNT, sentToday + sentIds.size)
            .apply()
    }
}

/**
 * Sends queued reports to the Manul server when connectivity returns.
 * The server (not the app) holds the GitHub credential and creates or
 * updates the issue. A missing/unavailable endpoint keeps the queue
 * intact for a later retry; reports are never dropped on failure.
 */
internal class ErrorReportWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result {
        if (!ErrorReporting.consent(applicationContext)) return Result.success()
        val batch = ErrorReporting.takeBatch(applicationContext)
        if (batch.length() == 0) return Result.success()
        val endpoint = BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/report-error"
        return try {
            val connection = PermanentHttps.open(endpoint).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
                setRequestProperty("Authorization", "Bearer ${BuildConfig.SUPABASE_PUBLISHABLE_KEY}")
            }
            val body = JSONObject().put("reports", batch).toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            runCatching {
                (if (code in 200..299) connection.inputStream else connection.errorStream)
                    ?.bufferedReader()?.use { it.readText() }
            }
            when {
                code in 200..299 -> {
                    val ids = buildSet {
                        for (index in 0 until batch.length()) {
                            batch.optJSONObject(index)?.optString("id")
                                ?.takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                    ErrorReporting.markSent(applicationContext, ids)
                    // More may be queued; chain another run.
                    if (ErrorReporting.pendingCount(applicationContext) > 0) {
                        schedule(applicationContext)
                    }
                    Result.success()
                }
                // Endpoint not deployed yet or rate limited: keep the
                // queue and retry with backoff, but do not spin forever
                // in one work chain; the next error/start reschedules.
                runAttemptCount >= 10 -> Result.success()
                else -> Result.retry()
            }
        } catch (error: Exception) {
            Log.w("ErrorReporting", "Error report send failed; queue kept", error)
            if (runAttemptCount >= 10) Result.success() else Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "manul-error-reports"

        fun schedule(context: Context) {
            runCatching {
                val request = OneTimeWorkRequestBuilder<ErrorReportWorker>()
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build(),
                    )
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    request,
                )
            }.onFailure { Log.w("ErrorReporting", "Could not schedule error reports", it) }
        }
    }
}
