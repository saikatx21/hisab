package com.example.pos

import com.example.pos.party.CustomerCachePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerCachePolicyTest {
    @Test fun a_non_empty_cache_is_only_usable_by_the_same_live_login() {
        assertTrue(CustomerCachePolicy.canUse("login-a", "login-a", 1))
        assertFalse(CustomerCachePolicy.canUse("login-a", "login-b", 1))
        assertFalse(CustomerCachePolicy.canUse(null, "login-a", 1))
    }

    @Test fun an_empty_cache_does_not_replace_the_network_lookup() {
        assertFalse(CustomerCachePolicy.canUse("login-a", "login-a", 0))
    }
}
