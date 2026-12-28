package com.manul.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsGuardDecisionsTest {
    @Test
    fun searchPlaceholderDoesNotBlockWithoutInteraction() {
        assertFalse(shouldBlockSettingsSearch(true, false, false, false, false, true, false))
        assertFalse(shouldBlockSettingsSearch(true, false, false, false, true, true, false))
        assertFalse(shouldBlockSettingsSearch(true, false, false, false, true, false, true))
        assertFalse(shouldBlockSettingsSearch(false, true, true, true, true, true, true))
        assertTrue(shouldBlockSettingsSearch(true, false, false, true, false, true, false))
        assertTrue(shouldBlockSettingsSearch(true, false, false, false, true, true, true))
        assertTrue(shouldBlockSettingsSearch(true, true, false, false, false, false, false))
        assertTrue(shouldBlockSettingsSearch(true, false, true, false, false, false, false))
    }

    @Test
    fun gearDetectionSupportsOemResourceIdsAndParentLabels() {
        assertFalse(shouldBlockSettingsGear(true, false, listOf("settings_button"), emptyList(), listOf("Settings"), true))
        assertTrue(shouldBlockSettingsGear(true, true, listOf("com.android.systemui:id/qs_settings"), emptyList(), emptyList(), true))
        assertTrue(shouldBlockSettingsGear(true, true, emptyList(), listOf("android.widget.ImageView"), listOf("הגדרות מערכת"), true))
        assertTrue(shouldBlockSettingsGear(true, true, listOf("com.vendor:id/gear_icon"), emptyList(), emptyList(), true))
        assertFalse(shouldBlockSettingsGear(false, true, listOf("settings_button"), emptyList(), listOf("Settings"), true))
    }

    @Test
    fun editDetectionSupportsOemEditScreensAndButtonsWithoutBlockingShadeLabel() {
        assertTrue(shouldBlockQuickSettingsEdit(true, true, emptyList(), listOf("עריכה"), "", "", emptyList()))
        assertTrue(shouldBlockQuickSettingsEdit(true, false, emptyList(), emptyList(), "com.android.systemui.qs.customize.QSCustomizer", "", emptyList()))
        assertTrue(shouldBlockQuickSettingsEdit(true, false, emptyList(), emptyList(), "", "", listOf("com.android.systemui:id/qs_edit_mode")))
        assertTrue(shouldBlockQuickSettingsEdit(true, false, emptyList(), emptyList(), "", "Drag to add tiles", emptyList()))
        assertFalse(shouldBlockQuickSettingsEdit(true, false, emptyList(), emptyList(), "", "Edit tiles", emptyList()))
        assertFalse(shouldBlockQuickSettingsEdit(true, false, emptyList(), emptyList(), "", "Edit", emptyList()))
        assertFalse(shouldBlockQuickSettingsEdit(false, true, emptyList(), listOf("Edit"), "", "", emptyList()))
    }

    @Test
    fun sectionTitlesAndRowsMustMatchExactly() {
        val names = listOf("Network & Internet", "רשת ואינטרנט")
        assertTrue(matchesSettingsSection("רשת ואינטרנט", names))
        assertTrue(matchesSettingsSection("Network and Internet", listOf("network and internet")))
        assertFalse(matchesSettingsSection("Settings Network & Internet Apps", names))
        assertFalse(matchesSettingsSection("Internet", names))
    }
}
