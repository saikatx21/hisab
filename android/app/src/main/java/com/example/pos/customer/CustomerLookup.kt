package com.example.pos.customer

import com.example.pos.auth.SessionAuthPolicy
import java.io.IOException

/** Deliberately excludes contact, KYC, bank, balance and other private fields. */
data class Customer(val id: Int, val code: String, val name: String) {
    init { require(id > 0 && code.isNotBlank() && name.isNotBlank()) }

    companion object {
        /** Avoid org.json's coercion of numeric strings/fractions into IDs. */
        fun fromFields(id: Any?, code: Any?, name: Any?): Customer {
            require(id is Int || id is Long)
            val numericId = id.toString().toIntOrNull()
            require(numericId != null && code is String && name is String)
            return Customer(numericId, code, name)
        }
    }
}

enum class CustomerLookupFailure {
    SIGN_IN_REQUIRED, ENTITY_REQUIRED, FORBIDDEN, UNAVAILABLE, CONNECTION,
    SERVER_ERROR, INVALID_RESPONSE, SESSION_CHANGED,
}

sealed interface CustomerLookupResult {
    data class Loaded(val customers: List<Customer>) : CustomerLookupResult {
        init { require(customers.map { it.id }.distinct().size == customers.size) }
    }
    data class Failed(val reason: CustomerLookupFailure) : CustomerLookupResult
}

fun customerLookupFailureForHttpStatus(status: Int): CustomerLookupFailure? = when (status) {
    200 -> null
    401 -> CustomerLookupFailure.SIGN_IN_REQUIRED
    403 -> CustomerLookupFailure.FORBIDDEN
    409 -> CustomerLookupFailure.ENTITY_REQUIRED
    404 -> CustomerLookupFailure.UNAVAILABLE
    in 200..299 -> CustomerLookupFailure.INVALID_RESPONSE
    else -> CustomerLookupFailure.SERVER_ERROR
}

/** In-memory handle only: never put it or its session into a Bundle or log. */
class CustomerLookupRequest internal constructor(internal val session: SessionAuthPolicy.Session?) {
    val entityName: String? get() = session?.selectedEntity?.legalName
    val lookupId: String? get() = session?.lookupId
    val scopeKey: String? get() = session?.let { selected ->
        "${selected.lookupId}:${selected.selectedEntityId ?: 0}:${selected.selectedCompanyId.orEmpty()}"
    }
}

class CustomerLookupAccess(private val currentSession: () -> SessionAuthPolicy.Session?) {
    // The server stores the selected entity on the bearer session. A token
    // snapshot alone cannot prevent a lookup racing POST /entities/{id}/select.
    private val gate = Any()

    // Capture/check never block the UI thread behind an in-flight network call.
    fun capture() = CustomerLookupRequest(currentSession())

    // Identity, not data equality: A -> B -> A and a restored/new login must not
    // revive results from a previous context, even when all its values match.
    fun isCurrent(request: CustomerLookupRequest): Boolean = request.session === currentSession()

    fun <T> withSessionChange(action: () -> T): T = synchronized(gate) { action() }

    fun load(
        request: CustomerLookupRequest,
        transport: (String) -> CustomerLookupResult,
    ): CustomerLookupResult = synchronized(gate) {
        if (!isCurrent(request)) return@synchronized CustomerLookupResult.Failed(CustomerLookupFailure.SESSION_CHANGED)
        val session = request.session
        if (session == null || session.token.isBlank()) {
            return@synchronized CustomerLookupResult.Failed(CustomerLookupFailure.SIGN_IN_REQUIRED)
        }
        if ((session.selectedEntityId ?: 0) <= 0 || session.selectedCompanyId.isNullOrBlank()) {
            return@synchronized CustomerLookupResult.Failed(CustomerLookupFailure.ENTITY_REQUIRED)
        }
        val result = try {
            transport(session.token)
        } catch (_: IOException) {
            CustomerLookupResult.Failed(CustomerLookupFailure.CONNECTION)
        }
        if (isCurrent(request)) result else CustomerLookupResult.Failed(CustomerLookupFailure.SESSION_CHANGED)
    }
}
