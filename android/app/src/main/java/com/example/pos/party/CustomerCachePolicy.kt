package com.example.pos.party

/**
 * Rules for using the in-memory customer lookup cache while offline.
 *
 * A cache is usable only for the same live login that populated it and only
 * when it contains rows. This keeps an old login's party IDs out of a new
 * session and lets the caller fall back to the network when the cache is empty.
 */
object CustomerCachePolicy {
    fun canUse(cachedSessionId: String?, currentSessionId: String?, customerCount: Int): Boolean =
        customerCount > 0 && CustomerLookupPolicy.isCurrentSession(cachedSessionId, currentSessionId)
}
