package com.rohitvarma.ringwise.mobile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRestoreOnboardingTest {
    @Test
    fun emptyUnsignedInPhoneShowsGoogleRestoreOnboarding() {
        assertTrue(shouldShowCloudRestoreOnboarding(alarmsEmpty = true, accountEmail = null))
    }

    @Test
    fun signedInOrExistingAlarmPhoneDoesNotShowOnboarding() {
        assertFalse(
            shouldShowCloudRestoreOnboarding(
                alarmsEmpty = true,
                accountEmail = "rohit@example.com",
            ),
        )
        assertFalse(shouldShowCloudRestoreOnboarding(alarmsEmpty = false, accountEmail = null))
    }
}
