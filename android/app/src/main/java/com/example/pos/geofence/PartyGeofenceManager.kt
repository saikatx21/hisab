package com.example.pos.geofence

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import com.google.android.gms.location.CancellationTokenSource
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Registers no more than Android's supported 100 company-cached party fences. */
object PartyGeofenceManager {
    private const val PENDING_INTENT_REQUEST = 7315
    private val generation = AtomicInteger()

    fun hasForegroundLocation(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasBackgroundLocation(context: Context): Boolean = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(context: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun currentScope(): String? = PartyGeofenceStore.scope(
        PosApi.currentCompanyId,
        PosApi.currentSessionScopeId,
    )

    fun currentCacheScope(): String? = PosApi.customerCacheScope

    fun refreshRegistration(context: Context, scope: String, entries: List<PosApi.PartyGeofenceEntry>) {
        val parties = entries.map { entry ->
            CachedPartyEntity(
                scope = scope,
                id = entry.id,
                code = entry.code,
                name = entry.name,
                partyType = "customer",
                gstin = null,
                phone = null,
                groupId = null,
                lastTransactionDate = null,
                latitudeE7 = entry.latitudeE7,
                longitudeE7 = entry.longitudeE7,
                radiusM = entry.radiusM,
                captureAccuracyM = entry.captureAccuracyM,
            )
        }
        register(context, scope, parties)
    }

    fun refreshFromCache(context: Context, expectedScope: String? = currentCacheScope()) {
        val cacheScope = expectedScope ?: return
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            if (cacheScope != currentCacheScope()) return@launch
            val parties = runCatching { PosDb.get(app).dao().companyParties(cacheScope) }.getOrNull() ?: return@launch
            register(app, cacheScope, parties)
        }
    }

    fun stopShift(context: Context) {
        PartyGeofenceStore.endShift(context.applicationContext)
        removeRegistered(context.applicationContext)
    }

    fun revokeConsent(context: Context) {
        PartyGeofenceStore.revokeConsent(context.applicationContext)
        removeRegistered(context.applicationContext)
    }

    fun prepareCurrentSession(context: Context) {
        val app = context.applicationContext
        val stateScope = currentScope()
        val cacheScope = currentCacheScope()
        if (!PosApi.signedIn || !PosApi.isSalesUser || stateScope == null || cacheScope == null) {
            removeRegistered(app)
            return
        }
        val before = PartyGeofenceStore.scopeFromStore(app)
        PartyGeofenceStore.prepareScope(app, stateScope)
        if (before != null && before != stateScope) removeRegistered(app)
        if (PartyGeofenceStore.isShiftActive(app, stateScope)) refreshFromCache(app, cacheScope)
        else removeRegistered(app)
    }

    private fun register(context: Context, scope: String, parties: List<CachedPartyEntity>) {
        val app = context.applicationContext
        val stateScope = currentScope()
        PartyGeofenceStore.prepareScope(app, stateScope)
        if (!PosApi.signedIn || !PosApi.isSalesUser || scope != currentCacheScope() || stateScope == null ||
            !PartyGeofenceStore.isConsented(app, stateScope) || !PartyGeofenceStore.isShiftActive(app, stateScope) ||
            !hasForegroundLocation(app) || !hasBackgroundLocation(app)
        ) {
            removeRegistered(app)
            return
        }
        val locations = parties.filter {
            it.partyType == "customer" && it.latitudeE7 != null && it.longitudeE7 != null &&
                it.radiusM != null &&
                it.radiusM in PartyGeofencePolicy.MIN_RADIUS_METERS..PartyGeofencePolicy.MAX_RADIUS_METERS
        }
        if (locations.isEmpty()) {
            removeRegistered(app)
            return
        }
        val scopeExpiry = PartyGeofenceStore.shiftExpiresAt(app, stateScope) ?: run {
            removeRegistered(app)
            return
        }
        val remainingMillis = (scopeExpiry - System.currentTimeMillis()).coerceAtLeast(1L)
        val requestGeneration = generation.incrementAndGet()
        val client = LocationServices.getGeofencingClient(app)
        val pendingIntent = geofencePendingIntent(app)
        val locationClient = LocationServices.getFusedLocationProviderClient(app)
        val cancellation = CancellationTokenSource()
        val locationTask = runCatching {
            locationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cancellation.token)
        }.getOrNull()

        val continueWith: (Location?) -> Unit = continueWith@{ currentLocation ->
            if (requestGeneration != generation.get() || scope != currentCacheScope() || stateScope != currentScope() ||
                !PartyGeofenceStore.isShiftActive(app, stateScope)
            ) return@continueWith
            val selected = if (locations.size <= PartyGeofencePolicy.MAX_REGISTERED_GEOFENCES) {
                locations
            } else if (currentLocation != null) {
                locations.sortedBy { party ->
                    PartyGeofencePolicy.distanceMeters(
                        currentLocation.latitude,
                        currentLocation.longitude,
                        party.latitudeE7!! / 10_000_000.0,
                        party.longitudeE7!! / 10_000_000.0,
                    )
                }.take(PartyGeofencePolicy.MAX_REGISTERED_GEOFENCES)
            } else {
                locations.sortedBy { it.id }.take(PartyGeofencePolicy.MAX_REGISTERED_GEOFENCES)
            }
            val fences = selected.map { party ->
                Geofence.Builder()
                    .setRequestId(party.id.toString())
                    .setCircularRegion(
                        party.latitudeE7!! / 10_000_000.0,
                        party.longitudeE7!! / 10_000_000.0,
                        party.radiusM!!.toFloat(),
                    )
                    .setExpirationDuration(remainingMillis)
                    .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                    .build()
            }
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofences(fences)
                .build()
            val add = { client.addGeofences(request, pendingIntent) }
            client.removeGeofences(pendingIntent)
                .addOnSuccessListener { if (requestGeneration == generation.get()) add() }
                .addOnFailureListener { if (requestGeneration == generation.get()) add() }
        }

        if (locationTask == null) continueWith(null)
        else locationTask
            .addOnSuccessListener(continueWith)
            .addOnFailureListener { continueWith(null) }
    }

    private fun geofencePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, PartyGeofenceReceiver::class.java)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, PENDING_INTENT_REQUEST, intent, flags)
    }

    private fun removeRegistered(context: Context) {
        generation.incrementAndGet()
        runCatching {
            LocationServices.getGeofencingClient(context.applicationContext)
                .removeGeofences(geofencePendingIntent(context.applicationContext))
        }
    }
}
