package com.manul.lock

import android.telecom.Call
import android.telecom.CallScreeningService

class ManulCallScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val enabled = (application as ManulApplication).securePreferences
            .getBoolean("incoming_calls", false)
        val response = if (enabled) {
            CallScreeningService.CallResponse.Builder()
                .setRejectCall(true)
                .setDisallowCall(true)
                .setSkipCallLog(false)
                .setSkipNotification(true)
                .build()
        } else {
            CallScreeningService.CallResponse.Builder().build()
        }
        respondToCall(details, response)
    }
}
