package com.manul.lock

import org.json.JSONArray
import org.json.JSONObject

/**
 * A remote settings editing session.
 *
 * The snapshot is the last state reported by the selected device. Edits are held locally
 * until Save builds a command batch; this class never writes Android preferences or sends
 * network requests. The same settings UI can therefore render previewSnapshot() while
 * using the target device's reported values as its source of truth.
 */
internal class RemoteSettingsMirrorSession(
    val deviceId: String,
    baseStateVersion: Long,
    snapshot: JSONObject,
) {
    private val reportedSnapshot = JSONObject(snapshot.toString())
    var baseStateVersion: Long = baseStateVersion
        private set
    private val draft = linkedMapOf<String, DraftChange>()

    val pendingCount: Int
        get() = draft.size

    val hasChanges: Boolean
        get() = draft.isNotEmpty()

    data class Capability(
        val supported: Boolean,
        val requiresLocalConfirmation: Boolean = false,
        val reason: String? = null,
    )

    private data class DraftChange(
        val settingId: String,
        val commandType: String,
        val payload: JSONObject,
        val previewPath: String?,
        val previewValue: Any?,
    )

    /**
     * Stage a setting change by stable setting ID. Unsupported actions and actions that
     * require local confirmation cannot be silently queued by the administrator.
     */
    fun stage(
        settingId: String,
        commandType: String,
        payload: JSONObject,
        capability: Capability,
        previewPath: String? = null,
        previewValue: Any? = null,
    ) {
        require(settingId.isNotBlank()) { "settingId must not be blank" }
        require(commandType.isNotBlank()) { "commandType must not be blank" }
        require(capability.supported) {
            capability.reason ?: "This setting is not supported by the selected device."
        }
        require(!capability.requiresLocalConfirmation) {
            capability.reason ?: "This setting requires confirmation on the managed device."
        }
        draft[settingId] = DraftChange(
            settingId = settingId,
            commandType = commandType,
            payload = JSONObject(payload.toString()),
            previewPath = previewPath,
            previewValue = previewValue,
        )
    }

    /** Last acknowledged device state plus the administrator's uncommitted preview edits. */
    fun previewSnapshot(): JSONObject {
        val preview = JSONObject(reportedSnapshot.toString())
        draft.values.forEach { change ->
            val path = change.previewPath ?: return@forEach
            writePath(preview, path, change.previewValue)
        }
        return preview
    }

    /** Discards every unsubmitted edit and restores the last device-reported values. */
    fun discard() {
        draft.clear()
    }

    /**
     * Produces the existing create_remote_command_batch RPC shape. The server inserts the
     * whole command list transactionally; Android applies individual commands and reports
     * each result separately, so this does not claim an Android-side atomic transaction.
     */
    fun buildCommandBatch(): JSONArray {
        val batch = JSONArray()
        draft.values.forEach { change ->
            batch.put(
                JSONObject()
                    .put("key", change.settingId)
                    .put("type", change.commandType)
                    .put("payload", JSONObject(change.payload.toString())),
            )
        }
        return batch
    }

    /**
     * Periodic refresh: adopt the newest reported snapshot and its state
     * version WITHOUT discarding the administrator's draft. The preview
     * keeps showing staged values (e.g. calls/SMS turned off) on top of
     * the fresh snapshot, and Save uses the fresh base version instead
     * of being rejected as stale. Absolute-value commands make this
     * safe: re-applying "off" against a newer snapshot is still "off".
     */
    fun refreshReported(newSnapshot: JSONObject) {
        if (newSnapshot.length() == 0) return
        baseStateVersion = newSnapshot.optLong("state_version", baseStateVersion)
        reportedSnapshot.keys().asSequence().toList().forEach(reportedSnapshot::remove)
        newSnapshot.keys().forEach { key ->
            reportedSnapshot.put(key, newSnapshot.opt(key))
        }
    }

    /** Call only after the device reports its newly acknowledged snapshot. */
    fun acknowledge(newSnapshot: JSONObject) {
        draft.clear()
        refreshReported(newSnapshot)
    }

    private fun writePath(root: JSONObject, path: String, value: Any?) {
        val parts = path.split('.').filter(String::isNotBlank)
        require(parts.isNotEmpty()) { "previewPath must contain a setting path" }
        var current = root
        parts.dropLast(1).forEach { part ->
            val child = current.optJSONObject(part) ?: JSONObject().also { current.put(part, it) }
            current = child
        }
        current.put(parts.last(), value ?: JSONObject.NULL)
    }
}
