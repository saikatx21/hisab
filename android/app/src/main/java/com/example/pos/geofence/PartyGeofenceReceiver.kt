package com.example.pos.geofence

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.pos.MainActivity
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Handles only party-fence transitions; it never records a salesperson location. */
class PartyGeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = com.google.android.gms.location.GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError() || event.geofenceTransition !in setOf(
                com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_ENTER,
                com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_EXIT,
            )
        ) return
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                PosApi.restoreSession(app)
                val stateScope = PartyGeofenceManager.currentScope()
                val cacheScope = PartyGeofenceManager.currentCacheScope()
                if (!PosApi.signedIn || !PosApi.isSalesUser || stateScope == null || cacheScope == null ||
                    !PartyGeofenceStore.isConsented(app, stateScope) || !PartyGeofenceStore.isShiftActive(app, stateScope)
                ) return@launch

                val ids = event.triggeringGeofences.orEmpty().mapNotNull { it.requestId.toIntOrNull() }.toSet()
                if (ids.isEmpty()) return@launch
                val entering = event.geofenceTransition ==
                    com.google.android.gms.location.Geofence.GEOFENCE_TRANSITION_ENTER
                PartyGeofenceManager.refreshFromCache(app, cacheScope)
                if (!entering || !PartyGeofenceManager.hasNotificationPermission(app)) return@launch

                val parties = runCatching { PosDb.get(app).dao().companyParties(cacheScope) }.getOrNull().orEmpty()
                    .filter { it.id in ids && it.partyType == "customer" }
                if (parties.isEmpty()) return@launch
                showNearbyNotification(app, parties.map { it.id to it.name })
            } finally {
                pending.finish()
            }
        }
    }

    private fun showNearbyNotification(context: Context, parties: List<Pair<Int, String>>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Nearby parties", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val partyIds = parties.map { it.first }.toIntArray()
        val names = parties.map { it.second }.distinct()
        val openPicker = Intent(context, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_START_WITH_PARTY_PICKER, true)
            .putExtra(MainActivity.EXTRA_NEARBY_PARTY_IDS, partyIds)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            context,
            partyIds.firstOrNull() ?: 0,
            openPicker,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val title = if (names.size == 1) "Nearby: ${names.first()}" else "${names.size} nearby parties"
        val body = names.take(3).joinToString(", ") + if (names.size > 3) " and ${names.size - 3} more" else ""
        runCatching {
            NotificationManagerCompat.from(context).notify(
                NOTIFICATION_ID,
                NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_dialog_map)
                    .setContentTitle(title)
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setContentIntent(pending)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "party_geofence"
        private const val NOTIFICATION_ID = 7316
    }
}
