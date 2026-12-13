package com.manul.lock;

import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        DevicePolicyManager dpm = (DevicePolicyManager) context.getSystemService(Context.DEVICE_POLICY_SERVICE);
        ComponentName admin = new ComponentName(context, ManulDeviceAdminReceiver.class);
        if (dpm.isDeviceOwnerApp(context.getPackageName()) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            dpm.setUninstallBlocked(admin, context.getPackageName(), true);
        }
    }
}
