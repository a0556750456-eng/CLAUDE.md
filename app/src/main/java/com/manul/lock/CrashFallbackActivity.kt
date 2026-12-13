package com.manul.lock

import android.app.Activity
import android.os.Bundle
import android.util.Log
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException

class CrashFallbackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = try {
            openFileInput(ManulApplication.CRASH_FILE).bufferedReader().use { it.readText() }
        } catch (error: IOException) {
            Log.e("ManulCrash", "Could not read crash trace", error)
            "Could not read crash trace: $error"
        }
        setContentView(ScrollView(this).apply {
            addView(TextView(context).apply {
                text = report
                setTextIsSelectable(true)
                setPadding(24, 24, 24, 24)
            })
        })
    }
}
