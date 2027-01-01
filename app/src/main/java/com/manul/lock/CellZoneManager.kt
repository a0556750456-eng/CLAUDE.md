package com.manul.lock

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.CellInfoGsm
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellInfoWcdma
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * Cellular evidence for location zones: serving/neighbour cell
 * identities, never Wi-Fi. Cellular data never proves entry -- a
 * matching cell must not turn a zone on (entry is real GPS only, and
 * any legacy cellular entry is cancelled by simply not counting it).
 * Its only use is a drastic exit: every captured cell is gone.
 */
internal object CellZoneManager {
    fun prefKey(groupId: String) = "cell_zone_cells_$groupId"
    fun enabledKey(groupId: String) = "cell_zone_enabled_$groupId"

    /**
     * Drastic exit only: cells were captured at the place, cells are
     * readable now, and not one captured cell is still visible. Any
     * overlap, an empty capture, or no readable cells (UNKNOWN: no
     * signal, permission, airplane mode) proves nothing and must not
     * change the proven inside/outside state.
     */
    fun isDrasticExit(capturedCells: Set<String>, currentCells: Set<String>): Boolean =
        capturedCells.isNotEmpty() && currentCells.isNotEmpty() &&
            capturedCells.none { it in currentCells }

    /**
     * What an editor save may do to the captured cells: never capture
     * the cells visible at edit time (editing the home zone from
     * work saved work cells, which then "proved" a drastic exit at
     * home). Capture happens only on GPS-proven presence. An
     * unchanged fence keeps its capture; a changed/new fence clears
     * it for recapture on the next proven entry; turning cellular
     * off clears it.
     */
    fun capturedCellsOnSave(
        existingCells: Set<String>,
        cellularEnabled: Boolean,
        fenceChanged: Boolean,
    ): Set<String> = when {
        !cellularEnabled -> emptySet()
        fenceChanged -> emptySet()
        else -> existingCells
    }

    fun currentCells(context: Context): Set<String> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return emptySet()
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return emptySet()
        val infos = runCatching { tm.allCellInfo }.getOrNull().orEmpty()
        return infos.mapNotNull { info ->
            when (info) {
                is CellInfoLte -> info.cellIdentity.let { "lte:${it.mccString}:${it.mncString}:${it.tac}:${it.ci}" }
                is CellInfoGsm -> info.cellIdentity.let { "gsm:${it.mccString}:${it.mncString}:${it.lac}:${it.cid}" }
                is CellInfoWcdma -> info.cellIdentity.let { "wcdma:${it.mccString}:${it.mncString}:${it.lac}:${it.cid}" }
                else -> nrCellId(info)
            }
        }.toSet()
    }

    /**
     * CellInfoNr exists only from API 29. The instanceof itself loads
     * the class, so it lives in this separate method that is only
     * entered on API 29+: below that, touching the class threw
     * NoClassDefFoundError (an Error, not caught by the receivers'
     * Exception handlers) and killed the location path.
     */
    private fun nrCellId(info: android.telephony.CellInfo): String? {
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val nr = info as? CellInfoNr ?: return null
        return (nr.cellIdentity as? android.telephony.CellIdentityNr)
            ?.let { "nr:${it.mccString}:${it.mncString}:${it.tac}:${it.nci}" }
    }
}
