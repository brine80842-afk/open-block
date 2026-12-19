package org.openblock

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/** Prevents uninstalling OpenBlock while enabled as a device admin. */
class OpenBlockAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        val st = Store(context)
        st.settle()
        return if (st.lockedNow()) {
            "A focus session is active. Wait for the timer to finish or pull your parachute first."
        } else {
            "Disabling uninstall protection lets OpenBlock be removed."
        }
    }
}
