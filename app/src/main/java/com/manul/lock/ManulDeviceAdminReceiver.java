package com.manul.lock;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class ManulDeviceAdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
        // A newly enabled admin is a fresh setup session, not a continuation
        // of a previous uninstall/restore request.
        try {
            ((ManulApplication) context.getApplicationContext())
                .getSecurePreferences()
                .edit()
                .putBoolean("administration_release_pending", false)
                .apply();
        } catch (RuntimeException error) {
            Log.w("ManulAdmin", "Could not reset the administration-release marker", error);
        }
    }
}
