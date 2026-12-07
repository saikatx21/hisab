package com.example.pos

import org.junit.Assert.assertEquals
import org.junit.Test

class AppStoreListingPolicyTest {
    @Test fun bothStoreDestinationsUseThePermanentReleasePackage() {
        assertEquals("market://details?id=com.hisab.pos", AppStoreListingPolicy.marketUri())
        assertEquals(
            "https://play.google.com/store/apps/details?id=com.hisab.pos",
            AppStoreListingPolicy.webUri(),
        )
    }
}
