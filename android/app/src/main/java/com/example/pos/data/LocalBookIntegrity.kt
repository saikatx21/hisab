package com.example.pos.data

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** Room creates tables and indices on a fresh install, but skips migration triggers. */
internal object LocalBookIntegrity : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        // Also repair installations originally created directly at a later version.
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS local_ledger_validate_post
               BEFORE INSERT ON local_ledger_vouchers
               WHEN NEW.total_paise NOT BETWEEN 1 AND 9007199254740991 OR NEW.line_count < 2
                 OR NOT EXISTS (
                    SELECT 1 FROM local_ledger_lines
                     WHERE scope = NEW.scope AND client_ref = NEW.client_ref
                     GROUP BY scope, client_ref
                    HAVING COUNT(*) = NEW.line_count AND SUM(debit_paise) = NEW.total_paise
                       AND SUM(credit_paise) = NEW.total_paise)
               BEGIN SELECT RAISE(ABORT, 'local journal is unbalanced'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS local_ledger_validate_amounts
               BEFORE INSERT ON local_ledger_lines
               WHEN NEW.line_number < 0 OR typeof(NEW.debit_paise) != 'integer'
                 OR typeof(NEW.credit_paise) != 'integer'
                 OR NEW.debit_paise < 0 OR NEW.credit_paise < 0
                 OR (NEW.debit_paise > 0) = (NEW.credit_paise > 0)
               BEGIN SELECT RAISE(ABORT, 'invalid local journal line'); END""",
        )
        for (table in listOf("local_ledger_lines", "local_ledger_vouchers", "local_sale_documents", "local_sale_fifo_allocations")) {
            for (operation in listOf("UPDATE", "DELETE")) {
                db.execSQL(
                    """CREATE TRIGGER IF NOT EXISTS ${table}_block_$operation BEFORE $operation ON $table
                       BEGIN SELECT RAISE(ABORT, 'posted records are immutable'); END""",
                )
            }
        }
        for (table in listOf("local_ledger_lines", "local_sale_fifo_allocations")) {
            db.execSQL(
                """CREATE TRIGGER IF NOT EXISTS ${table}_block_append BEFORE INSERT ON $table
                   WHEN EXISTS (SELECT 1 FROM local_ledger_vouchers
                     WHERE scope = NEW.scope AND client_ref = NEW.client_ref)
                   BEGIN SELECT RAISE(ABORT, 'posted records are immutable'); END""",
            )
        }
        for (operation in listOf("INSERT", "UPDATE")) {
            db.execSQL(
                """CREATE TRIGGER IF NOT EXISTS company_party_validate_$operation BEFORE $operation ON company_parties
                   WHEN typeof(NEW.opening_balance_paise) != 'integer' OR NEW.opening_balance_paise < 0
                     OR NEW.opening_balance_dir NOT IN ('none','dr','cr')
                     OR (NEW.opening_balance_paise = 0) != (NEW.opening_balance_dir = 'none')
                   BEGIN SELECT RAISE(ABORT, 'invalid party opening balance'); END""",
            )
        }
    }
}
