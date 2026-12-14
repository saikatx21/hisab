package com.example.pos.geofence

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.pos.net.PosApi

/** Re-registers the active, consented sales shift after Android restarts. */
class PartyGeofenceBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        PosApi.restoreSession(context)
        PartyGeofenceManager.prepareCurrentSession(context)
    }
}
