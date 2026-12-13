package com.manul.lock

import android.app.Activity
import android.os.Bundle

class ArchiveInstallerActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { uri ->
            runCatching { installSelectedPackageArchive(this, uri) }
        }
        finish()
    }
}
