package com.example.pos.ledger

import com.example.pos.data.LocalLedgerAccountEntity

/** Validates a Worker-owned account snapshot before it can satisfy local ledger foreign keys. */
object LocalLedgerAccountSnapshotPolicy {
    fun validate(scope: String, accounts: List<LocalLedgerAccountEntity>): List<LocalLedgerAccountEntity> {
        require(scope.isNotBlank()) { "Company scope is required" }
        require(accounts.all {
            it.scope == scope && it.accountCode.isNotBlank() && it.name.isNotBlank() && it.type.isNotBlank()
        }) { "Ledger accounts must be valid and belong to the requested company" }
        require(accounts.map(LocalLedgerAccountEntity::accountCode).distinct().size == accounts.size) {
            "Ledger account codes must be unique in a company snapshot"
        }
        return accounts
    }
}
