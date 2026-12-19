package org.openblock

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifService : NotificationListenerService() {
    private val store by lazy { Store(this) }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (store.muted(sbn.packageName)) cancelNotification(sbn.key)
    }
}
