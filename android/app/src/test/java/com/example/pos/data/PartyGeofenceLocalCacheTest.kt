package com.example.pos.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class PartyGeofenceLocalCacheTest {
    @Test
    fun localPinSaveIsCompanyScopedAndSurvivesWorkerRefreshWithoutPinData() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "party-geofence-local-cache.db")
        try {
            val dao = db.dao()
            dao.upsertCompanyParties(
                listOf(
                    CachedPartyEntity("company-a", 41, "C-41", "Customer A", "customer", null, null, null, null),
                    CachedPartyEntity("company-b", 41, "C-41", "Customer B", "customer", null, null, null, null),
                    CachedPartyEntity("company-a", 42, "S-42", "Supplier A", "supplier", null, null, null, null),
                ),
            )

            assertEquals(1, dao.savePartyGeofencePin("company-a", 41, 185200000L, 738500000L, 75, 12, 8))
            assertEquals(0, dao.savePartyGeofencePin("company-b", 99, 0L, 0L, 75, 12, 8))
            assertEquals(0, dao.savePartyGeofencePin("company-a", 42, 0L, 0L, 75, 12, 8))

            dao.replaceCompanyParties(
                "company-a",
                listOf(CachedPartyEntity("company-a", 41, "C-41", "Customer A updated", "customer", null, null, null, null)),
                preserveGeofencePins = true,
            )

            val saved = dao.companyParty("company-a", 41)
            assertNotNull(saved)
            assertEquals(185200000L, saved?.latitudeE7)
            assertEquals(738500000L, saved?.longitudeE7)
            assertEquals(75, saved?.radiusM)
            assertEquals(12, saved?.captureAccuracyM)
            val queued = dao.pendingLocalPartyGeofenceSyncOutbox("company-a").single()
            assertEquals(8, queued.actorUserId)
            assertEquals(185200000L, queued.latitudeE7)
            assertEquals("pending", queued.state)
            assertEquals(1, dao.recordLocalPartyGeofenceSyncAttempt("company-a", 41, 2000L))
            assertEquals(
                1,
                dao.verifyLocalPartyGeofenceSync(
                    "company-a", 41, 8, 185200000L, 738500000L, 75, 12, 3000L,
                ),
            )
            assertEquals(0, dao.pendingLocalPartyGeofenceSyncOutbox("company-a").size)
            assertNull(dao.companyParty("company-b", 41)?.latitudeE7)
            assertNull(dao.companyParty("company-a", 42)?.latitudeE7)
        } finally {
            db.close()
        }
    }
}
