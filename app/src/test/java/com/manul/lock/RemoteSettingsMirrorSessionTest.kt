package com.manul.lock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteSettingsMirrorSessionTest {
    @Test
    fun previewUsesTargetSnapshotAndDoesNotMutateReportedState() {
        val source = JSONObject().put("appearance", JSONObject().put("dark_mode", false))
        val session = RemoteSettingsMirrorSession("device-1", 7L, source)

        session.stage(
            settingId = "appearance.dark_mode",
            commandType = "preference",
            payload = JSONObject().put("path", "appearance.dark_mode").put("value", true),
            capability = RemoteSettingsMirrorSession.Capability(supported = true),
            previewPath = "appearance.dark_mode",
            previewValue = true,
        )

        assertEquals(false, source.getJSONObject("appearance").getBoolean("dark_mode"))
        assertEquals(true, session.previewSnapshot().getJSONObject("appearance").getBoolean("dark_mode"))
    }

    @Test
    fun stagingSameSettingReplacesPreviousIntentAndCancelClearsDraft() {
        val session = RemoteSettingsMirrorSession(
            "device-1",
            3L,
            JSONObject().put("protections", JSONObject().put("wifi", false)),
        )
        val capability = RemoteSettingsMirrorSession.Capability(supported = true)

        session.stage("protections.wifi", "protection_toggle",
            JSONObject().put("key", "wifi").put("enabled", true), capability,
            "protections.wifi", true)
        session.stage("protections.wifi", "protection_toggle",
            JSONObject().put("key", "wifi").put("enabled", false), capability,
            "protections.wifi", false)

        assertEquals(1, session.pendingCount)
        assertEquals(false, session.previewSnapshot().getJSONObject("protections").getBoolean("wifi"))
        assertEquals(false, session.buildCommandBatch().getJSONObject(0).getJSONObject("payload").getBoolean("enabled"))

        session.discard()
        assertFalse(session.hasChanges)
        assertEquals(0, session.pendingCount)
        assertEquals(false, session.previewSnapshot().getJSONObject("protections").getBoolean("wifi"))
        assertEquals(0, session.buildCommandBatch().length())
    }

    @Test
    fun unsupportedOrLocallyConfirmedChangesAreRejected() {
        val session = RemoteSettingsMirrorSession("device-1", 1L, JSONObject())
        assertThrows(IllegalArgumentException::class.java) {
            session.stage("camera", "protection_toggle", JSONObject(),
                RemoteSettingsMirrorSession.Capability(false, reason = "Not supported"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            session.stage("accessibility", "guard_toggle", JSONObject(),
                RemoteSettingsMirrorSession.Capability(true, requiresLocalConfirmation = true))
        }
        assertTrue(session.buildCommandBatch().length() == 0)
    }

    @Test
    fun remoteMirrorCapabilityUsesManagedDevicePrerequisites() {
        val alwaysOnVpn = RemoteSettingsMirror.catalog.first { it.id == "dns_always_on" }
        fun state(deviceOwner: Boolean, vpnConsent: Boolean, enabled: Boolean = false) =
            JSONObject()
                .put("capabilities", JSONObject()
                    .put("device_owner", deviceOwner)
                    .put("vpn_consent", vpnConsent))
                .put("settings", JSONObject()
                    .put("mirror", JSONObject().put("dns_always_on", enabled)))

        val noOwner = RemoteSettingsMirror.capability(
            alwaysOnVpn, state(deviceOwner = false, vpnConsent = true), true, true,
        )
        assertFalse(noOwner.supported)
        assertTrue(noOwner.reason.orEmpty().contains("בעל מכשיר"))

        val noVpnConsent = RemoteSettingsMirror.capability(
            alwaysOnVpn, state(deviceOwner = true, vpnConsent = false), true, true,
        )
        assertFalse(noVpnConsent.supported)
        assertTrue(noVpnConsent.reason.orEmpty().contains("VPN"))

        val ready = RemoteSettingsMirror.capability(
            alwaysOnVpn, state(deviceOwner = true, vpnConsent = true), true, true,
        )
        assertTrue(ready.supported)

        // Turning an existing policy OFF remains a recovery path even if
        // its prerequisites are no longer present on the managed device.
        val recovery = RemoteSettingsMirror.capability(
            alwaysOnVpn, state(deviceOwner = false, vpnConsent = false, enabled = true), false, true,
        )
        assertTrue(recovery.supported)
    }

    @Test
    fun remoteMirrorCapabilityRequiresExistingPasswordBeforeEnablingAppLock() {
        val appLock = RemoteSettingsMirror.catalog.first { it.id == "app_lock_enabled" }
        val state = JSONObject()
            .put("capabilities", JSONObject().put("app_lock_password_available", false))
            .put("settings", JSONObject().put("mirror", JSONObject().put("app_lock_enabled", false)))
        val capability = RemoteSettingsMirror.capability(appLock, state, true, true)
        assertFalse(capability.supported)
        assertTrue(capability.reason.orEmpty().contains("סיסמ"))
    }

    @Test
    fun acknowledgedSnapshotReplacesBaselineAndClearsDraft() {
        val session = RemoteSettingsMirrorSession(
            "device-1", 4L,
            JSONObject().put("appearance", JSONObject().put("dark_mode", false)),
        )
        session.stage("appearance.dark_mode", "preference",
            JSONObject().put("value", true),
            RemoteSettingsMirrorSession.Capability(true),
            "appearance.dark_mode", true)

        session.acknowledge(JSONObject().put("appearance", JSONObject().put("dark_mode", true)))

        assertFalse(session.hasChanges)
        assertEquals(true, session.previewSnapshot().getJSONObject("appearance").getBoolean("dark_mode"))
    }

    @Test
    fun periodicRefreshKeepsStagedTurnOffAndUpdatesBaseVersion() {
        val session = RemoteSettingsMirrorSession(
            "device-1", 4L,
            JSONObject().put("state_version", 4L)
                .put("settings", JSONObject().put("protections",
                    JSONObject().put("sms", true).put("outgoing_calls", true))),
        )
        val capability = RemoteSettingsMirrorSession.Capability(true)
        session.stage("protection:sms", "protection_toggle",
            JSONObject().put("key", "sms").put("enabled", false), capability,
            "settings.protections.sms", false)
        session.stage("protection:outgoing_calls", "protection_toggle",
            JSONObject().put("key", "outgoing_calls").put("enabled", false), capability,
            "settings.protections.outgoing_calls", false)

        // 20-second refresh still reports the old ON values.
        session.refreshReported(
            JSONObject().put("state_version", 5L)
                .put("settings", JSONObject().put("protections",
                    JSONObject().put("sms", true).put("outgoing_calls", true))),
        )

        assertTrue(session.hasChanges)
        assertEquals(5L, session.baseStateVersion)
        val protections = session.previewSnapshot()
            .getJSONObject("settings").getJSONObject("protections")
        assertFalse(protections.getBoolean("sms"))
        assertFalse(protections.getBoolean("outgoing_calls"))
    }
}
