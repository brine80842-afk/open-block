package org.openblock

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class NotifService : NotificationListenerService() {
    private var storeInst: Store? = null
    private val store: Store get() {
        val s = storeInst
        if (s != null && s.accountId == Accounts.currentId(this)) return s
        return Store(this).also { storeInst = it }
    }
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (store.muted(sbn.packageName)) cancelNotification(sbn.key)
    }
}
