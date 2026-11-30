package com.connectpay.app.feature.notifications.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OneSignalManagerTest {

    @Test
    fun `isValidAppId rejects empty and placeholder values and accepts UUIDs`() {
        assertFalse(OneSignalManager.isValidAppId(""))
        assertFalse(OneSignalManager.isValidAppId("   "))
        assertFalse(OneSignalManager.isValidAppId("YOUR_ONESIGNAL_APP_ID"))
        assertFalse(OneSignalManager.isValidAppId("placeholder-app-id"))
        assertFalse(OneSignalManager.isValidAppId("not-a-uuid"))
        assertTrue(OneSignalManager.isValidAppId("11111111-2222-4333-8444-555555555555"))
    }
}
