package com.example.pos.ui.shell

/** Actions available from a Home transaction, based only on known server data. */
internal object HomeTransactionActionPolicy {
    enum class Action { OPEN_PARTY, PRINT_BILL, SHARE_BILL, OPEN_SALES_REGISTER }

    fun actions(kind: String, saleRef: String?, hasParty: Boolean): List<Action> = buildList {
        if (hasParty) add(Action.OPEN_PARTY)
        if (kind == "sale" && !saleRef.isNullOrBlank()) {
            add(Action.PRINT_BILL)
            add(Action.SHARE_BILL)
        }
        add(Action.OPEN_SALES_REGISTER)
    }
}
