package com.example.pos.sync

import java.util.concurrent.CancellationException

/** Keeps cancellation control flow intact while mapping real refresh errors to operator copy. */
fun catalogRefreshFailure(error: Exception): String {
    if (error is CancellationException) throw error

    return when {
        error.message.orEmpty().contains(" 401") -> "API Authentication Failed"
        error.message.orEmpty().contains(" 403") -> "API Access Denied"
        else -> "Offline Or Server Unavailable"
    }
}
