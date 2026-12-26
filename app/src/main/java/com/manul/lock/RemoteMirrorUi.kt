package com.manul.lock

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Accessibility
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/**
 * Navigation for the remote settings mirror.
 *
 * The manager does not get one long list of switches. Entering a
 * managed device opens the same shape as Manul on that device: a home
 * screen, then Settings with the same categories in the same order,
 * then the category itself. Every value comes from the selected
 * device's reported snapshot and every edit stays in that device's
 * draft until Save and send.
 */
internal object RemoteMirrorDestination {
    const val HOME = "home"
    const val SETTINGS = "settings"
    const val ACTIVE = "active"
    const val COMMANDS = "commands"
    const val PERMISSIONS = "permissions"
    const val HEALTH = "health"
    const val UPDATES = "updates"

    fun category(id: String) = "category:$id"
    fun categoryId(destination: String): String? =
        destination.removePrefix("category:").takeIf { destination.startsWith("category:") }
}

internal data class RemoteMirrorCategory(
    val id: String,
    val titleHe: String,
    val titleEn: String,
    val subtitleHe: String,
    val subtitleEn: String,
    val icon: ImageVector,
)

/** Same categories, names and order as the local Settings screen. */
internal val remoteMirrorCategories = listOf(
    RemoteMirrorCategory(
        "network", "נעילות רשת וחומרה בסיסיות", "Basic network and hardware locks",
        "Wi-Fi, אינטרנט סלולרי, USB ומצב מפתחים", "Wi-Fi, mobile data, USB and developer options",
        Icons.Default.Wifi,
    ),
    RemoteMirrorCategory(
        "dns", "סינון תוכן וכללי DNS", "Content Filtering & DNS Rules",
        "סינון תוכן וכללי DNS", "DNS filtering and content controls",
        Icons.Default.FilterAlt,
    ),
    RemoteMirrorCategory(
        "system", "הקשחת הגדרות ומסך", "Settings & Screen Hardening",
        "הגבלות מכשיר ומסך", "Device and screen restrictions",
        Icons.Default.Shield,
    ),
    RemoteMirrorCategory(
        "accessibility", "בקרות נגישות והגדרות", "Accessibility & Settings Guards",
        "בקרות נגישות והגדרות", "Accessibility and Settings protections",
        Icons.Default.Accessibility,
    ),
    RemoteMirrorCategory(
        "communications", "תקשורת", "Communications",
        "שיחות והודעות", "Calls and messages",
        Icons.Default.Call,
    ),
    RemoteMirrorCategory(
        "apps", "ניהול וחסימת אפליקציות ותוכן", "App & Content Management",
        "ניהול אפליקציות ובקרות תוכן", "App management and content controls",
        Icons.Default.Apps,
    ),
    RemoteMirrorCategory(
        "kiosk", "לאונצ'ר ומצבי קיוסק", "Launcher & Kiosk Modes",
        "מצבי קונסולה וקיוסק", "Console and kiosk modes",
        Icons.Default.Home,
    ),
    RemoteMirrorCategory(
        "protection", "מכסת זמן לאפליקציות", "App Time Quotas",
        "מכסת זמן יומית לאפליקציות נבחרות", "Daily time limits for selected apps",
        Icons.Default.Timer,
    ),
    RemoteMirrorCategory(
        "schedules", "לוחות זמנים, מסלולים ומיקום", "Schedules, Routes & Location",
        "מגבלות, לוחות שנה ומיקום", "Limits, calendars and location",
        Icons.Default.CalendarMonth,
    ),
)

internal fun remoteMirrorCategory(id: String?): RemoteMirrorCategory? =
    remoteMirrorCategories.firstOrNull { it.id == id }

@Composable
internal fun RemoteMirrorHome(
    hebrew: Boolean,
    deviceName: String,
    reportedState: JSONObject,
    previewState: JSONObject,
    pendingCount: Int,
    onOpenSettings: () -> Unit,
    onOpenActive: () -> Unit,
    onOpenUpdates: () -> Unit,
    onOpenChat: () -> Unit,
    onOpenCommands: () -> Unit,
) {
    val protections = previewState.optJSONObject("settings")
        ?.optJSONObject("protections") ?: JSONObject()
    val protectionItems = devicePolicyProtections
        .filterNot { it.id == "frp" }
        .map { it to protections.optBoolean(it.id, false) }
    val activeCount = protectionItems.count { it.second }
    val owner = reportedState.optBoolean("device_owner")
    val battery = reportedState.opt("battery_percent")
        ?.takeIf { it != JSONObject.NULL }?.toString()
    val version = reportedState.optString("app_version").ifBlank { "—" }
    var protectionsExpanded by remember(deviceName) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(ManulSpacing.section)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painter = painterResource(R.drawable.ic_manul),
                contentDescription = "Manul",
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    deviceName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = ManulPalette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (hebrew) "מנעול במכשיר הזה, כפי שדווח ממנו" else "Manul on this device, as reported by it",
                    style = MaterialTheme.typography.labelMedium,
                    color = ManulPalette.steelLight,
                )
            }
            IconButton(onClick = onOpenChat) {
                Icon(
                    Icons.Default.Chat,
                    contentDescription = if (hebrew) "צ׳אט" else "Chat",
                    tint = ManulPalette.text,
                )
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    Icons.Default.Settings,
                    contentDescription = if (hebrew) "הגדרות" else "Settings",
                    tint = ManulPalette.text,
                )
            }
        }

        Card(
            colors = manulCardColors(),
            shape = ManulShapes.large,
            border = CardDefaults.outlinedCardBorder(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(ManulSpacing.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(92.dp)) {
                        drawCircle(
                            color = ManulPalette.primary.copy(alpha = 0.18f),
                            style = Stroke(width = 10.dp.toPx()),
                        )
                        drawArc(
                            color = ManulPalette.primary,
                            startAngle = -90f,
                            sweepAngle = if (protectionItems.isEmpty()) 0f
                                else 360f * activeCount / protectionItems.size,
                            useCenter = false,
                            style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                        )
                    }
                    Icon(
                        painter = painterResource(R.drawable.ic_manul),
                        contentDescription = null,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        if (hebrew) "מצב ההגנות" else "Protection status",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (owner) {
                            if (hebrew) "בעל מכשיר פעיל" else "Device Owner active"
                        } else {
                            if (hebrew) "ללא בעל מכשיר" else "No Device Owner"
                        },
                        color = if (owner) ManulPalette.primary else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        if (hebrew) "$activeCount מתוך ${protectionItems.size} הגנות פעילות"
                        else "$activeCount of ${protectionItems.size} protections active",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        buildString {
                            append(if (hebrew) "גרסה $version" else "Version $version")
                            if (battery != null) {
                                append(" · ")
                                append(if (hebrew) "סוללה $battery%" else "Battery $battery%")
                            }
                            if (pendingCount > 0) {
                                append(" · ")
                                append(
                                    if (hebrew) "$pendingCount שינויים בטיוטה"
                                    else "$pendingCount draft changes",
                                )
                            }
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = ManulPalette.steelLight,
                    )
                }
            }
        }

        RemoteMirrorCard(
            title = if (hebrew) {
                "מצב ההגנות · $activeCount/${protectionItems.size}"
            } else {
                "Protection status · $activeCount/${protectionItems.size}"
            },
            subtitle = if (protectionsExpanded) {
                if (hebrew) "לחצו כדי לצמצם את הרשימה." else "Tap to collapse the list."
            } else {
                if (hebrew) "הרשימה מצומצמת כברירת מחדל. לחצו לצפייה בכל ההגנות."
                else "Collapsed by default. Tap to view all protections."
            },
            icon = if (protectionsExpanded) Icons.Default.KeyboardArrowUp
                else Icons.Default.KeyboardArrowDown,
            onClick = { protectionsExpanded = !protectionsExpanded },
        )
        if (protectionsExpanded) {
            Column(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface, ManulShapes.medium)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ManulShapes.medium)
                    .padding(vertical = 6.dp),
            ) {
                protectionItems.forEach { (protection, active) ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (active) "✓" else "—",
                            color = if (active) ManulPalette.success
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (hebrew) protection.titleHe else protection.title,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                if (active) {
                                    if (hebrew) "פעיל" else "Active"
                                } else {
                                    if (hebrew) "לא פעיל" else "Inactive"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RemoteMirrorActionCard(
                title = if (hebrew) "הגדרות" else "Settings",
                subtitle = if (hebrew) "כל אפשרויות הניהול" else "Management options",
                icon = Icons.Default.Settings,
                onClick = onOpenSettings,
                modifier = Modifier.weight(1f),
            )
            RemoteMirrorActionCard(
                title = if (hebrew) "פעיל עכשיו" else "Active now",
                subtitle = if (hebrew) "מה דולק במכשיר הזה" else "What is on on this device",
                icon = Icons.Default.Star,
                onClick = onOpenActive,
                modifier = Modifier.weight(1f),
            )
        }

        RemoteMirrorCard(
            title = if (hebrew) "מרכז עדכונים" else "Updates center",
            subtitle = if (hebrew) {
                "גרסה וערוץ עדכונים כפי שדווחו מהמכשיר."
            } else {
                "Version and update channel as reported by the device."
            },
            icon = Icons.Default.Download,
            onClick = onOpenUpdates,
        )
        RemoteMirrorCard(
            title = if (hebrew) "טיוטה ומצב פקודות" else "Draft and command status",
            subtitle = if (pendingCount > 0) {
                if (hebrew) "$pendingCount שינויים ממתינים לשמירה ושליחה."
                else "$pendingCount changes are waiting to be saved and sent."
            } else {
                if (hebrew) "אין שינויים ממתינים בטיוטה."
                else "No changes are waiting in the draft."
            },
            icon = Icons.Default.Lock,
            onClick = onOpenCommands,
        )
    }
}

@Composable
internal fun RemoteMirrorSettingsHome(
    hebrew: Boolean,
    onBack: () -> Unit,
    onCategory: (RemoteMirrorCategory) -> Unit,
    onPermissions: () -> Unit,
    onHealth: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val cleaned = query.trim()
    val visible = remoteMirrorCategories.filter { category ->
        cleaned.isBlank() ||
            category.titleHe.contains(cleaned, ignoreCase = true) ||
            category.titleEn.contains(cleaned, ignoreCase = true) ||
            category.subtitleHe.contains(cleaned, ignoreCase = true) ||
            category.subtitleEn.contains(cleaned, ignoreCase = true) ||
            category.id.contains(cleaned, ignoreCase = true)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        RemoteMirrorPageHeader(
            title = if (hebrew) "הגדרות" else "Settings",
            hebrew = hebrew,
            onBack = onBack,
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            placeholder = {
                Text(if (hebrew) "חיפוש קטגוריית הגדרות" else "Search settings categories")
            },
        )
        if (visible.isEmpty()) {
            Text(
                if (hebrew) "לא נמצאה קטגוריה מתאימה. נסו מילה אחרת."
                else "No matching category. Try another word.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        visible.forEach { category ->
            RemoteMirrorCard(
                title = if (hebrew) category.titleHe else category.titleEn,
                subtitle = if (hebrew) category.subtitleHe else category.subtitleEn,
                icon = category.icon,
                onClick = { onCategory(category) },
            )
        }
        RemoteMirrorCard(
            title = if (hebrew) "כל ההרשאות והגדרות החובה" else "All required permissions & settings",
            subtitle = if (hebrew) {
                "הרשאות ויכולות כפי שדווחו מהמכשיר. שינוי הרשאות נעשה במכשיר עצמו."
            } else {
                "Permissions and capabilities as reported by the device. Permissions change on the device itself."
            },
            icon = Icons.Default.Build,
            onClick = onPermissions,
        )
        RemoteMirrorCard(
            title = if (hebrew) "תקינות המכשיר" else "Device health",
            subtitle = if (hebrew) "בדיקת תקינות המכשיר." else "Device health check.",
            icon = Icons.Default.Shield,
            onClick = onHealth,
        )
    }
}

@Composable
internal fun RemoteMirrorPageHeader(
    title: String,
    hebrew: Boolean,
    onBack: () -> Unit,
    subtitle: String? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text(if (hebrew) "חזרה" else "Back")
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun RemoteMirrorCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        colors = manulCardColors(),
        shape = ManulShapes.medium,
        border = CardDefaults.outlinedCardBorder(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(ManulSpacing.cardPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(42.dp)
                    .background(ManulPalette.primaryContainer.copy(alpha = 0.82f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = ManulPalette.steelLight)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun RemoteMirrorActionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.heightIn(min = 118.dp)
            .clickable(role = Role.Button, onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = ManulPalette.surface.copy(alpha = 0.96f),
        ),
        shape = RoundedCornerShape(
            topStart = 22.dp,
            topEnd = 10.dp,
            bottomEnd = 22.dp,
            bottomStart = 10.dp,
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            ManulPalette.steel.copy(alpha = 0.72f),
        ),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier.size(38.dp)
                    .background(ManulPalette.primaryContainer.copy(alpha = 0.82f), RoundedCornerShape(11.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = ManulPalette.steelLight)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    color = ManulPalette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = ManulPalette.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun RemoteMirrorLockedNote(hebrew: Boolean, textHe: String, textEn: String) {
    Row(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, ManulShapes.medium)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, ManulShapes.medium)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
            if (hebrew) textHe else textEn,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(2.dp))
}
