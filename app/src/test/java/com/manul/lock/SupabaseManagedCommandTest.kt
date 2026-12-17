package com.manul.lock

import android.os.UserManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SupabaseManagedCommandTest {
    @Test
    fun remoteProtectionKeysMapOnlyToExplicitlySupportedAndroidRestrictions() {
        assertEquals(UserManager.DISALLOW_CAMERA, remoteProtectionRestriction("camera"))
        assertEquals(UserManager.DISALLOW_SCREEN_CAPTURE, remoteProtectionRestriction("screen_capture"))
        assertEquals(UserManager.DISALLOW_SAFE_BOOT, remoteProtectionRestriction("safe_boot"))
        assertEquals(UserManager.DISALLOW_USB_FILE_TRANSFER, remoteProtectionRestriction("usb_file_transfer"))
        assertEquals(UserManager.DISALLOW_MOUNT_PHYSICAL_MEDIA, remoteProtectionRestriction("physical_media"))
        assertEquals(UserManager.DISALLOW_BACKUP, remoteProtectionRestriction("backup_service"))
        assertEquals(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, remoteProtectionRestriction("unknown_sources"))
        assertEquals(UserManager.DISALLOW_UNINSTALL_APPS, remoteProtectionRestriction("uninstall_apps"))
        assertEquals(UserManager.DISALLOW_CONFIG_MOBILE_NETWORKS, remoteProtectionRestriction("mobile_networks"))
    }

    @Test
    fun remoteProtectionRejectsUnknownKeys() {
        assertNull(remoteProtectionRestriction("wifi_lock"))
        assertNull(remoteProtectionRestriction("arbitrary"))
        assertNull(remoteProtectionRestriction(""))
    }
}
