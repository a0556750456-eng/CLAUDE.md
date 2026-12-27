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

/** Cellular-only zone detection: serving/neighbour cell identities, never Wi-Fi. */
internal object CellZoneManager {
    fun prefKey(groupId: String) = "cell_zone_cells_$groupId"
    fun enabledKey(groupId: String) = "cell_zone_enabled_$groupId"

    fun currentCells(context: Context): Set<String> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return emptySet()
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return emptySet()
        val infos = runCatching { tm.allCellInfo }.getOrNull().orEmpty()
        return infos.mapNotNull { info ->
            when (info) {
                is CellInfoLte -> info.cellIdentity.let { "lte:${it.mccString}:${it.mncString}:${it.tac}:${it.ci}" }
                is CellInfoGsm -> info.cellIdentity.let { "gsm:${it.mccString}:${it.mncString}:${it.lac}:${it.cid}" }
                is CellInfoWcdma -> info.cellIdentity.let { "wcdma:${it.mccString}:${it.mncString}:${it.lac}:${it.cid}" }
                is CellInfoNr -> (info.cellIdentity as? android.telephony.CellIdentityNr)?.let { "nr:${it.mccString}:${it.mncString}:${it.tac}:${it.nci}" }
                else -> null
            }
        }.toSet()
    }
}
