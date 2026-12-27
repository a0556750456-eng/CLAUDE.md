package com.manul.lock

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val WIDGET_HOST_ID = 0x4d414e55
internal const val MULTI_WIDGETS_KEY = "stage9_multi_widgets"

/**
 * Real app widgets on the multi-app launcher, restricted to apps the
 * admin approved for this launcher and that time management is not
 * currently restricting. Adding/removing happens only in the
 * password-unlocked edit mode; a widget whose app lost approval (or is
 * time-restricted right now) is not rendered at all.
 */
@Composable
internal fun LauncherWidgetShelf(
    preferences: SharedPreferences,
    hebrew: Boolean,
    approvedPackages: Set<String>,
    timeRestrictedPackages: Set<String>,
    editing: Boolean,
) {
    val context = LocalContext.current
    val manager = remember(context) { AppWidgetManager.getInstance(context) }
    val host = remember(context) { AppWidgetHost(context.applicationContext, WIDGET_HOST_ID) }
    var revision by remember { mutableIntStateOf(0) }
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingWidgetId by remember { mutableIntStateOf(AppWidgetManager.INVALID_APPWIDGET_ID) }
    var pendingProvider by remember { mutableStateOf<ComponentName?>(null) }

    DisposableEffect(host) {
        runCatching { host.startListening() }
        onDispose { runCatching { host.stopListening() } }
    }

    fun savedWidgets(): List<Pair<Int, ComponentName>> =
        preferences.getStringSet(MULTI_WIDGETS_KEY, emptySet()).orEmpty()
            .mapNotNull { entry ->
                val id = entry.substringBefore('|').toIntOrNull() ?: return@mapNotNull null
                val component = ComponentName.unflattenFromString(entry.substringAfter('|', ""))
                    ?: return@mapNotNull null
                id to component
            }
            .sortedBy { it.first }

    fun persist(widgets: List<Pair<Int, ComponentName>>) {
        preferences.edit().putStringSet(
            MULTI_WIDGETS_KEY,
            widgets.map { (id, component) -> "$id|${component.flattenToString()}" }.toSet(),
        ).apply()
        revision++
    }

    fun finishAdd(widgetId: Int, provider: ComponentName) {
        val info = manager.getAppWidgetInfo(widgetId)
        if (info?.configure != null && context is Activity) {
            runCatching {
                context.startActivity(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                        .setComponent(info.configure)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId),
                )
            }
        }
        persist(savedWidgets() + (widgetId to provider))
    }

    val bindLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val widgetId = pendingWidgetId
        val provider = pendingProvider
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        pendingProvider = null
        if (result.resultCode == Activity.RESULT_OK &&
            widgetId != AppWidgetManager.INVALID_APPWIDGET_ID && provider != null
        ) {
            finishAdd(widgetId, provider)
        } else if (widgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            runCatching { host.deleteAppWidgetId(widgetId) }
        }
    }

    fun addWidget(info: AppWidgetProviderInfo) {
        val widgetId = host.allocateAppWidgetId()
        val provider = info.provider
        val bound = runCatching {
            manager.bindAppWidgetIdIfAllowed(widgetId, provider)
        }.getOrDefault(false)
        if (bound) {
            finishAdd(widgetId, provider)
        } else {
            pendingWidgetId = widgetId
            pendingProvider = provider
            runCatching {
                bindLauncher.launch(
                    Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider),
                )
            }.onFailure {
                pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
                pendingProvider = null
                runCatching { host.deleteAppWidgetId(widgetId) }
            }
        }
    }

    val widgets = remember(revision, approvedPackages, timeRestrictedPackages) {
        savedWidgets().filter { (_, component) ->
            component.packageName in approvedPackages &&
                component.packageName !in timeRestrictedPackages
        }
    }
    if (widgets.isEmpty() && !editing) return

    Column(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        widgets.forEach { (widgetId, component) ->
            Card(
                Modifier.fillMaxWidth(),
                shape = ManulShapes.medium,
                colors = manulCardColors(),
            ) {
                Column(Modifier.padding(8.dp)) {
                    AndroidView(
                        factory = { viewContext ->
                            val info = manager.getAppWidgetInfo(widgetId)
                            if (info == null) {
                                android.widget.TextView(viewContext).apply {
                                    text = if (hebrew) "וידג׳ט לא זמין" else "Widget unavailable"
                                }
                            } else {
                                host.createView(viewContext, widgetId, info).apply {
                                    setAppWidget(widgetId, info)
                                    updateAppWidgetSize(
                                        Bundle(),
                                        320, 120, 320, 180,
                                    )
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(150.dp),
                    )
                    if (editing) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = {
                                runCatching { host.deleteAppWidgetId(widgetId) }
                                persist(savedWidgets().filterNot { it.first == widgetId })
                            }) {
                                Text(if (hebrew) "הסרת וידג׳ט" else "Remove widget")
                            }
                        }
                    }
                }
            }
        }
        if (editing) {
            OutlinedButton(
                onClick = { pickerOpen = true },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(if (hebrew) "הוספת וידג׳ט מאפליקציה מאושרת" else "Add widget from an approved app")
            }
        }
    }

    if (pickerOpen) {
        val providers = remember(approvedPackages, timeRestrictedPackages) {
            manager.installedProviders.filter { info ->
                info.provider.packageName in approvedPackages &&
                    info.provider.packageName !in timeRestrictedPackages
            }
        }
        AlertDialog(
            onDismissRequest = { pickerOpen = false },
            title = {
                Text(if (hebrew) "וידג׳טים מאפליקציות מאושרות" else "Widgets from approved apps")
            },
            text = {
                if (providers.isEmpty()) {
                    Text(
                        if (hebrew) {
                            "אין וידג׳טים זמינים מהאפליקציות המאושרות ללאונצ׳ר הזה כרגע."
                        } else {
                            "No widgets are available from this launcher's approved apps right now."
                        },
                    )
                } else {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    ) {
                        providers.forEach { info ->
                            TextButton(
                                onClick = {
                                    pickerOpen = false
                                    addWidget(info)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    "${info.loadLabel(context.packageManager)} · ${info.provider.packageName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pickerOpen = false }) {
                    Text(if (hebrew) "סגירה" else "Close")
                }
            },
        )
    }
}
