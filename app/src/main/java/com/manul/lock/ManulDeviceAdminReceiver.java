package com.manul.lock;

import android.app.admin.DeviceAdminReceiver;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.PersistableBundle;

import java.util.HashSet;
import java.util.Set;

/**
 * In a managed second space this receiver is the profile owner.
 * Official flow: onEnabled there must set the affiliation id passed
 * in admin extras, otherwise bindDeviceAdminServiceAsUser and
 * installExistingPackage stay unavailable (unaffiliated user).
 */
public class ManulDeviceAdminReceiver extends DeviceAdminReceiver {
    static final String AFFILIATION_ID = "manul-second-space-affiliation-v1";

    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
        try {
            DevicePolicyManager dpm = (DevicePolicyManager)
                    context.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null || !dpm.isProfileOwnerApp(context.getPackageName())) return;
            ComponentName admin = new ComponentName(context, getClass());
            Set<String> ids = new HashSet<>(dpm.getAffiliationIds(admin));
            ids.add(AFFILIATION_ID);
            PersistableBundle extras = null;
            try { extras = intent.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE); } catch (Exception ignored) {}
            if (extras != null) {
                String passed = extras.getString("affiliation_id");
                if (passed != null && !passed.isEmpty()) ids.add(passed);
            }
            dpm.setAffiliationIds(admin, ids);
            // Install Manul + Home into this user from inside, where
            // installExistingPackage is allowed for the calling user.
            try { dpm.installExistingPackage(admin, "com.manul.lock"); } catch (Exception ignored) {}
            try { dpm.installExistingPackage(admin, "com.manul.home"); } catch (Exception ignored) {}
        } catch (Exception ignored) {
        }
    }
}
