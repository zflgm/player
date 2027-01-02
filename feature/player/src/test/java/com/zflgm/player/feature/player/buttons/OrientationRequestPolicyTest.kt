package com.zflgm.player.feature.player.buttons

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrientationRequestPolicyTest {

    @Test
    fun android17LargeScreenIgnoresOrientationRequests() {
        assertTrue(orientationRequestsIgnored(sdkInt = 37, targetSdk = 37, smallestScreenWidthDp = 813))
    }

    @Test
    fun phonesAndOlderTabletsStillShowTheRotateButton() {
        assertFalse(orientationRequestsIgnored(sdkInt = 37, targetSdk = 37, smallestScreenWidthDp = 411))
        assertFalse(orientationRequestsIgnored(sdkInt = 35, targetSdk = 37, smallestScreenWidthDp = 813))
    }
}
