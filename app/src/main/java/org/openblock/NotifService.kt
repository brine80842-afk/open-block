package org.openblock

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifService : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val s = Store(this)
        if (s.muteNotifs && s.blockingNow() && sbn.packageName in s.apps) cancelNotification(sbn.key)
    }
}
