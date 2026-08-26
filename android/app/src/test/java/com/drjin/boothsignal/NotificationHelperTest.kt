package com.drjin.boothsignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NotificationHelperTest {
    @Test fun notificationIdIsStableForOneSessionAndDiffersAcrossSessions() {
        val source = "dcinside-post:8759806"
        assertEquals(NotificationHelper.stableNotificationId(source), NotificationHelper.stableNotificationId(source))
        assertNotEquals(
            NotificationHelper.stableNotificationId(source),
            NotificationHelper.stableNotificationId("dcinside-post:8759807")
        )
    }
}
