package com.manul.lock

import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import com.manul.lock.security.PasswordManager
import kotlin.concurrent.thread

/**
 * External entry point for opening an APK/archive with Manul.
 *
 * Exported so a file manager can offer Manul, but it must never
 * install silently on its own: when Manul is Device/Profile Owner a
 * session commits with no system confirmation, so an ungated
 * exported installer would let any app install arbitrary packages
 * past every block and password. Installation therefore requires
 * the master password when one is set, and an explicit on-screen
 * confirmation otherwise. Installing from inside Manul (already
 * behind its own gates) does not pass through here.
 */
class ArchiveInstallerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) {
            finish()
            return
        }
        val passwordManager = runCatching {
            val prefs = (application as? ManulApplication)?.securePreferences
            prefs?.let { PasswordManager(EncryptedPasswordStore(it)) }
        }.getOrNull()
        if (passwordManager?.hasMasterPassword == true) {
            askMasterPassword(passwordManager, uri)
        } else {
            askConfirmation(uri)
        }
    }

    private fun askMasterPassword(passwordManager: PasswordManager, uri: Uri) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = "סיסמת מנהל"
        }
        AlertDialog.Builder(this)
            .setTitle("התקנה דרך מנעול")
            .setMessage("להתקין את הקובץ שנבחר? נדרשת סיסמת מנהל.")
            .setView(input)
            .setPositiveButton("התקנה") { _, _ ->
                val secret = input.text?.toString().orEmpty()
                thread {
                    val ok = runCatching { passwordManager.verifyMasterPassword(secret) }
                        .getOrDefault(false)
                    runOnUiThread {
                        if (ok) {
                            install(uri)
                        } else {
                            Toast.makeText(this, "סיסמה שגויה", Toast.LENGTH_SHORT).show()
                            finish()
                        }
                    }
                }
            }
            .setNegativeButton("ביטול") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun askConfirmation(uri: Uri) {
        AlertDialog.Builder(this)
            .setTitle("התקנה דרך מנעול")
            .setMessage("להתקין את הקובץ שנבחר דרך מנעול?")
            .setPositiveButton("התקנה") { _, _ -> install(uri) }
            .setNegativeButton("ביטול") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    private fun install(uri: Uri) {
        thread {
            val result = runCatching { installSelectedPackageArchive(this, uri) }
            runOnUiThread {
                if (result.isFailure) {
                    Toast.makeText(this, "ההתקנה נכשלה", Toast.LENGTH_SHORT).show()
                }
                finish()
            }
        }
    }
}
