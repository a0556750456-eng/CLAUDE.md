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
        assertEquals(false, session.previewSnapshot().getJSONObject("appearance").getBoolean("dark_mode"))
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
}
