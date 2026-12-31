package com.manul.lock

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException

class CrashFallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A missing/empty trace is not a crash to report: never block
        // startup on it, go straight back into Manul.
        val report = try {
            // Sanitized: the trace is shown and can be sent to a
            // public GitHub issue, so IP/MAC/token/coordinate text
            // from exception messages must not ride along raw.
            ErrorReporting.sanitize(
                openFileInput(ManulApplication.CRASH_FILE).bufferedReader()
                    .use { it.readText() },
            )
        } catch (error: IOException) {
            Log.w("ManulCrash", "No crash trace to show", error)
            ""
        }
        if (report.isBlank()) {
            restartManul()
            return
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        root.addView(ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            addView(TextView(context).apply {
                text = report
                setTextIsSelectable(true)
                setPadding(24, 24, 24, 24)
            })
        })
        root.addView(Button(this).apply {
            id = R.id.crash_report_button
            text = "דווח ל-GitHub"
            setOnClickListener {
                val body = Uri.encode(report.take(7000))
                val issueUrl = "https://github.com/a0556750456-eng/CLAUDE.md/issues/new" +
                    "?title=" + Uri.encode("Crash report com.manul.lock") +
                    "&body=" + body
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(issueUrl))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        })
        root.addView(Button(this).apply {
            text = "פתיחת מנעול מחדש"
            setOnClickListener { restartManul() }
        })
        setContentView(root)
    }

    private fun restartManul() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
        }
        finish()
    }
}
