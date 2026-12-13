package com.manul.lock

internal data class CaptureRestrictions(val screen: Boolean, val thirdParty: Boolean) {
    val platformBlocked: Boolean get() = screen || thirdParty

    fun withScreen(enabled: Boolean) = copy(screen = enabled)
    fun withThirdParty(enabled: Boolean) = copy(thirdParty = enabled)
}
