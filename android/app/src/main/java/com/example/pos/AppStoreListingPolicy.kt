package com.example.pos

/** Store destinations always target the public release listing, including from debug builds. */
object AppStoreListingPolicy {
    const val RELEASE_APPLICATION_ID = "com.hisab.pos"

    fun marketUri(): String = "market://details?id=$RELEASE_APPLICATION_ID"

    fun webUri(): String = "https://play.google.com/store/apps/details?id=$RELEASE_APPLICATION_ID"
}
