package com.manul.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.manul.lock.PocoFullLauncher
import com.manul.lock.PocoHomePressSignal
import com.manul.lock.StageNineStrings
import java.util.Locale

/**
 * Manul Home: separate Home app, same signing key as Manul.
 * Works standalone; when Manul is installed its blocked state is
 * merged through the signature-protected provider and rendered
 * compacted with no revealing hole; exact places return on unhide. Admin/settings exit opens Manul (its own password
 * gate), never a duplicate lock here.
 */
class HomeActivity : ComponentActivity() {
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_MAIN &&
            intent.hasCategory(Intent.CATEGORY_HOME)
        ) {
            PocoHomePressSignal.count++
        }
    }

    private var rootBackCallback: androidx.activity.OnBackPressedCallback? = null

    private fun isDefaultHome(): Boolean {
        val resolved = packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
        )
        return resolved?.activityInfo?.packageName == packageName
    }

    override fun onResume() {
        super.onResume()
        rootBackCallback?.isEnabled = isDefaultHome()
        // One foreground launcher only: while a Manul internal
        // kiosk/console mode is foreground, this regular Home must
        // not stay open over it with its own side panel/additions.
        // Closing the task is safe: exiting the kiosk relaunches
        // Manul Home when its switch is still on.
        val manulInstalled = runCatching {
            packageManager.getPackageInfo("com.manul.lock", 0)
        }.isSuccess
        val internalModeResult = runCatching {
            contentResolver.call(
                android.net.Uri.parse("content://com.manul.lock.home_state"),
                "foreground_mode", null, null,
            )
        }
        val internalMode = internalModeResult.getOrNull()?.getString("mode")
        // Fail closed: Manul installed but its provider did not answer
        // must not be read as "no kiosk" over an active internal mode.
        if ((manulInstalled && internalModeResult.isFailure) ||
            !internalMode.isNullOrBlank()
        ) {
            finishAndRemoveTask()
            return
        }
        // The duplicate overlay side panel was removed: the one
        // in-launcher panel is the only side menu. Stop the old
        // service by name so an update kills any copy still running.
        runCatching {
            stopService(
                Intent().setClassName(
                    packageName, "com.manul.home.SideMenuOverlayService",
                ),
            )
        }
    }

    private val finishReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Regular launcher turned off in Manul: close this window
            // and remove the task so the restored original Home is
            // not covered by Manul Home staying on top.
            finishAndRemoveTask()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val filter = IntentFilter("com.manul.home.action.FINISH_HOME")
        // Only Manul (same signing key, HOME_STATE signature
        // permission) may close Home; any other app sending this
        // action is rejected by Android before delivery.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(
                finishReceiver, filter,
                "com.manul.permission.HOME_STATE", null, RECEIVER_EXPORTED,
            )
        } else {
            registerReceiver(
                finishReceiver, filter,
                "com.manul.permission.HOME_STATE", null,
            )
        }
        // Back is swallowed at the root only while this app really
        // is the default Home. Opened manually from Apps while
        // another launcher is default, it must behave like a normal
        // window: Back exits, Recents/Settings stay the system's.
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(isDefaultHome()) {
                override fun handleOnBackPressed() = Unit
            }.also { rootBackCallback = it },
        )
        val preferences = getSharedPreferences("manul_home", MODE_PRIVATE)
        val hebrew = true // Hebrew by default; Home settings can switch to English
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(
                    LocalLayoutDirection provides
                        if (hebrew) LayoutDirection.Rtl else LayoutDirection.Ltr,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        PocoFullLauncher(
                            preferences = preferences,
                            hebrew = hebrew,
                            androidTv = false,
                            strings = StageNineStrings(hebrew),
                            onShade = {
                                runCatching {
                                    val statusBar = getSystemService("statusbar")
                                    statusBar.javaClass
                                        .getMethod("expandNotificationsPanel")
                                        .invoke(statusBar)
                                }
                            },
                            onSettingsRequest = {
                                val manul = packageManager
                                    .getLaunchIntentForPackage("com.manul.lock")
                                if (manul != null) {
                                    startActivity(manul)
                                } else {
                                    startActivity(
                                        Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                            onOpenUrl = { url ->
                                runCatching {
                                    startActivity(
                                        Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(finishReceiver) }
        super.onDestroy()
    }
}
