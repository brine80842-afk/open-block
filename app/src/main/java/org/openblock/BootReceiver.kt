package org.openblock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** After a reboot or an app update, a session that is still running picks up where it left off. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val st = Store(c)
        st.settle()
        if (st.sessionActive()) GuardService.start(c)
    }
}
