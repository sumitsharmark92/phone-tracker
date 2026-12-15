package com.example.tracker.util

import android.content.Context
import android.os.BatteryManager

object Battery {
    /** Current charge 0..100, or -1 if unavailable. */
    fun level(context: Context): Int {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        return bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
    }
}
