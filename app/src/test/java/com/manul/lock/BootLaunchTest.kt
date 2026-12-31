package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class BootLaunchTest {
    @Test fun separateHomeStaysInFrontOnBoot() {
        assertEquals(
            BootLaunch.BootTarget.SEPARATE_HOME,
            BootLaunch.bootTarget(null, "com.manul.home"),
        )
    }

    @Test fun manulDoesNotHijackAnotherLauncherOnBoot() {
        assertEquals(
            BootLaunch.BootTarget.NONE,
            BootLaunch.bootTarget(null, "com.example.launcher"),
        )
        assertEquals(BootLaunch.BootTarget.NONE, BootLaunch.bootTarget(null, null))
    }

    @Test fun internalModeStillOpensInternalHome() {
        assertEquals(
            BootLaunch.BootTarget.INTERNAL_HOME,
            BootLaunch.bootTarget("multi_home", "com.manul.home"),
        )
    }

    @Test fun leftoverManulDefaultWithoutModeGoesToHomeSettings() {
        assertEquals(
            BootLaunch.BootTarget.HOME_SETTINGS,
            BootLaunch.bootTarget(null, "com.manul.lock"),
        )
    }

    @Test fun homeLayerDesiredSurfacesChoiceInsteadOfSilentCancel() {
        assertEquals(
            BootLaunch.BootTarget.HOME_SETTINGS,
            BootLaunch.bootTarget(null, "com.example.launcher", homeLayerDesired = true),
        )
        assertEquals(
            BootLaunch.BootTarget.SEPARATE_HOME,
            BootLaunch.bootTarget(null, "com.manul.home", homeLayerDesired = true),
        )
        assertEquals(
            BootLaunch.BootTarget.INTERNAL_HOME,
            BootLaunch.bootTarget("console", "com.manul.home", homeLayerDesired = true),
        )
    }
}
