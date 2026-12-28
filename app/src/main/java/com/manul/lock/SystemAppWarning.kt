package com.manul.lock

import android.app.admin.DevicePolicyManager
import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
internal fun SystemAppWarningDialog(onDismiss: () -> Unit, onHide: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("אפליקציית מערכת מוגנת") },
        text = { Text("לא ניתן לחסום, להשבית או להסיר אפליקציית מערכת כדי לשמור על תקינות המכשיר. ניתן להסתיר את האפליקציה בלבד.") },
        confirmButton = { TextButton(onClick = onHide) { Text("הסתר אפליקציה") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("סגור") } },
    )
}

internal fun hideSystemApp(context: Context, packageName: String) {
    // Central path only: ledger first, verified hidden, and the extra
    // layer that also keeps it out of the phone Settings app list
    // where the device allows. A direct setApplicationHidden here
    // would bypass all three.
    val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
    check(dpm.isDeviceOwnerApp(context.packageName)) { "Device Owner is required to hide an app." }
    val admin = manulAdminComponent(context)
    if (!dpm.isApplicationHidden(admin, packageName)) {
        val preferences = (context.applicationContext as ManulApplication).securePreferences
        AppStateMemory.rememberOriginalValue(preferences, packageName, "hidden", "false")
        setManulApplicationHidden(context, packageName, hidden = true)
    }
}
