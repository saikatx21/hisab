package com.example.pos.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.pos.ledger.LocalLedgerAccountSnapshotPolicy

/**
 * Local Room store for the till, cached company data, and the local-ledger
 * foundation. Existing sale screens still use [SaleEntity] as a sync queue;
 * they do not yet post through the local ledger.
 */

@Entity(tableName = "products")
data class ProductEntity(
    @PrimaryKey val id: String,
    val name: String,
    /** Money in integer paise, matching the API. Doubles lose fractions once
     *  you sum them, and a POS sums every line of every sale. */
    val pricePaise: Int,
    /** Integer milli-units from the server. Null for a service: no stock is
     *  different from none left. A zero here means no whole or partial stock. */
    @ColumnInfo(name = "stock") val stockMilli: Long?,
    /** "good" or "service". Drives whether stock is checked at all. */
    val kind: String = "good",
    /** HSN for a good, SAC for a service. Copied onto the bill. */
    val taxCode: String = "",
    /** GST rate in basis points (1800 = 18%). Integers, so a rate can never
     *  arrive as 0.17999999999999999. */
    val gstRateBps: Int = 0,
    /** Unit Quantity Code. "NA" for services. */
    val unit: String = "PCS",
    /** Primary unit's company-visible label; `unit` remains the GST UQC. */
    @ColumnInfo(name = "primary_unit_label", defaultValue = "''") val primaryUnitLabel: String = "",
    /** Optional secondary display unit, used with its primary-unit conversion factor. */
    @ColumnInfo(name = "secondary_unit_label", defaultValue = "''") val secondaryUnitLabel: String = "",
    @ColumnInfo(name = "secondary_unit_uqc", defaultValue = "''") val secondaryUnitUqc: String = "",
    /** Milli-primary-units per one secondary unit; integer only, no floating-point conversion. */
    @ColumnInfo(name = "secondary_to_primary_milli") val secondaryToPrimaryMilli: Long? = null,
    /** Null means follow the shop-wide setting. */
    val priceMode: String? = null,
    /** Short number typed at the counter. */
    val code: String? = null,
    /** What a scanner emits. */
    val barcode: String? = null,
    @ColumnInfo(defaultValue = "'general'") val category: String = "general",
    /** R2 object key for the tile image; null renders a coloured initial. */
    val imageKey: String? = null,
    /** Server-supplied purchase price in paise; nullable for services/legacy items. */
    @ColumnInfo(name = "purchase_price_paise") val purchasePricePaise: Long? = null,
)

@Entity(tableName = "sales")
data class SaleEntity(
    /** Device-generated UUID. Sent to the server as `client_ref`, where a
     *  unique index turns a retried upload into a no-op instead of a
     *  duplicate sale. This is the whole offline-safety story. */
    @PrimaryKey val clientRef: String,
    /** Money in integer paise, matching the API. */
    val totalPaise: Int,
    /** Line items as a JSON array string: [{"id","name","price","qty"}].
     *  Stored pre-serialized so the worker can forward it untouched. */
    val itemsJson: String,
    val soldAtMillis: Long,
    val synced: Boolean = false,
    /**
     * Set when the server rejected this sale in a way retrying can't fix
     * (4xx). The row leaves the retry loop but is NOT marked synced — marking
     * it synced would disguise a lost sale as a successful one, so real money
     * would vanish with nothing to show it. Surfaced in the UI instead.
     */
    val failed: Boolean = false,
    /**
     * cash | upi | card | bank | credit | cheque. Decides which account the sale settles
     * against server-side — credit posts to Sundry Debtors rather than Cash.
     *
     * @ColumnInfo(defaultValue) is required, not decorative: a Kotlin default is
     * not a SQL DEFAULT, and SQLite cannot ADD COLUMN ... NOT NULL without one.
     * Room compares column defaults when it validates the schema after a
     * migration, so without this annotation the entity and MIGRATION_1_2 would
     * disagree and the app would crash on upgrade.
     */
    @ColumnInfo(defaultValue = "cash") val paymentMode: String = "cash",
    /** JSON payment allocations; cheque allocations are Android Keystore encrypted at rest in the offline queue. */
    val paymentsJson: String? = null,
    /** Customer party attribution for a credit sale; captured before offline queueing. */
    val partyId: Int? = null,
    /** Optional invoice-only metadata; carried in the queue so offline retries preserve it. */
    @ColumnInfo(defaultValue = "'{}'") val documentDetailsJson: String = "{}",
)

/**
 * Tenant-scoped customer lookup cache. It contains only the fields the till is
 * allowed to see; private party details and balances never enter the device
 * cache. The server-provided company scope is part of the primary key so a
 * later login cannot read another entity's customer IDs.
 */
@Entity(
    tableName = "customers",
    primaryKeys = ["scope", "id"],
    indices = [Index(value = ["scope"])],
)
data class CustomerEntity(
    val scope: String,
    val id: Int,
    val code: String,
    val name: String,
)

/** Full, company-scoped party list cache for the Parties and Home screens. */
@Entity(
    tableName = "company_parties",
    primaryKeys = ["scope", "id"],
)
data class CachedPartyEntity(
    val scope: String,
    val id: Int,
    val code: String,
    val name: String,
    @ColumnInfo(name = "party_type") val partyType: String,
    val gstin: String?,
    val phone: String?,
    @ColumnInfo(name = "group_id") val groupId: Int?,
    @ColumnInfo(name = "last_transaction_date") val lastTransactionDate: String?,
    @ColumnInfo(name = "latitude_e7") val latitudeE7: Long? = null,
    @ColumnInfo(name = "longitude_e7") val longitudeE7: Long? = null,
    @ColumnInfo(name = "radius_m") val radiusM: Int? = null,
    @ColumnInfo(name = "capture_accuracy_m") val captureAccuracyM: Int? = null,
    @ColumnInfo(name = "opening_balance_paise", defaultValue = "0") val openingBalancePaise: Long = 0L,
    @ColumnInfo(name = "opening_balance_dir", defaultValue = "'none'") val openingBalanceDir: String = "none",
    @ColumnInfo(name = "opening_balance_as_on") val openingBalanceAsOn: String? = null,
)

/** Durable non-financial outbox for company-scoped customer geofence pin sync. */
@Entity(
    tableName = "local_party_geofence_sync_outbox",
    primaryKeys = ["scope", "party_id"],
    indices = [Index(value = ["scope", "state", "party_id"], name = "index_local_party_geofence_outbox_scope_state")],
)
data class LocalPartyGeofenceSyncOutboxEntity(
    val scope: String,
    @ColumnInfo(name = "party_id") val partyId: Int,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
    @ColumnInfo(name = "latitude_e7") val latitudeE7: Long,
    @ColumnInfo(name = "longitude_e7") val longitudeE7: Long,
    @ColumnInfo(name = "radius_m") val radiusM: Int,
    @ColumnInfo(name = "capture_accuracy_m") val captureAccuracyM: Int,
    @ColumnInfo(defaultValue = "'pending'") val state: String = "pending",
    @ColumnInfo(name = "attempt_count", defaultValue = "0") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_attempt_at_millis") val lastAttemptAtMillis: Long? = null,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "synced_at_millis") val syncedAtMillis: Long? = null,
)

/** Durable Worker retry source for cash counts, bank adjustments, and cash/bank transfers. */
@Entity(
    tableName = "local_cash_bank_operations",
    primaryKeys = ["scope", "client_ref"],
    indices = [Index(value = ["scope", "state", "created_at_millis"], name = "index_local_cash_bank_operations_scope_state_created")],
)
data class LocalCashBankOperationEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "operation_type") val operationType: String,
    @ColumnInfo(name = "bank_account_id") val bankAccountId: String? = null,
    val kind: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    @ColumnInfo(name = "txn_date") val txnDate: String,
    val reason: String,
    @ColumnInfo(name = "contra_account_code") val contraAccountCode: String? = null,
    val narration: String = "",
    @ColumnInfo(defaultValue = "'pending'") val state: String = "pending",
    @ColumnInfo(name = "attempt_count", defaultValue = "0") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    @ColumnInfo(name = "synced_at_millis") val syncedAtMillis: Long? = null,
)

/** Company-scoped, read-only response snapshot for dashboard and report screens. */
@Entity(tableName = "report_snapshots", primaryKeys = ["scope", "cache_key"])
data class ReportSnapshotEntity(
    val scope: String,
    @ColumnInfo(name = "cache_key") val cacheKey: String,
    val payload: String,
    @ColumnInfo(name = "cached_at_millis") val cachedAtMillis: Long,
)

/** Company-scoped safe /shop response retained for offline till initialization. */
@Entity(tableName = "local_shop_snapshots")
data class LocalShopSnapshotEntity(
    @PrimaryKey val scope: String,
    @ColumnInfo(name = "company_id") val companyId: String,
    @ColumnInfo(name = "settings_json") val settingsJson: String,
    @ColumnInfo(name = "captured_at_millis") val capturedAtMillis: Long,
)

/** Records whether the required Day-1 offline master snapshot is complete for this company. */
@Entity(tableName = "local_bootstrap_states")
data class LocalBootstrapStateEntity(
    @PrimaryKey val scope: String,
    val ready: Boolean,
    @ColumnInfo(name = "completed_at_millis") val completedAtMillis: Long?,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
)

/** Company-scoped chart-of-accounts rows used by local voucher foreign keys. */
@Entity(
    tableName = "local_ledger_accounts",
    primaryKeys = ["scope", "account_code"],
    indices = [Index(value = ["scope", "name"], name = "index_local_ledger_accounts_scope_name")],
)
data class LocalLedgerAccountEntity(
    val scope: String,
    @ColumnInfo(name = "account_code") val accountCode: String,
    val name: String,
    val type: String,
)

/** Company-scoped FIFO stock provenance imported from the Worker for local posting. */
@Entity(
    tableName = "local_fifo_lots",
    primaryKeys = ["scope", "lot_id"],
    indices = [Index(value = ["scope", "product_id", "received_at", "lot_id"], name = "index_local_fifo_lots_scope_product_fifo")],
)
data class LocalFifoLotEntity(
    val scope: String,
    @ColumnInfo(name = "lot_id") val lotId: Long,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "location_id") val locationId: String?,
    @ColumnInfo(name = "qty_remaining_milli") val qtyRemainingMilli: Long,
    @ColumnInfo(name = "cost_remaining_paise") val costRemainingPaise: Long,
    @ColumnInfo(name = "received_at") val receivedAt: String,
    @ColumnInfo(name = "cost_pending", defaultValue = "0") val costPending: Boolean = false,
)

/** Complete immutable sale inputs/results retained locally for registers, audit, and daily verification. */
@Entity(
    tableName = "local_product_gst_rates",
    primaryKeys = ["scope", "product_id", "effective_from"],
)
data class LocalProductGstRateEntity(
    val scope: String,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "gst_rate_bps") val gstRateBps: Int,
    @ColumnInfo(name = "effective_from") val effectiveFrom: String,
)

@Entity(
    tableName = "local_sale_documents",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "document_number"], unique = true, name = "index_local_sale_documents_scope_document_number"),
        Index(value = ["scope", "business_date", "created_at_millis"], name = "index_local_sale_documents_scope_business_date_created_at_millis"),
        Index(value = ["scope", "device_id", "device_sequence"], unique = true, name = "index_local_sale_documents_scope_device_id_device_sequence"),
    ],
)
data class LocalSaleDocumentEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "business_date") val businessDate: String,
    @ColumnInfo(name = "document_number") val documentNumber: String,
    @ColumnInfo(name = "total_paise") val totalPaise: Long,
    @ColumnInfo(name = "payment_mode") val paymentMode: String,
    @ColumnInfo(name = "party_id") val partyId: String?,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "calculation_json") val calculationJson: String,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    @ColumnInfo(name = "device_id") val deviceId: String? = null,
    @ColumnInfo(name = "device_sequence") val deviceSequence: Long? = null,
)

/** Immutable company-scoped source and calculation snapshot for a local credit note. */
@Entity(
    tableName = "local_credit_notes",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "document_number"], unique = true, name = "index_local_credit_notes_scope_document_number"),
        Index(value = ["scope", "original_sale_client_ref", "business_date"], name = "index_local_credit_notes_scope_original_sale_date"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalSaleDocumentEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "original_sale_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalCreditNoteEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "original_sale_client_ref") val originalSaleClientRef: String,
    @ColumnInfo(name = "business_date") val businessDate: String,
    @ColumnInfo(name = "document_number") val documentNumber: String,
    @ColumnInfo(name = "total_paise") val totalPaise: Long,
    @ColumnInfo(name = "refund_mode") val refundMode: String,
    @ColumnInfo(name = "tax_adjusted") val taxAdjusted: Boolean,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "calculation_json") val calculationJson: String,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Receipt-time stock source. Invoice approval and price variance are separate records. */
@Entity(tableName = "local_grns", primaryKeys = ["scope", "client_ref"])
data class LocalGrnEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "supplier_id") val supplierId: Int,
    @ColumnInfo(name = "business_date") val businessDate: String,
    @ColumnInfo(name = "document_number") val documentNumber: String,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "total_cost_paise") val totalCostPaise: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
)

@Entity(
    tableName = "local_grn_lines",
    primaryKeys = ["scope", "grn_client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "lot_id"], unique = true, name = "index_local_grn_lines_scope_lot_id"),
        Index(value = ["scope", "purchase_order_id", "purchase_order_line_no"], name = "index_local_grn_lines_scope_po"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalGrnEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "grn_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalFifoLotEntity::class,
            parentColumns = ["scope", "lot_id"],
            childColumns = ["scope", "lot_id"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalGrnLineEntity(
    val scope: String,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    @ColumnInfo(name = "unit_cost_paise") val unitCostPaise: Long,
    @ColumnInfo(name = "total_cost_paise") val totalCostPaise: Long,
    @ColumnInfo(name = "cost_source") val costSource: String,
    @ColumnInfo(name = "cost_pending") val costPending: Boolean,
    @ColumnInfo(name = "lot_id") val lotId: Long,
    @ColumnInfo(name = "purchase_order_id") val purchaseOrderId: String? = null,
    @ColumnInfo(name = "purchase_order_line_no") val purchaseOrderLineNumber: Int? = null,
    @ColumnInfo(name = "po_unit_price_paise") val poUnitPricePaise: Long? = null,
    @ColumnInfo(name = "source_document_ref") val sourceDocumentRef: String? = null,
    @ColumnInfo(name = "owner_approved", defaultValue = "0") val ownerApproved: Boolean = false,
    @ColumnInfo(name = "owner_approval_reason") val ownerApprovalReason: String? = null,
    @ColumnInfo(name = "over_receipt_approved", defaultValue = "0") val overReceiptApproved: Boolean = false,
    @ColumnInfo(name = "over_receipt_approver_user_id") val overReceiptApproverUserId: Int? = null,
    @ColumnInfo(name = "allow_pending_sale", defaultValue = "0") val allowPendingSale: Boolean = false,
)

@Entity(
    tableName = "local_grn_sync_outbox",
    primaryKeys = ["scope", "grn_client_ref"],
    indices = [Index(value = ["scope", "state", "grn_client_ref"], name = "index_local_grn_sync_outbox_scope_state")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalGrnEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "grn_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalGrnSyncOutboxEntity(
    val scope: String,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(defaultValue = "'pending'") val state: String = "pending",
    @ColumnInfo(name = "attempt_count", defaultValue = "0") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_attempt_at_millis") val lastAttemptAtMillis: Long? = null,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
    @ColumnInfo(name = "remote_grn_id") val remoteGrnId: Long? = null,
    @ColumnInfo(name = "synced_at_millis") val syncedAtMillis: Long? = null,
)

@Entity(
    tableName = "local_grn_remote_lot_mappings",
    primaryKeys = ["scope", "grn_client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "local_lot_id"], unique = true, name = "index_local_grn_remote_mapping_scope_local_lot"),
        Index(value = ["scope", "remote_lot_id"], unique = true, name = "index_local_grn_remote_mapping_scope_remote_lot"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalGrnLineEntity::class,
            parentColumns = ["scope", "grn_client_ref", "line_number"],
            childColumns = ["scope", "grn_client_ref", "line_number"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalFifoLotEntity::class,
            parentColumns = ["scope", "lot_id"],
            childColumns = ["scope", "local_lot_id"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalGrnRemoteLotMappingEntity(
    val scope: String,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "local_lot_id") val localLotId: Long,
    @ColumnInfo(name = "remote_lot_id") val remoteLotId: Long,
    @ColumnInfo(name = "product_id") val productId: String,
)

@Entity(
    tableName = "local_grn_cost_reconciliations",
    primaryKeys = ["scope", "grn_client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "source_document_ref"], name = "index_local_grn_cost_reconciliation_source"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalGrnLineEntity::class,
            parentColumns = ["scope", "grn_client_ref", "line_number"],
            childColumns = ["scope", "grn_client_ref", "line_number"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalGrnCostReconciliationEntity(
    val scope: String,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "remote_unit_cost_paise") val remoteUnitCostPaise: Long,
    @ColumnInfo(name = "remote_total_cost_paise") val remoteTotalCostPaise: Long,
    @ColumnInfo(name = "source_document_ref") val sourceDocumentRef: String?,
    @ColumnInfo(name = "estimated") val estimated: Boolean,
    @ColumnInfo(name = "owner_approved") val ownerApproved: Boolean,
    @ColumnInfo(name = "allow_pending_sale") val allowPendingSale: Boolean,
    @ColumnInfo(name = "remote_remaining_quantity_milli") val remoteRemainingQuantityMilli: Long,
    @ColumnInfo(name = "remote_remaining_cost_paise") val remoteRemainingCostPaise: Long,
    @ColumnInfo(name = "reconciled_at_millis") val reconciledAtMillis: Long,
)

@Entity(
    tableName = "local_purchase_invoices",
    primaryKeys = ["scope", "client_ref"],
    indices = [Index(value = ["scope", "remote_purchase_id"], unique = true, name = "index_local_purchase_invoice_remote_id")],
)
data class LocalPurchaseInvoiceEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "remote_purchase_id") val remotePurchaseId: Long? = null,
    @ColumnInfo(defaultValue = "'pending'") val state: String = "pending",
    @ColumnInfo(name = "supplier_id") val supplierId: Int,
    @ColumnInfo(name = "business_date") val businessDate: String,
    @ColumnInfo(name = "supplier_invoice_no") val supplierInvoiceNo: String?,
    @ColumnInfo(name = "taxable_paise") val taxablePaise: Long,
    @ColumnInfo(name = "total_paise") val totalPaise: Long? = null,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
)

@Entity(
    tableName = "local_purchase_grn_matches",
    primaryKeys = ["scope", "purchase_client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "grn_client_ref", "grn_line_number"], name = "index_local_purchase_grn_matches_source"),
        Index(value = ["scope", "remote_purchase_line_id"], unique = true, name = "index_local_purchase_grn_matches_remote_line"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalPurchaseInvoiceEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "purchase_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalGrnLineEntity::class,
            parentColumns = ["scope", "grn_client_ref", "line_number"],
            childColumns = ["scope", "grn_client_ref", "grn_line_number"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalPurchaseGrnMatchEntity(
    val scope: String,
    @ColumnInfo(name = "purchase_client_ref") val purchaseClientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "remote_purchase_line_id") val remotePurchaseLineId: Long,
    @ColumnInfo(name = "matched_start_quantity_milli", defaultValue = "0") val matchedStartQuantityMilli: Long = 0L,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(name = "grn_line_number") val grnLineNumber: Int,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "invoice_taxable_paise", defaultValue = "0") val invoiceTaxablePaise: Long = 0L,
    @ColumnInfo(name = "invoice_cgst_paise", defaultValue = "0") val invoiceCgstPaise: Long = 0L,
    @ColumnInfo(name = "invoice_sgst_paise", defaultValue = "0") val invoiceSgstPaise: Long = 0L,
    @ColumnInfo(name = "invoice_igst_paise", defaultValue = "0") val invoiceIgstPaise: Long = 0L,
    @ColumnInfo(name = "matched_quantity_milli") val matchedQuantityMilli: Long,
    @ColumnInfo(name = "matched_on_hand_quantity_milli") val matchedOnHandQuantityMilli: Long,
    @ColumnInfo(name = "provisional_cost_paise") val provisionalCostPaise: Long,
    @ColumnInfo(name = "invoice_cost_paise") val invoiceCostPaise: Long,
    @ColumnInfo(name = "inventory_variance_paise") val inventoryVariancePaise: Long,
    @ColumnInfo(name = "cogs_variance_paise") val cogsVariancePaise: Long,
)

@Entity(
    tableName = "local_purchase_debit_notes",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "remote_debit_note_no"], unique = true, name = "index_local_purchase_debit_note_remote_number"),
        Index(value = ["scope", "purchase_client_ref", "created_at_millis"], name = "index_local_purchase_debit_note_purchase"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalPurchaseInvoiceEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "purchase_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalPurchaseDebitNoteEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "state", defaultValue = "'pending'") val state: String = "pending",
    @ColumnInfo(name = "remote_debit_note_no") val remoteDebitNoteNumber: String? = null,
    @ColumnInfo(name = "remote_purchase_id") val remotePurchaseId: Long,
    @ColumnInfo(name = "purchase_client_ref") val purchaseClientRef: String,
    @ColumnInfo(name = "business_date") val businessDate: String,
    val reason: String,
    @ColumnInfo(name = "taxable_paise") val taxablePaise: Long? = null,
    @ColumnInfo(name = "cgst_paise") val cgstPaise: Long? = null,
    @ColumnInfo(name = "sgst_paise") val sgstPaise: Long? = null,
    @ColumnInfo(name = "igst_paise") val igstPaise: Long? = null,
    @ColumnInfo(name = "stock_cost_paise") val stockCostPaise: Long? = null,
    @ColumnInfo(name = "total_paise") val totalPaise: Long? = null,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
)

@Entity(
    tableName = "local_purchase_debit_note_lines",
    primaryKeys = ["scope", "client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "purchase_client_ref", "purchase_match_line_number"], name = "index_local_purchase_debit_note_line_source"),
        Index(value = ["scope", "remote_debit_note_line_id"], unique = true, name = "index_local_purchase_debit_note_line_remote_id"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalPurchaseDebitNoteEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalPurchaseGrnMatchEntity::class,
            parentColumns = ["scope", "purchase_client_ref", "line_number"],
            childColumns = ["scope", "purchase_client_ref", "purchase_match_line_number"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalPurchaseDebitNoteLineEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "remote_debit_note_line_id") val remoteDebitNoteLineId: Long,
    @ColumnInfo(name = "purchase_client_ref") val purchaseClientRef: String,
    @ColumnInfo(name = "purchase_match_line_number") val purchaseMatchLineNumber: Int,
    @ColumnInfo(name = "remote_purchase_line_id") val remotePurchaseLineId: Long,
    @ColumnInfo(name = "grn_client_ref") val grnClientRef: String,
    @ColumnInfo(name = "grn_line_number") val grnLineNumber: Int,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    @ColumnInfo(name = "taxable_paise") val taxablePaise: Long,
    @ColumnInfo(name = "cgst_paise") val cgstPaise: Long,
    @ColumnInfo(name = "sgst_paise") val sgstPaise: Long,
    @ColumnInfo(name = "igst_paise") val igstPaise: Long,
    @ColumnInfo(name = "stock_cost_paise") val stockCostPaise: Long,
    @ColumnInfo(name = "allocation_json") val allocationJson: String,
)

/** Cached company-scoped source for an approved, non-posting supplier order. */
@Entity(
    tableName = "local_purchase_orders",
    primaryKeys = ["scope", "order_id"],
    indices = [
        Index(value = ["scope", "status", "order_date", "order_id"], name = "index_local_purchase_orders_scope_status_date"),
        Index(value = ["scope", "client_ref"], unique = true, name = "index_local_purchase_orders_scope_client_ref"),
    ],
)
data class LocalPurchaseOrderEntity(
    val scope: String,
    @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "supplier_id") val supplierId: Int,
    @ColumnInfo(name = "order_date") val orderDate: String,
    @ColumnInfo(name = "document_kind") val documentKind: String,
    @ColumnInfo(name = "document_number") val documentNumber: String?,
    val status: String,
    @ColumnInfo(name = "source_json") val sourceJson: String,
    @ColumnInfo(name = "fetched_at_millis") val fetchedAtMillis: Long,
)

/** Immutable line inputs copied from a company-scoped purchase order source. */
@Entity(
    tableName = "local_purchase_order_lines",
    primaryKeys = ["scope", "order_id", "line_number"],
    indices = [Index(value = ["scope", "product_id", "order_id"], name = "index_local_purchase_order_lines_scope_product")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalPurchaseOrderEntity::class,
            parentColumns = ["scope", "order_id"],
            childColumns = ["scope", "order_id"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.CASCADE,
        ),
    ],
)
data class LocalPurchaseOrderLineEntity(
    val scope: String,
    @ColumnInfo(name = "order_id") val orderId: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "product_id") val productId: String,
    @ColumnInfo(name = "product_name") val productName: String,
    val unit: String,
    @ColumnInfo(name = "quantity_milli") val quantityMilli: Long,
    @ColumnInfo(name = "unit_price_paise") val unitPricePaise: Long,
)

/** Durable verifier outbox, separate from the legacy per-sale posting queue. */
@Entity(
    tableName = "local_sale_verification_outbox",
    primaryKeys = ["scope", "client_ref"],
    indices = [Index(value = ["scope", "business_date", "status", "created_at_millis"], name = "index_local_sale_verification_outbox_scope_business_date_status_created_at_millis")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalSaleDocumentEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalSaleVerificationOutboxEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "business_date") val businessDate: String,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    val status: String = "pending",
    @ColumnInfo(name = "attempt_count") val attemptCount: Int = 0,
    @ColumnInfo(name = "last_attempt_at_millis") val lastAttemptAtMillis: Long? = null,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String? = null,
    @ColumnInfo(name = "verified_at_millis") val verifiedAtMillis: Long? = null,
)

/** Immutable record of the FIFO cost removed by a local sale line. */
@Entity(
    tableName = "local_sale_fifo_allocations",
    primaryKeys = ["scope", "client_ref", "line_number", "allocation_number"],
    indices = [Index(value = ["scope", "lot_id"], name = "index_local_sale_fifo_allocations_scope_lot_id")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalSaleDocumentEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalFifoLotEntity::class,
            parentColumns = ["scope", "lot_id"],
            childColumns = ["scope", "lot_id"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalSaleFifoAllocationEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "allocation_number") val allocationNumber: Int,
    @ColumnInfo(name = "lot_id") val lotId: Long,
    @ColumnInfo(name = "qty_milli") val qtyMilli: Long,
    @ColumnInfo(name = "cost_paise") val costPaise: Long,
)

/** Transactional per-company/FY/series counter; increment rolls back with the sale. */
@Entity(
    tableName = "local_voucher_counters",
    primaryKeys = ["scope", "financial_year", "series"],
)
data class LocalVoucherCounterEntity(
    val scope: String,
    @ColumnInfo(name = "financial_year") val financialYear: String,
    val series: String,
    @ColumnInfo(name = "next_number") val nextNumber: Long,
    @ColumnInfo(name = "is_locked") val isLocked: Boolean = false,
)

/** Immutable header for a locally posted, double-entry voucher. */
@Entity(
    tableName = "local_ledger_vouchers",
    primaryKeys = ["scope", "client_ref"],
    indices = [Index(value = ["scope", "voucher_date"], name = "index_local_ledger_vouchers_scope_voucher_date")],
)
data class LocalLedgerVoucherEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    val type: String,
    val reference: String?,
    val narration: String,
    @ColumnInfo(name = "voucher_date") val date: String,
    @ColumnInfo(name = "total_paise") val totalPaise: Long,
    @ColumnInfo(name = "line_count") val lineCount: Int,
    @ColumnInfo(name = "posted_at_millis") val postedAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int? = null,
)

/** Immutable Other Income source data; cheque numbers are Android-Keystore ciphertext. */
@Entity(
    tableName = "local_other_income_documents",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "txn_date"], name = "index_local_other_income_documents_scope_txn_date"),
        Index(value = ["scope", "category_name", "txn_date"], name = "index_local_other_income_documents_scope_category_date"),
        Index(value = ["scope", "item_id", "txn_date"], name = "index_local_other_income_documents_scope_item_date"),
    ],
)
data class LocalOtherIncomeEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val mode: String,
    @ColumnInfo(name = "txn_date") val date: String,
    val narration: String,
    @ColumnInfo(name = "item_id") val itemId: String? = null,
    @ColumnInfo(name = "item_name") val itemName: String? = null,
    @ColumnInfo(name = "category_name") val categoryName: String? = null,
    @ColumnInfo(name = "cheque_number_enc") val encryptedChequeNumber: String? = null,
    @ColumnInfo(name = "cheque_last4") val chequeLast4: String? = null,
    @ColumnInfo(name = "cheque_date") val chequeDate: String? = null,
    @ColumnInfo(name = "cheque_bank_name") val chequeBankName: String? = null,
    @ColumnInfo(name = "posted_at_millis") val postedAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Immutable company-scoped expense source data; cheque numbers are ciphertext. */
@Entity(
    tableName = "local_expense_documents",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "txn_date"], name = "index_local_expense_documents_scope_txn_date"),
        Index(value = ["scope", "category_id", "txn_date"], name = "index_local_expense_documents_scope_category_date"),
        Index(value = ["scope", "item_id", "txn_date"], name = "index_local_expense_documents_scope_item_date"),
    ],
)
data class LocalExpenseEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "category_id") val categoryId: Long,
    @ColumnInfo(name = "category_account_code") val categoryAccountCode: String,
    @ColumnInfo(name = "category_name") val categoryName: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val mode: String,
    @ColumnInfo(name = "txn_date") val date: String,
    val narration: String,
    @ColumnInfo(name = "item_id") val itemId: String? = null,
    @ColumnInfo(name = "item_name") val itemName: String? = null,
    @ColumnInfo(name = "cheque_number_enc") val encryptedChequeNumber: String? = null,
    @ColumnInfo(name = "cheque_last4") val chequeLast4: String? = null,
    @ColumnInfo(name = "cheque_date") val chequeDate: String? = null,
    @ColumnInfo(name = "cheque_bank_name") val chequeBankName: String? = null,
    @ColumnInfo(name = "posted_at_millis") val postedAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Immutable supplier on-account payment; cheque numbers are ciphertext. */
@Entity(
    tableName = "local_supplier_advance_payments",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "party_id", "txn_date"], name = "index_local_supplier_advance_payments_scope_party_date"),
        Index(value = ["scope", "txn_date"], name = "index_local_supplier_advance_payments_scope_date"),
    ],
)
data class LocalSupplierAdvancePaymentEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "party_id") val partyId: Int,
    @ColumnInfo(name = "party_name") val partyName: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val mode: String,
    @ColumnInfo(name = "txn_date") val date: String,
    val narration: String,
    @ColumnInfo(name = "cheque_number_enc") val encryptedChequeNumber: String? = null,
    @ColumnInfo(name = "cheque_last4") val chequeLast4: String? = null,
    @ColumnInfo(name = "cheque_date") val chequeDate: String? = null,
    @ColumnInfo(name = "cheque_bank_name") val chequeBankName: String? = null,
    @ColumnInfo(name = "posted_at_millis") val postedAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Immutable payment-mode breakdown for a locally posted split supplier payment. */
@Entity(
    tableName = "local_supplier_advance_settlements",
    primaryKeys = ["scope", "payment_client_ref", "mode"],
    indices = [Index(value = ["scope", "payment_client_ref"], name = "index_local_supplier_advance_settlements_payment")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalSupplierAdvancePaymentEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "payment_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalSupplierAdvanceSettlementEntity(
    val scope: String,
    @ColumnInfo(name = "payment_client_ref") val paymentClientRef: String,
    val mode: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
)

/** Immutable customer on-account receipt with its public Payment-In number. */
@Entity(
    tableName = "local_customer_receipts",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "payment_in_no"], unique = true, name = "index_local_customer_receipts_scope_payment_in_no"),
        Index(value = ["scope", "party_id", "txn_date"], name = "index_local_customer_receipts_scope_party_date"),
        Index(value = ["scope", "txn_date"], name = "index_local_customer_receipts_scope_date"),
    ],
)
data class LocalCustomerReceiptEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "party_id") val partyId: Int,
    @ColumnInfo(name = "party_name") val partyName: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
    val mode: String,
    @ColumnInfo(name = "payment_in_no") val paymentInNo: String,
    @ColumnInfo(name = "txn_date") val date: String,
    val narration: String,
    @ColumnInfo(name = "cheque_number_enc") val encryptedChequeNumber: String? = null,
    @ColumnInfo(name = "cheque_last4") val chequeLast4: String? = null,
    @ColumnInfo(name = "cheque_date") val chequeDate: String? = null,
    @ColumnInfo(name = "cheque_bank_name") val chequeBankName: String? = null,
    @ColumnInfo(name = "posted_at_millis") val postedAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Immutable invoice allocations belonging to one posted customer receipt. */
@Entity(
    tableName = "local_customer_receipt_allocations",
    primaryKeys = ["scope", "receipt_client_ref", "document_ref"],
    indices = [
        Index(value = ["scope", "receipt_client_ref"], name = "index_local_customer_receipt_allocations_receipt"),
        Index(value = ["scope", "document_ref"], name = "index_local_customer_receipt_allocations_document"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalCustomerReceiptEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "receipt_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
        androidx.room.ForeignKey(
            entity = LocalSaleDocumentEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "document_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalCustomerReceiptAllocationEntity(
    val scope: String,
    @ColumnInfo(name = "receipt_client_ref") val receiptClientRef: String,
    @ColumnInfo(name = "document_ref") val documentRef: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
)

/** Immutable payment-mode breakdown for a locally posted split receipt. */
@Entity(
    tableName = "local_customer_receipt_settlements",
    primaryKeys = ["scope", "receipt_client_ref", "mode"],
    indices = [Index(value = ["scope", "receipt_client_ref"], name = "index_local_customer_receipt_settlements_receipt")],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalCustomerReceiptEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "receipt_client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalCustomerReceiptSettlementEntity(
    val scope: String,
    @ColumnInfo(name = "receipt_client_ref") val receiptClientRef: String,
    val mode: String,
    @ColumnInfo(name = "amount_paise") val amountPaise: Long,
)

data class LocalCustomerOpenInvoiceEntity(
    val reference: String,
    val date: String,
    val outstandingPaise: Long,
)

/** Durable idempotency source and local history for a stock adjustment. */
@Entity(
    tableName = "local_stock_adjustments",
    primaryKeys = ["scope", "client_ref"],
    indices = [
        Index(value = ["scope", "product_id", "status", "txn_date"], name = "index_local_stock_adjustments_scope_product_status_date"),
        Index(value = ["scope", "status", "created_at_millis"], name = "index_local_stock_adjustments_scope_status_created_at_millis"),
    ],
)
data class LocalStockAdjustmentEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "product_id") val productId: String,
    val reason: String,
    @ColumnInfo(name = "qty_milli") val quantityMilli: Long,
    @ColumnInfo(name = "txn_date") val date: String,
    val narration: String,
    val status: String,
    @ColumnInfo(name = "fifo_cost_paise") val fifoCostPaise: Long? = null,
    @ColumnInfo(name = "direction", defaultValue = "'out'") val direction: String = "out",
    @ColumnInfo(name = "input_cost_paise") val inputCostPaise: Long? = null,
    @ColumnInfo(name = "created_at_millis") val createdAtMillis: Long,
    @ColumnInfo(name = "actor_user_id") val actorUserId: Int,
)

/** Immutable integer-paise posting lines scoped to both voucher and account. */
@Entity(
    tableName = "local_ledger_lines",
    primaryKeys = ["scope", "client_ref", "line_number"],
    indices = [
        Index(value = ["scope", "account_code"], name = "index_local_ledger_lines_scope_account_code"),
        Index(value = ["scope", "party_id"], name = "index_local_ledger_lines_scope_party_id"),
    ],
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = LocalLedgerVoucherEntity::class,
            parentColumns = ["scope", "client_ref"],
            childColumns = ["scope", "client_ref"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
            deferred = true,
        ),
        androidx.room.ForeignKey(
            entity = LocalLedgerAccountEntity::class,
            parentColumns = ["scope", "account_code"],
            childColumns = ["scope", "account_code"],
            onUpdate = androidx.room.ForeignKey.RESTRICT,
            onDelete = androidx.room.ForeignKey.RESTRICT,
        ),
    ],
)
data class LocalLedgerLineEntity(
    val scope: String,
    @ColumnInfo(name = "client_ref") val clientRef: String,
    @ColumnInfo(name = "line_number") val lineNumber: Int,
    @ColumnInfo(name = "account_code") val accountCode: String,
    @ColumnInfo(name = "debit_paise") val debitPaise: Long,
    @ColumnInfo(name = "credit_paise") val creditPaise: Long,
    @ColumnInfo(name = "party_id") val partyId: Int? = null,
)

data class LocalLedgerReportLineEntity(
    val accountCode: String,
    val accountName: String,
    val accountType: String,
    val debitPaise: Long,
    val creditPaise: Long,
)

/** Local customer receivable movements used to keep a cached party report current offline. */
data class LocalPartyBalanceMovementEntity(
    val partyId: Int,
    val occurredAtMillis: Long,
    val amountPaise: Long,
    val direction: Int,
)

data class LocalLedgerVoucherReportLineEntity(
    val voucherRef: String,
    val voucherType: String,
    val reference: String?,
    val narration: String,
    val voucherDate: String,
    val postedAtMillis: Long,
    val totalPaise: Long,
    val accountCode: String,
    val accountName: String,
    val accountType: String,
    val debitPaise: Long,
    val creditPaise: Long,
)

@Dao
interface PosDao {

    @Query("SELECT * FROM local_shop_snapshots WHERE scope = :scope LIMIT 1")
    suspend fun localShopSnapshot(scope: String): LocalShopSnapshotEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertLocalShopSnapshot(snapshot: LocalShopSnapshotEntity)

    /** Replace cached settings and invalidate derived reports atomically for one company. */
    @androidx.room.Transaction
    suspend fun replaceLocalShopSnapshot(snapshot: LocalShopSnapshotEntity) {
        require(snapshot.scope.isNotBlank() && snapshot.companyId == snapshot.scope)
        val previous = localShopSnapshot(snapshot.scope)
        upsertLocalShopSnapshot(snapshot)
        if (previous?.settingsJson != snapshot.settingsJson) clearReportSnapshots(snapshot.scope)
    }

    @Query("DELETE FROM local_shop_snapshots WHERE scope = :scope")
    suspend fun clearLocalShopSnapshot(scope: String)

    @Query("SELECT * FROM local_bootstrap_states WHERE scope = :scope LIMIT 1")
    suspend fun localBootstrapState(scope: String): LocalBootstrapStateEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertLocalBootstrapState(state: LocalBootstrapStateEntity)

    @Query("DELETE FROM local_bootstrap_states WHERE scope = :scope")
    suspend fun clearLocalBootstrapState(scope: String)

    // --- locally posted sale source and calculation-verifier outbox --------
    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalSaleDocument(document: LocalSaleDocumentEntity)

    @Query("SELECT * FROM local_sale_documents WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localSaleDocument(scope: String, clientRef: String): LocalSaleDocumentEntity?

    @Query("SELECT * FROM local_sale_documents WHERE scope = :scope AND business_date >= :fromDate AND business_date < :toDate ORDER BY document_number")
    suspend fun localSaleDocuments(scope: String, fromDate: String, toDate: String): List<LocalSaleDocumentEntity>

    @Query("SELECT * FROM local_sale_documents WHERE scope = :scope ORDER BY business_date DESC, created_at_millis DESC LIMIT :limit")
    suspend fun recentLocalSaleDocuments(scope: String, limit: Int): List<LocalSaleDocumentEntity>

    // --- receipt-time inventory sources; invoice matching is separate ---
    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalGrn(grn: LocalGrnEntity)

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalGrnLines(lines: List<LocalGrnLineEntity>)

    @Query("SELECT * FROM local_grns WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localGrn(scope: String, clientRef: String): LocalGrnEntity?

    @Query("SELECT * FROM local_grn_lines WHERE scope = :scope AND grn_client_ref = :clientRef ORDER BY line_number")
    suspend fun localGrnLines(scope: String, clientRef: String): List<LocalGrnLineEntity>

    @Query("SELECT lot_id FROM local_grn_lines WHERE scope = :scope AND cost_pending = 1 AND allow_pending_sale = 1 AND owner_approved = 1")
    suspend fun localGrnPendingSaleOverrideLotIds(scope: String): List<Long>

    @Query("SELECT COUNT(*) FROM local_grns WHERE scope = :scope")
    suspend fun localGrnCount(scope: String): Int

    @Query("SELECT COUNT(*) FROM local_grns")
    suspend fun localGrnCountForAllCompanies(): Int

    @Query("SELECT o.* FROM local_grn_sync_outbox o JOIN local_grns g ON g.scope = o.scope AND g.client_ref = o.grn_client_ref WHERE o.scope = :scope AND o.state = 'pending' ORDER BY g.business_date, g.created_at_millis, g.client_ref")
    suspend fun pendingLocalGrnSyncOutbox(scope: String): List<LocalGrnSyncOutboxEntity>

    @Query("SELECT * FROM local_grn_sync_outbox WHERE scope = :scope AND state = 'failed' ORDER BY grn_client_ref")
    suspend fun failedLocalGrnSyncOutbox(scope: String): List<LocalGrnSyncOutboxEntity>

    @Query("SELECT * FROM local_grn_sync_outbox WHERE scope = :scope AND grn_client_ref = :clientRef LIMIT 1")
    suspend fun localGrnSyncOutbox(scope: String, clientRef: String): LocalGrnSyncOutboxEntity?

    @Query("SELECT COUNT(*) FROM local_grn_sync_outbox WHERE scope = :scope AND state != 'verified'")
    suspend fun unverifiedLocalGrnSyncCount(scope: String): Int

    @Query("UPDATE local_grn_sync_outbox SET attempt_count = attempt_count + 1, last_attempt_at_millis = :atMillis WHERE scope = :scope AND grn_client_ref = :clientRef AND state = 'pending'")
    suspend fun recordLocalGrnSyncAttempt(scope: String, clientRef: String, atMillis: Long): Int

    @Query("UPDATE local_grn_sync_outbox SET state = 'failed', last_error = :error WHERE scope = :scope AND grn_client_ref = :clientRef AND state = 'pending'")
    suspend fun failLocalGrnSync(scope: String, clientRef: String, error: String): Int

    @Query("UPDATE local_grn_sync_outbox SET state = 'pending', last_error = NULL WHERE scope = :scope AND grn_client_ref = :clientRef AND state = 'failed'")
    suspend fun retryLocalGrnSync(scope: String, clientRef: String): Int

    @Query("UPDATE local_grn_sync_outbox SET state = 'verified', remote_grn_id = :remoteGrnId, synced_at_millis = :atMillis, last_error = NULL WHERE scope = :scope AND grn_client_ref = :clientRef AND state = 'pending'")
    suspend fun verifyLocalGrnSync(scope: String, clientRef: String, remoteGrnId: Long, atMillis: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalGrnSyncOutbox(row: LocalGrnSyncOutboxEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalGrnRemoteLotMappings(rows: List<LocalGrnRemoteLotMappingEntity>)

    @Query("SELECT * FROM local_grn_remote_lot_mappings WHERE scope = :scope")
    suspend fun localGrnRemoteLotMappings(scope: String): List<LocalGrnRemoteLotMappingEntity>

    @Query("SELECT lot_id FROM local_grn_lines WHERE scope = :scope")
    suspend fun localGrnLotIds(scope: String): List<Long>

    @Query("SELECT * FROM local_purchase_invoices WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localPurchaseInvoice(scope: String, clientRef: String): LocalPurchaseInvoiceEntity?

    @Query("SELECT * FROM local_purchase_invoices WHERE scope = :scope AND supplier_id = :supplierId AND state = 'verified' ORDER BY business_date DESC, created_at_millis DESC")
    suspend fun verifiedLocalPurchaseInvoices(scope: String, supplierId: Int): List<LocalPurchaseInvoiceEntity>

    @Query("SELECT * FROM local_purchase_invoices WHERE scope = :scope AND state = 'pending' ORDER BY created_at_millis, client_ref")
    suspend fun pendingLocalPurchaseInvoices(scope: String): List<LocalPurchaseInvoiceEntity>

    @Query("SELECT COUNT(*) FROM local_purchase_invoices WHERE scope = :scope AND state = 'pending'")
    suspend fun pendingLocalPurchaseInvoiceMirrorCount(scope: String): Int

    @Query("UPDATE local_purchase_invoices SET state = 'verified', remote_purchase_id = :remotePurchaseId, total_paise = :totalPaise WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun verifyLocalPurchaseInvoice(scope: String, clientRef: String, remotePurchaseId: Long, totalPaise: Long): Int

    @Query("UPDATE local_purchase_invoices SET state = 'rejected' WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun rejectLocalPurchaseInvoice(scope: String, clientRef: String): Int

    @Query("SELECT * FROM local_purchase_grn_matches WHERE scope = :scope AND purchase_client_ref = :clientRef ORDER BY line_number")
    suspend fun localPurchaseGrnMatches(scope: String, clientRef: String): List<LocalPurchaseGrnMatchEntity>

    @Query("SELECT COALESCE(SUM(matched_quantity_milli), 0) FROM local_purchase_grn_matches WHERE scope = :scope AND grn_client_ref = :grnClientRef AND grn_line_number = :lineNumber")
    suspend fun localGrnInvoicedQuantity(scope: String, grnClientRef: String, lineNumber: Int): Long

    @Query("SELECT COALESCE(SUM(quantity_milli), 0) FROM local_purchase_debit_note_lines WHERE scope = :scope AND grn_client_ref = :grnClientRef AND grn_line_number = :lineNumber")
    suspend fun localGrnReturnedQuantity(scope: String, grnClientRef: String, lineNumber: Int): Long

    @Query("SELECT * FROM local_purchase_grn_matches WHERE scope = :scope AND grn_client_ref = :grnClientRef AND grn_line_number = :lineNumber ORDER BY purchase_client_ref, line_number")
    suspend fun localGrnInvoiceMatches(scope: String, grnClientRef: String, lineNumber: Int): List<LocalPurchaseGrnMatchEntity>

    @Query("SELECT * FROM local_grn_lines WHERE scope = :scope AND grn_client_ref = :grnClientRef AND line_number = :lineNumber LIMIT 1")
    suspend fun localGrnLine(scope: String, grnClientRef: String, lineNumber: Int): LocalGrnLineEntity?

    @Query("SELECT * FROM local_grn_remote_lot_mappings WHERE scope = :scope AND grn_client_ref = :grnClientRef AND line_number = :lineNumber LIMIT 1")
    suspend fun localGrnRemoteLotMapping(scope: String, grnClientRef: String, lineNumber: Int): LocalGrnRemoteLotMappingEntity?

    @Query("SELECT * FROM local_grn_cost_reconciliations WHERE scope = :scope AND grn_client_ref = :grnClientRef AND line_number = :lineNumber LIMIT 1")
    suspend fun localGrnCostReconciliation(scope: String, grnClientRef: String, lineNumber: Int): LocalGrnCostReconciliationEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalGrnCostReconciliation(row: LocalGrnCostReconciliationEntity)

    @Query("UPDATE local_fifo_lots SET cost_remaining_paise = :newCostPaise WHERE scope = :scope AND lot_id = :lotId AND qty_remaining_milli = :expectedQuantityMilli AND cost_remaining_paise = :expectedCostPaise AND :newCostPaise BETWEEN 0 AND 9007199254740991")
    suspend fun reconcileLocalFifoLotCost(scope: String, lotId: Long, expectedQuantityMilli: Long, expectedCostPaise: Long, newCostPaise: Long): Int

    @Query("SELECT * FROM local_fifo_lots WHERE scope = :scope AND lot_id = :lotId LIMIT 1")
    suspend fun localFifoLot(scope: String, lotId: Long): LocalFifoLotEntity?

    @Query("SELECT COALESCE(SUM(qty_milli), 0) FROM local_sale_fifo_allocations WHERE scope = :scope AND lot_id = :lotId")
    suspend fun localFifoLotSoldQuantity(scope: String, lotId: Long): Long

    @Query("SELECT EXISTS(SELECT 1 FROM local_grn_sync_outbox g WHERE g.scope = (SELECT d.scope FROM local_sale_documents d WHERE d.client_ref = :clientRef LIMIT 1) AND g.state != 'verified')")
    suspend fun saleHasUnverifiedLocalGrn(clientRef: String): Boolean

    @Query("SELECT COALESCE(SUM(cost_paise), 0) FROM local_sale_fifo_allocations WHERE scope = :scope AND lot_id = :lotId")
    suspend fun localFifoLotSoldCost(scope: String, lotId: Long): Long

    @Query("SELECT COUNT(*) FROM local_sale_documents d JOIN sales s ON s.clientRef = d.client_ref WHERE d.scope = :scope AND s.synced = 0")
    suspend fun unsyncedLocalSaleCount(scope: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseInvoice(row: LocalPurchaseInvoiceEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseGrnMatches(rows: List<LocalPurchaseGrnMatchEntity>)

    @Query("UPDATE local_fifo_lots SET cost_remaining_paise = cost_remaining_paise + :deltaPaise WHERE scope = :scope AND lot_id = :lotId AND cost_remaining_paise + :deltaPaise BETWEEN 0 AND 9007199254740991")
    suspend fun applyLocalFifoCostVariance(scope: String, lotId: Long, deltaPaise: Long): Int

    @Query("SELECT * FROM local_purchase_debit_notes WHERE scope = :scope AND state = 'pending' ORDER BY created_at_millis, client_ref")
    suspend fun pendingLocalPurchaseDebitNotes(scope: String): List<LocalPurchaseDebitNoteEntity>

    @Query("SELECT COUNT(*) FROM local_purchase_debit_notes WHERE scope = :scope AND state = 'pending'")
    suspend fun pendingLocalPurchaseDebitNoteCount(scope: String): Int

    @Query("SELECT * FROM local_purchase_debit_notes WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localPurchaseDebitNote(scope: String, clientRef: String): LocalPurchaseDebitNoteEntity?

    @Query("SELECT * FROM local_purchase_debit_notes WHERE scope = :scope AND purchase_client_ref = :purchaseClientRef AND state = 'verified' ORDER BY created_at_millis, client_ref")
    suspend fun localPurchaseDebitNotes(scope: String, purchaseClientRef: String): List<LocalPurchaseDebitNoteEntity>

    @Query("SELECT * FROM local_purchase_debit_note_lines WHERE scope = :scope AND client_ref = :clientRef ORDER BY line_number")
    suspend fun localPurchaseDebitNoteLines(scope: String, clientRef: String): List<LocalPurchaseDebitNoteLineEntity>

    @Query("SELECT COALESCE(SUM(quantity_milli), 0) FROM local_purchase_debit_note_lines WHERE scope = :scope AND remote_purchase_line_id = :remotePurchaseLineId")
    suspend fun localPurchaseReturnedQuantity(scope: String, remotePurchaseLineId: Long): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseDebitNote(row: LocalPurchaseDebitNoteEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseDebitNoteLines(rows: List<LocalPurchaseDebitNoteLineEntity>)

    @Query("UPDATE local_purchase_debit_notes SET state = 'verified', remote_debit_note_no = :remoteNumber, taxable_paise = :taxablePaise, cgst_paise = :cgstPaise, sgst_paise = :sgstPaise, igst_paise = :igstPaise, stock_cost_paise = :stockCostPaise, total_paise = :totalPaise WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun verifyLocalPurchaseDebitNote(scope: String, clientRef: String, remoteNumber: String, taxablePaise: Long, cgstPaise: Long, sgstPaise: Long, igstPaise: Long, stockCostPaise: Long, totalPaise: Long): Int

    @Query("UPDATE local_purchase_debit_notes SET state = 'rejected' WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun rejectLocalPurchaseDebitNote(scope: String, clientRef: String): Int

    @Query("UPDATE local_fifo_lots SET qty_remaining_milli = qty_remaining_milli - :quantityMilli, cost_remaining_paise = cost_remaining_paise - :costPaise WHERE scope = :scope AND lot_id = :lotId AND qty_remaining_milli = :expectedQuantityMilli AND cost_remaining_paise = :expectedCostPaise AND qty_remaining_milli >= :quantityMilli AND cost_remaining_paise >= :costPaise")
    suspend fun applyLocalPurchaseReturnToLot(scope: String, lotId: Long, expectedQuantityMilli: Long, expectedCostPaise: Long, quantityMilli: Long, costPaise: Long): Int

    @Query("SELECT COALESCE(SUM(quantity_milli), 0) FROM local_grn_lines WHERE scope = :scope AND purchase_order_id = :orderId AND purchase_order_line_no = :lineNumber")
    suspend fun localGrnReceivedQuantity(scope: String, orderId: String, lineNumber: Int): Long

    @Query("SELECT COUNT(*) FROM local_grns WHERE scope = :scope AND substr(document_number, 1, length(:prefix)) = :prefix")
    suspend fun localGrnCountForNumberPrefix(scope: String, prefix: String): Long

    @Query("SELECT COUNT(*) FROM local_purchase_order_lines l JOIN local_purchase_orders o ON o.scope = l.scope AND o.order_id = l.order_id WHERE l.scope = :scope AND o.supplier_id = :supplierId AND o.status = 'open' AND o.document_kind = 'order' AND l.product_id = :productId AND l.quantity_milli > COALESCE((SELECT SUM(g.quantity_milli) FROM local_grn_lines g WHERE g.scope = l.scope AND g.purchase_order_id = l.order_id AND g.purchase_order_line_no = l.line_number), 0)")
    suspend fun localAvailablePoLineCount(scope: String, supplierId: Int, productId: String): Int

    @Query("SELECT COALESCE(MAX(lot_id), 0) + 1 FROM local_fifo_lots WHERE scope = :scope")
    suspend fun nextLocalFifoLotId(scope: String): Long

    @Query("SELECT * FROM local_grns WHERE scope = :scope AND business_date >= :fromDate AND business_date <= :toDate ORDER BY business_date DESC, document_number DESC LIMIT :limit")
    suspend fun localGrns(scope: String, fromDate: String, toDate: String, limit: Int): List<LocalGrnEntity>

    // --- cached approved purchase order source inputs for offline GRNs -----
    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseOrder(order: LocalPurchaseOrderEntity)

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalPurchaseOrderLines(lines: List<LocalPurchaseOrderLineEntity>)

    @Query("SELECT * FROM local_purchase_orders WHERE scope = :scope AND order_id = :orderId LIMIT 1")
    suspend fun localPurchaseOrder(scope: String, orderId: String): LocalPurchaseOrderEntity?

    @Query("SELECT * FROM local_purchase_orders WHERE scope = :scope AND status = 'open' ORDER BY order_date, order_id")
    suspend fun openLocalPurchaseOrders(scope: String): List<LocalPurchaseOrderEntity>

    @Query("SELECT * FROM local_purchase_order_lines WHERE scope = :scope AND order_id = :orderId ORDER BY line_number")
    suspend fun localPurchaseOrderLines(scope: String, orderId: String): List<LocalPurchaseOrderLineEntity>

    @Query("UPDATE local_purchase_orders SET status = :status, fetched_at_millis = :fetchedAtMillis WHERE scope = :scope AND order_id = :orderId")
    suspend fun updateLocalPurchaseOrderStatus(scope: String, orderId: String, status: String, fetchedAtMillis: Long): Int

    @Query("DELETE FROM local_purchase_orders WHERE scope = :scope AND order_id = :orderId")
    suspend fun deleteLocalPurchaseOrder(scope: String, orderId: String)

    @Query("DELETE FROM local_purchase_orders WHERE scope = :scope")
    suspend fun clearLocalPurchaseOrders(scope: String)

    @Query("SELECT MAX(device_sequence) FROM local_sale_documents WHERE scope = :scope AND device_id = :deviceId")
    suspend fun lastLocalSaleDeviceSequence(scope: String, deviceId: String): Long?

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalSaleOutbox(row: LocalSaleVerificationOutboxEntity)

    @Query("SELECT * FROM local_sale_verification_outbox WHERE scope = :scope AND status = 'pending' AND business_date <= :throughDate ORDER BY business_date, created_at_millis")
    suspend fun pendingLocalSaleOutbox(scope: String, throughDate: String): List<LocalSaleVerificationOutboxEntity>

    @Query("SELECT o.* FROM local_sale_verification_outbox o INNER JOIN local_sale_documents d ON d.scope = o.scope AND d.client_ref = o.client_ref WHERE o.scope = :scope AND o.business_date = :businessDate AND o.created_at_millis <= :cutoffMillis AND d.device_id IS NOT NULL AND d.device_sequence IS NOT NULL AND o.status IN ('pending', 'verified', 'mismatch') ORDER BY d.device_sequence")
    suspend fun localSaleVerificationDay(
        scope: String,
        businessDate: String,
        cutoffMillis: Long,
    ): List<LocalSaleVerificationOutboxEntity>

    @Query("UPDATE local_sale_verification_outbox SET attempt_count = attempt_count + 1, last_attempt_at_millis = :attemptedAtMillis, last_error_code = :errorCode WHERE scope = :scope AND client_ref = :clientRef AND status = 'pending'")
    suspend fun recordLocalSaleVerificationAttempt(
        scope: String,
        clientRef: String,
        attemptedAtMillis: Long,
        errorCode: String?,
    ): Int

    @Query("UPDATE local_sale_verification_outbox SET status = :status, verified_at_millis = :verifiedAtMillis, last_error_code = :errorCode WHERE scope = :scope AND client_ref = :clientRef AND status = 'pending'")
    suspend fun finishLocalSaleVerification(
        scope: String,
        clientRef: String,
        status: String,
        verifiedAtMillis: Long?,
        errorCode: String?,
    ): Int

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalSaleFifoAllocations(rows: List<LocalSaleFifoAllocationEntity>)

    @Query("SELECT * FROM local_sale_fifo_allocations WHERE scope = :scope AND client_ref = :clientRef ORDER BY line_number, allocation_number")
    suspend fun localSaleFifoAllocations(scope: String, clientRef: String): List<LocalSaleFifoAllocationEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalCreditNote(note: LocalCreditNoteEntity)

    @Query("SELECT * FROM local_credit_notes WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localCreditNote(scope: String, clientRef: String): LocalCreditNoteEntity?

    @Query("SELECT * FROM local_credit_notes WHERE scope = :scope AND original_sale_client_ref = :saleClientRef ORDER BY business_date, created_at_millis, client_ref")
    suspend fun localCreditNotesForSale(scope: String, saleClientRef: String): List<LocalCreditNoteEntity>

    @Query("SELECT * FROM local_credit_notes WHERE scope = :scope AND business_date >= :fromDate AND business_date < :toDate ORDER BY business_date, document_number")
    suspend fun localCreditNotes(scope: String, fromDate: String, toDate: String): List<LocalCreditNoteEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalVoucherCounter(counter: LocalVoucherCounterEntity)

    @Query("SELECT next_number FROM local_voucher_counters WHERE scope = :scope AND financial_year = :financialYear AND series = :series LIMIT 1")
    suspend fun nextLocalVoucherNumber(scope: String, financialYear: String, series: String): Long?

    @Query("SELECT * FROM local_voucher_counters WHERE scope = :scope ORDER BY financial_year DESC, series")
    suspend fun localVoucherCounters(scope: String): List<LocalVoucherCounterEntity>

    @Query("SELECT * FROM local_voucher_counters WHERE scope = :scope AND financial_year = :financialYear AND series = :series LIMIT 1")
    suspend fun localVoucherCounter(scope: String, financialYear: String, series: String): LocalVoucherCounterEntity?

    @Query("UPDATE local_voucher_counters SET next_number = :nextNumber WHERE scope = :scope AND financial_year = :financialYear AND series = :series AND next_number = :expectedNumber")
    suspend fun advanceLocalVoucherCounter(
        scope: String,
        financialYear: String,
        series: String,
        expectedNumber: Long,
        nextNumber: Long,
    ): Int

    @Query("UPDATE local_voucher_counters SET is_locked = :isLocked WHERE scope = :scope AND financial_year = :financialYear AND series = :series")
    suspend fun updateLocalVoucherCounterLock(scope: String, financialYear: String, series: String, isLocked: Boolean): Int

    @Query("SELECT COUNT(*) FROM local_sale_documents WHERE scope = :scope")
    suspend fun localSaleDocumentCount(scope: String): Int

    @Query("SELECT COUNT(*) FROM local_ledger_vouchers WHERE scope = :scope AND type = :type")
    suspend fun localLedgerVoucherCountForType(scope: String, type: String): Int

    /** Refresh the server counter until local numbering starts; afterwards refresh only its lock state. */
    @androidx.room.Transaction
    suspend fun refreshLocalVoucherCounter(
        scope: String,
        financialYear: String,
        series: String,
        nextNumber: Long,
        postedType: String? = null,
        isLocked: Boolean = false,
    ): Boolean {
        require(scope.isNotBlank() && financialYear.isNotBlank() && series.isNotBlank())
        require(nextNumber > 0L) { "The server-supplied next voucher number must be positive" }
        if (postedType == null && localSaleDocumentCount(scope) > 0) return false
        val current = nextLocalVoucherNumber(scope, financialYear, series)
        if (current == null) {
            insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, financialYear, series, nextNumber, isLocked))
        } else {
            if (postedType != null && localLedgerVoucherCountForType(scope, postedType) > 0) {
                check(updateLocalVoucherCounterLock(scope, financialYear, series, isLocked) == 1) {
                    "Local voucher counter disappeared during bootstrap refresh"
                }
            } else {
                check(advanceLocalVoucherCounter(scope, financialYear, series, current, maxOf(current, nextNumber)) == 1) {
                    "Local voucher counter changed during bootstrap refresh"
                }
                check(updateLocalVoucherCounterLock(scope, financialYear, series, isLocked) == 1) {
                    "Local voucher counter disappeared during bootstrap refresh"
                }
            }
        }
        return true
    }

    /** Allocate inside the caller's sale transaction so failed sale writes leave no numbering gap. */
    @androidx.room.Transaction
    suspend fun allocateLocalVoucherNumber(scope: String, financialYear: String, series: String): Long {
        require(scope.isNotBlank() && financialYear.isNotBlank() && series.isNotBlank())
        val counter = localVoucherCounter(scope, financialYear, series)
            ?: throw IllegalStateException("Voucher counter has not been seeded by company bootstrap")
        check(!counter.isLocked) { "Financial year is locked" }
        val current = counter.nextNumber
        require(current > 0L) { "Local voucher counter is invalid" }
        val following = Math.addExact(current, 1L)
        check(advanceLocalVoucherCounter(scope, financialYear, series, current, following) == 1) {
            "Local voucher counter changed during allocation"
        }
        return current
    }

    // --- immutable local ledger -------------------------------------------
    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalLedgerAccount(account: LocalLedgerAccountEntity)

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalLedgerAccounts(accounts: List<LocalLedgerAccountEntity>)

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertMissingLocalLedgerAccounts(accounts: List<LocalLedgerAccountEntity>)

    @Query("SELECT * FROM local_ledger_accounts WHERE scope = :scope ORDER BY name, account_code")
    suspend fun localLedgerAccounts(scope: String): List<LocalLedgerAccountEntity>

    @Query("DELETE FROM local_ledger_accounts WHERE scope = :scope")
    suspend fun clearLocalLedgerAccounts(scope: String)

    @Query("UPDATE local_ledger_accounts SET name = :name, type = :type WHERE scope = :scope AND account_code = :accountCode")
    suspend fun updateLocalLedgerAccount(scope: String, accountCode: String, name: String, type: String)

    @Query("SELECT * FROM local_fifo_lots WHERE scope = :scope AND product_id = :productId AND qty_remaining_milli > 0 ORDER BY received_at, lot_id")
    suspend fun fifoLots(scope: String, productId: String): List<LocalFifoLotEntity>

    @Query("SELECT * FROM local_fifo_lots WHERE scope = :scope ORDER BY product_id, received_at, lot_id")
    suspend fun allLocalFifoLots(scope: String): List<LocalFifoLotEntity>

    @Query("UPDATE local_fifo_lots SET qty_remaining_milli = :qtyRemainingMilli, cost_remaining_paise = :costRemainingPaise WHERE scope = :scope AND lot_id = :lotId AND qty_remaining_milli = :expectedQtyMilli AND cost_remaining_paise = :expectedCostPaise")
    suspend fun updateLocalFifoLotIfUnchanged(
        scope: String,
        lotId: Long,
        expectedQtyMilli: Long,
        expectedCostPaise: Long,
        qtyRemainingMilli: Long,
        costRemainingPaise: Long,
    ): Int

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertLocalFifoLots(lots: List<LocalFifoLotEntity>)

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalFifoLot(lot: LocalFifoLotEntity)

    @Query("DELETE FROM local_fifo_lots WHERE scope = :scope")
    suspend fun clearLocalFifoLots(scope: String)

    @Query("SELECT COUNT(*) FROM local_ledger_vouchers WHERE scope = :scope")
    suspend fun localLedgerVoucherCount(scope: String): Int

    /** Never replace an inventory snapshot after a local sale could have consumed its lots. */
    @androidx.room.Transaction
    suspend fun replaceFifoLotSnapshotWhenPostingHasNotStarted(
        scope: String,
        lots: List<LocalFifoLotEntity>,
    ): Boolean {
        val snapshot = com.example.pos.ledger.LocalFifoLotSnapshotPolicy.validate(scope, lots)
        if (pendingCount() > 0 || pendingLocalStockAdjustmentCount(scope) > 0 || localLedgerVoucherCount(scope) > 0 || localGrnCount(scope) > 0) return false
        clearLocalFifoLots(scope)
        upsertLocalFifoLots(snapshot)
        return true
    }

    /** Replace bootstrap chart rows before posting; preserve the account snapshot once local books exist. */
    @androidx.room.Transaction
    suspend fun replaceLocalLedgerAccountsWhenPostingHasNotStarted(
        scope: String,
        accounts: List<LocalLedgerAccountEntity>,
    ): Boolean {
        val snapshot = LocalLedgerAccountSnapshotPolicy.validate(scope, accounts)
        if (pendingCount() > 0 || pendingLocalStockAdjustmentCount(scope) > 0 || localLedgerVoucherCount(scope) > 0 || localGrnCount(scope) > 0) return false
        clearLocalLedgerAccounts(scope)
        insertLocalLedgerAccounts(snapshot)
        return true
    }

    /** Merge the server chart without deleting accounts referenced by immutable local vouchers. */
    @androidx.room.Transaction
    suspend fun mergeLocalLedgerAccounts(scope: String, accounts: List<LocalLedgerAccountEntity>) {
        val snapshot = LocalLedgerAccountSnapshotPolicy.validate(scope, accounts)
        insertMissingLocalLedgerAccounts(snapshot)
        snapshot.forEach { account ->
            updateLocalLedgerAccount(scope, account.accountCode, account.name, account.type)
        }
    }

    @Query("SELECT * FROM local_ledger_vouchers WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localLedgerVoucher(scope: String, clientRef: String): LocalLedgerVoucherEntity?

    @Query("SELECT * FROM local_ledger_vouchers WHERE scope = :scope AND type = :type ORDER BY voucher_date DESC, posted_at_millis DESC, client_ref DESC LIMIT :limit")
    suspend fun recentLocalLedgerVouchers(scope: String, type: String, limit: Int): List<LocalLedgerVoucherEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalOtherIncome(document: LocalOtherIncomeEntity)

    @Query("SELECT * FROM local_other_income_documents WHERE scope = :scope AND (:fromDate IS NULL OR txn_date >= :fromDate) AND (:toDate IS NULL OR txn_date <= :toDate) ORDER BY txn_date DESC, posted_at_millis DESC, client_ref DESC LIMIT :limit OFFSET :offset")
    suspend fun localOtherIncomeDocuments(
        scope: String,
        fromDate: String? = null,
        toDate: String? = null,
        limit: Int = 100,
        offset: Int = 0,
    ): List<LocalOtherIncomeEntity>

    @Query("SELECT * FROM local_other_income_documents WHERE scope = :scope AND txn_date >= :fromDate AND txn_date <= :toDate ORDER BY txn_date, client_ref")
    suspend fun localOtherIncomeSourcesForReport(scope: String, fromDate: String, toDate: String): List<LocalOtherIncomeEntity>

    @Query("SELECT * FROM local_other_income_documents WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localOtherIncomeDocument(scope: String, clientRef: String): LocalOtherIncomeEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalExpense(document: LocalExpenseEntity)

    @Query("SELECT * FROM local_expense_documents WHERE scope = :scope AND category_id = :categoryId ORDER BY txn_date DESC, posted_at_millis DESC, client_ref DESC LIMIT :limit")
    suspend fun localExpenseDocuments(scope: String, categoryId: Long, limit: Int = 100): List<LocalExpenseEntity>

    @Query("SELECT * FROM local_expense_documents WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localExpenseDocument(scope: String, clientRef: String): LocalExpenseEntity?

    @Query("SELECT * FROM local_expense_documents WHERE scope = :scope AND txn_date >= :fromDate AND txn_date <= :toDate ORDER BY txn_date, client_ref")
    suspend fun localExpenseSourcesForReport(scope: String, fromDate: String, toDate: String): List<LocalExpenseEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalSupplierAdvancePayment(document: LocalSupplierAdvancePaymentEntity)

    @Query("SELECT * FROM local_supplier_advance_payments WHERE scope = :scope AND party_id = :partyId ORDER BY txn_date DESC, posted_at_millis DESC, client_ref DESC LIMIT :limit")
    suspend fun localSupplierAdvancePayments(scope: String, partyId: Int, limit: Int = 100): List<LocalSupplierAdvancePaymentEntity>

    @Query("SELECT * FROM local_supplier_advance_payments WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localSupplierAdvancePayment(scope: String, clientRef: String): LocalSupplierAdvancePaymentEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalSupplierAdvanceSettlements(settlements: List<LocalSupplierAdvanceSettlementEntity>)

    @Query("SELECT * FROM local_supplier_advance_settlements WHERE scope = :scope AND payment_client_ref = :paymentClientRef ORDER BY mode")
    suspend fun localSupplierAdvanceSettlements(scope: String, paymentClientRef: String): List<LocalSupplierAdvanceSettlementEntity>

    @Query("SELECT * FROM local_supplier_advance_settlements WHERE scope = :scope AND payment_client_ref IN (:paymentClientRefs) ORDER BY payment_client_ref, mode")
    suspend fun localSupplierAdvanceSettlementsForPayments(scope: String, paymentClientRefs: List<String>): List<LocalSupplierAdvanceSettlementEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalCustomerReceipt(document: LocalCustomerReceiptEntity)

    @Query("SELECT * FROM local_customer_receipts WHERE scope = :scope AND party_id = :partyId ORDER BY txn_date DESC, posted_at_millis DESC, client_ref DESC LIMIT :limit")
    suspend fun localCustomerReceipts(scope: String, partyId: Int, limit: Int = 100): List<LocalCustomerReceiptEntity>

    @Query("""SELECT CAST(s.party_id AS INTEGER) AS partyId, s.created_at_millis AS occurredAtMillis,
               s.total_paise AS amountPaise, 1 AS direction
        FROM local_sale_documents s
        WHERE s.scope = :scope AND s.payment_mode = 'credit' AND s.party_id IS NOT NULL
          AND CAST(s.party_id AS INTEGER) > 0
        UNION ALL
        SELECT CAST(s.party_id AS INTEGER) AS partyId, n.created_at_millis AS occurredAtMillis,
               n.total_paise AS amountPaise, -1 AS direction
        FROM local_credit_notes n
        INNER JOIN local_sale_documents s ON s.scope = n.scope AND s.client_ref = n.original_sale_client_ref
        WHERE n.scope = :scope AND s.payment_mode = 'credit' AND s.party_id IS NOT NULL
          AND CAST(s.party_id AS INTEGER) > 0
        UNION ALL
        SELECT r.party_id AS partyId, r.posted_at_millis AS occurredAtMillis,
               SUM(a.amount_paise) AS amountPaise, -1 AS direction
        FROM local_customer_receipts r
        INNER JOIN local_customer_receipt_allocations a
          ON a.scope = r.scope AND a.receipt_client_ref = r.client_ref
        WHERE r.scope = :scope
        GROUP BY r.scope, r.client_ref, r.party_id, r.posted_at_millis""")
    suspend fun localPartyBalanceMovements(scope: String): List<LocalPartyBalanceMovementEntity>

    @Query("SELECT * FROM local_customer_receipts WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localCustomerReceipt(scope: String, clientRef: String): LocalCustomerReceiptEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalCustomerReceiptAllocations(allocations: List<LocalCustomerReceiptAllocationEntity>)

    @Query("SELECT * FROM local_customer_receipt_allocations WHERE scope = :scope AND receipt_client_ref = :receiptClientRef ORDER BY document_ref")
    suspend fun localCustomerReceiptAllocations(scope: String, receiptClientRef: String): List<LocalCustomerReceiptAllocationEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalCustomerReceiptSettlements(settlements: List<LocalCustomerReceiptSettlementEntity>)

    @Query("SELECT * FROM local_customer_receipt_settlements WHERE scope = :scope AND receipt_client_ref = :receiptClientRef ORDER BY mode")
    suspend fun localCustomerReceiptSettlements(scope: String, receiptClientRef: String): List<LocalCustomerReceiptSettlementEntity>

    @Query("SELECT * FROM local_customer_receipt_settlements WHERE scope = :scope AND receipt_client_ref IN (:receiptClientRefs) ORDER BY receipt_client_ref, mode")
    suspend fun localCustomerReceiptSettlementsForReceipts(scope: String, receiptClientRefs: List<String>): List<LocalCustomerReceiptSettlementEntity>

    @Query("""SELECT d.client_ref AS reference, d.business_date AS date,
        d.total_paise
          - COALESCE((SELECT SUM(a.amount_paise) FROM local_customer_receipt_allocations a
              JOIN local_customer_receipts r ON r.scope = a.scope AND r.client_ref = a.receipt_client_ref
              WHERE a.scope = d.scope AND a.document_ref = d.client_ref AND r.txn_date <= :asOfDate), 0)
          - COALESCE((SELECT SUM(c.total_paise) FROM local_credit_notes c
              WHERE c.scope = d.scope AND c.original_sale_client_ref = d.client_ref
                AND c.refund_mode = 'credit' AND c.business_date <= :asOfDate), 0)
          AS outstandingPaise
        FROM local_sale_documents d
        WHERE d.scope = :scope AND d.party_id = :partyId
          AND d.payment_mode = 'credit' AND d.business_date <= :asOfDate
          AND d.total_paise
            - COALESCE((SELECT SUM(a.amount_paise) FROM local_customer_receipt_allocations a
                JOIN local_customer_receipts r ON r.scope = a.scope AND r.client_ref = a.receipt_client_ref
                WHERE a.scope = d.scope AND a.document_ref = d.client_ref AND r.txn_date <= :asOfDate), 0)
            - COALESCE((SELECT SUM(c.total_paise) FROM local_credit_notes c
                WHERE c.scope = d.scope AND c.original_sale_client_ref = d.client_ref
                  AND c.refund_mode = 'credit' AND c.business_date <= :asOfDate), 0) > 0
        ORDER BY d.business_date, d.document_number""")
    suspend fun localCustomerOpenInvoices(scope: String, partyId: String, asOfDate: String): List<LocalCustomerOpenInvoiceEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalStockAdjustment(document: LocalStockAdjustmentEntity)

    @Query("SELECT * FROM local_stock_adjustments WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localStockAdjustment(scope: String, clientRef: String): LocalStockAdjustmentEntity?

    @Query("SELECT COUNT(*) FROM local_stock_adjustments WHERE scope = :scope AND status = 'pending'")
    suspend fun pendingLocalStockAdjustmentCount(scope: String): Int

    @Query("SELECT COUNT(*) FROM local_stock_adjustments WHERE status = 'pending'")
    suspend fun pendingLocalStockAdjustmentCountForAllCompanies(): Int

    @Query("SELECT * FROM local_stock_adjustments WHERE scope = :scope AND product_id = :productId AND status = 'pending' ORDER BY created_at_millis, client_ref LIMIT 1")
    suspend fun pendingLocalStockAdjustment(scope: String, productId: String): LocalStockAdjustmentEntity?

    @Query("SELECT * FROM local_stock_adjustments WHERE scope = :scope AND product_id = :productId AND status = 'posted' ORDER BY txn_date DESC, created_at_millis DESC, client_ref DESC LIMIT :limit")
    suspend fun localStockAdjustments(scope: String, productId: String, limit: Int = 100): List<LocalStockAdjustmentEntity>

    @Query("UPDATE local_stock_adjustments SET status = 'posted', fifo_cost_paise = CASE WHEN :direction = 'out' THEN :costPaise ELSE NULL END WHERE scope = :scope AND client_ref = :clientRef AND direction = :direction AND status = 'pending' AND fifo_cost_paise IS NULL")
    suspend fun markLocalStockAdjustmentPosted(scope: String, clientRef: String, direction: String, costPaise: Long): Int

    @Query("SELECT * FROM local_ledger_lines WHERE scope = :scope AND client_ref = :clientRef ORDER BY line_number")
    suspend fun localLedgerLines(scope: String, clientRef: String): List<LocalLedgerLineEntity>

    @Query("""SELECT l.account_code AS accountCode, a.name AS accountName, a.type AS accountType,
        l.debit_paise AS debitPaise, l.credit_paise AS creditPaise
        FROM local_ledger_lines l
        INNER JOIN local_ledger_vouchers v ON v.scope = l.scope AND v.client_ref = l.client_ref
        INNER JOIN local_ledger_accounts a ON a.scope = l.scope AND a.account_code = l.account_code
        WHERE l.scope = :scope AND (:fromDate IS NULL OR v.voucher_date >= :fromDate)
          AND v.voucher_date <= :throughDate
        ORDER BY l.account_code, v.voucher_date, v.posted_at_millis, v.client_ref, l.line_number""")
    suspend fun localLedgerReportLines(
        scope: String,
        fromDate: String?,
        throughDate: String,
    ): List<LocalLedgerReportLineEntity>

    @Query("""SELECT v.client_ref AS voucherRef, v.type AS voucherType, v.reference, v.narration,
        v.voucher_date AS voucherDate, v.posted_at_millis AS postedAtMillis, v.total_paise AS totalPaise,
        l.account_code AS accountCode, a.name AS accountName, a.type AS accountType,
        l.debit_paise AS debitPaise, l.credit_paise AS creditPaise
        FROM local_ledger_lines l
        INNER JOIN local_ledger_vouchers v ON v.scope = l.scope AND v.client_ref = l.client_ref
        INNER JOIN local_ledger_accounts a ON a.scope = l.scope AND a.account_code = l.account_code
        WHERE l.scope = :scope AND (:fromDate IS NULL OR v.voucher_date >= :fromDate)
          AND v.voucher_date <= :throughDate
        ORDER BY v.voucher_date, v.posted_at_millis, v.client_ref, l.line_number""")
    suspend fun localLedgerVoucherReportLines(
        scope: String,
        fromDate: String?,
        throughDate: String,
    ): List<LocalLedgerVoucherReportLineEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalLedgerLines(lines: List<LocalLedgerLineEntity>)

    @Insert(onConflict = androidx.room.OnConflictStrategy.ABORT)
    suspend fun insertLocalLedgerVoucherRecord(voucher: LocalLedgerVoucherEntity)

    @androidx.room.Transaction
    suspend fun insertLocalLedgerVoucher(voucher: LocalLedgerVoucherEntity) {
        insertLocalLedgerVoucherRecord(voucher)
        clearReportSnapshots(voucher.scope)
    }

    // --- catalog -----------------------------------------------------------
    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun insertLocalProductGstRates(rates: List<LocalProductGstRateEntity>)

    @Query("SELECT * FROM local_product_gst_rates WHERE scope = :scope ORDER BY product_id, effective_from")
    suspend fun localProductGstRates(scope: String): List<LocalProductGstRateEntity>

    @androidx.room.Transaction
    suspend fun mergeLocalProductGstRates(scope: String, rates: List<LocalProductGstRateEntity>) {
        require(rates.all { it.scope == scope && it.productId.isNotBlank() && it.gstRateBps >= 0 })
        require(rates.map { it.productId to it.effectiveFrom }.distinct().size == rates.size) {
            "GST rate snapshot contains duplicate effective dates"
        }
        insertLocalProductGstRates(rates)
        val saved = localProductGstRates(scope).associateBy { it.productId to it.effectiveFrom }
        check(rates.all { saved[it.productId to it.effectiveFrom] == it }) {
            "GST rate history conflicts with an immutable cached rate"
        }
    }

    @Query("SELECT * FROM products ORDER BY name")
    suspend fun products(): List<ProductEntity>

    @Query("SELECT * FROM products WHERE id = :id LIMIT 1")
    suspend fun product(id: String): ProductEntity?

    // --- customer lookup cache ---------------------------------------------
    @Query("SELECT * FROM customers WHERE scope = :scope ORDER BY name, id")
    suspend fun customers(scope: String): List<CustomerEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertCustomers(customers: List<CustomerEntity>)

    @Query("DELETE FROM customers WHERE scope = :scope")
    suspend fun clearCustomers(scope: String)

    @Query("SELECT * FROM company_parties WHERE scope = :scope ORDER BY name, id")
    suspend fun companyParties(scope: String): List<CachedPartyEntity>

    @Query("SELECT * FROM company_parties WHERE scope = :scope AND id = :partyId LIMIT 1")
    suspend fun companyParty(scope: String, partyId: Int): CachedPartyEntity?

    @Query("""
        UPDATE company_parties
           SET latitude_e7 = :latitudeE7,
               longitude_e7 = :longitudeE7,
               radius_m = :radiusM,
               capture_accuracy_m = :captureAccuracyM
         WHERE scope = :scope AND id = :partyId AND party_type = 'customer'
    """)
    suspend fun updateCachedPartyGeofencePin(
        scope: String,
        partyId: Int,
        latitudeE7: Long,
        longitudeE7: Long,
        radiusM: Int,
        captureAccuracyM: Int,
    ): Int

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertLocalPartyGeofenceSyncOutbox(row: LocalPartyGeofenceSyncOutboxEntity)

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun enqueueLocalCashBankOperation(row: LocalCashBankOperationEntity): Long

    @Query("SELECT * FROM local_cash_bank_operations WHERE scope = :scope AND state = 'pending' ORDER BY created_at_millis, client_ref")
    suspend fun pendingLocalCashBankOperations(scope: String): List<LocalCashBankOperationEntity>

    @Query("SELECT * FROM local_cash_bank_operations WHERE scope = :scope AND client_ref = :clientRef LIMIT 1")
    suspend fun localCashBankOperation(scope: String, clientRef: String): LocalCashBankOperationEntity?

    @Query("UPDATE local_cash_bank_operations SET attempt_count = attempt_count + 1, last_error = NULL WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun startLocalCashBankOperationAttempt(scope: String, clientRef: String): Int

    @Query("UPDATE local_cash_bank_operations SET state = 'synced', last_error = NULL, synced_at_millis = :syncedAtMillis WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun markLocalCashBankOperationSynced(scope: String, clientRef: String, syncedAtMillis: Long): Int

    @Query("UPDATE local_cash_bank_operations SET state = 'rejected', last_error = :error WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun rejectLocalCashBankOperation(scope: String, clientRef: String, error: String): Int

    @Query("UPDATE local_cash_bank_operations SET last_error = :error WHERE scope = :scope AND client_ref = :clientRef AND state = 'pending'")
    suspend fun recordLocalCashBankOperationError(scope: String, clientRef: String, error: String): Int

    @androidx.room.Transaction
    suspend fun savePartyGeofencePin(
        scope: String,
        partyId: Int,
        latitudeE7: Long,
        longitudeE7: Long,
        radiusM: Int,
        captureAccuracyM: Int,
        actorUserId: Int,
    ): Int {
        val updated = updateCachedPartyGeofencePin(
            scope, partyId, latitudeE7, longitudeE7, radiusM, captureAccuracyM,
        )
        if (updated == 1) {
            upsertLocalPartyGeofenceSyncOutbox(
                LocalPartyGeofenceSyncOutboxEntity(
                    scope, partyId, actorUserId, latitudeE7, longitudeE7, radiusM, captureAccuracyM,
                ),
            )
        }
        return updated
    }

    @Query("SELECT * FROM local_party_geofence_sync_outbox WHERE scope = :scope AND state = 'pending' ORDER BY party_id")
    suspend fun pendingLocalPartyGeofenceSyncOutbox(scope: String): List<LocalPartyGeofenceSyncOutboxEntity>

    @Query("UPDATE local_party_geofence_sync_outbox SET attempt_count = attempt_count + 1, last_attempt_at_millis = :atMillis, last_error = NULL WHERE scope = :scope AND party_id = :partyId AND state = 'pending'")
    suspend fun recordLocalPartyGeofenceSyncAttempt(scope: String, partyId: Int, atMillis: Long): Int

    @Query("UPDATE local_party_geofence_sync_outbox SET last_error = :error WHERE scope = :scope AND party_id = :partyId AND state = 'pending'")
    suspend fun recordLocalPartyGeofenceSyncError(scope: String, partyId: Int, error: String): Int

    @Query("UPDATE local_party_geofence_sync_outbox SET state = 'synced', synced_at_millis = :atMillis, last_error = NULL WHERE scope = :scope AND party_id = :partyId AND actor_user_id = :actorUserId AND latitude_e7 = :latitudeE7 AND longitude_e7 = :longitudeE7 AND radius_m = :radiusM AND capture_accuracy_m = :captureAccuracyM AND state = 'pending'")
    suspend fun verifyLocalPartyGeofenceSync(
        scope: String,
        partyId: Int,
        actorUserId: Int,
        latitudeE7: Long,
        longitudeE7: Long,
        radiusM: Int,
        captureAccuracyM: Int,
        atMillis: Long,
    ): Int

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertCompanyParties(parties: List<CachedPartyEntity>)

    @Query("DELETE FROM company_parties WHERE scope = :scope")
    suspend fun clearCompanyParties(scope: String)

    @Query("SELECT * FROM report_snapshots WHERE scope = :scope AND cache_key = :cacheKey LIMIT 1")
    suspend fun reportSnapshot(scope: String, cacheKey: String): ReportSnapshotEntity?

    @Query("DELETE FROM report_snapshots WHERE scope = :scope AND cache_key = :cacheKey")
    suspend fun deleteReportSnapshot(scope: String, cacheKey: String)

    @Query("SELECT * FROM report_snapshots WHERE scope = :scope AND cache_key LIKE '/reports/%' ORDER BY cached_at_millis DESC LIMIT 12")
    suspend fun recentReportSnapshots(scope: String): List<ReportSnapshotEntity>

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertReportSnapshot(snapshot: ReportSnapshotEntity)

    @Query("DELETE FROM report_snapshots WHERE scope = :scope AND cache_key NOT IN (SELECT cache_key FROM report_snapshots WHERE scope = :scope ORDER BY cached_at_millis DESC LIMIT 40)")
    suspend fun trimReportSnapshots(scope: String)

    @Query("DELETE FROM report_snapshots WHERE scope = :scope")
    suspend fun clearReportSnapshots(scope: String)

    @androidx.room.Transaction
    suspend fun replaceCompanyParties(
        scope: String,
        parties: List<CachedPartyEntity>,
        preserveGeofencePins: Boolean = true,
    ) {
        val rows = if (preserveGeofencePins) {
            val existing = companyParties(scope).associateBy(CachedPartyEntity::id)
            parties.map { party ->
                val old = existing[party.id]
                party.copy(
                    latitudeE7 = old?.latitudeE7 ?: party.latitudeE7,
                    longitudeE7 = old?.longitudeE7 ?: party.longitudeE7,
                    radiusM = old?.radiusM ?: party.radiusM,
                    captureAccuracyM = old?.captureAccuracyM ?: party.captureAccuracyM,
                )
            }
        } else parties
        clearCompanyParties(scope)
        upsertCompanyParties(rows)
        clearReportSnapshots(scope)
    }

    /** Replace one entity's minimal customer projection atomically. */
    @androidx.room.Transaction
    suspend fun replaceCustomerCache(scope: String, customers: List<CustomerEntity>) {
        clearCustomers(scope)
        upsertCustomers(customers)
        clearReportSnapshots(scope)
    }

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun upsertProducts(products: List<ProductEntity>)

    @Query("UPDATE products SET imageKey = :imageKey WHERE id = :id")
    suspend fun setProductImageKey(id: String, imageKey: String)

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    /**
     * Replace the whole cached catalog in one transaction.
     *
     * An upsert alone would never remove anything, so an item deactivated on the
     * server would stay sellable on this device forever — the tile would keep
     * working offline and every sale of it would be rejected at sync. Replacing
     * wholesale is also simpler than diffing, and the catalog is small.
     *
     * @Transaction matters: without it a crash between the delete and the insert
     * would leave the till with an empty catalog and no way to sell anything
     * until the network came back.
     */
    @androidx.room.Transaction
    suspend fun replaceCatalog(products: List<ProductEntity>) {
        clearProducts()
        upsertProducts(products)
    }

    /** A server snapshot must not overwrite stock decrements for queued or locally posted sales. */
    @androidx.room.Transaction
    suspend fun replaceCatalogWhenSalesQueueIsClear(scope: String, products: List<ProductEntity>): Boolean {
        if (scope.isBlank()) return false
        return replaceCatalogWhenLocalSalesAreClear(scope, products)
    }

    /** Also guards the legacy unscoped catalog path after a company session ends. */
    @androidx.room.Transaction
    suspend fun replaceCatalogWhenLocalSalesAreClear(scope: String?, products: List<ProductEntity>): Boolean {
        val localVoucherCount = if (scope.isNullOrBlank()) {
            localLedgerVoucherCountForAllCompanies()
        } else {
            localLedgerVoucherCountForCatalogRefresh(scope)
        }
        val pendingAdjustmentCount = if (scope.isNullOrBlank()) {
            pendingLocalStockAdjustmentCountForAllCompanies()
        } else {
            pendingLocalStockAdjustmentCount(scope)
        }
        val grnCount = if (scope.isNullOrBlank()) localGrnCountForAllCompanies() else localGrnCount(scope)
        if (!CatalogScopePolicy.canReplaceCatalogSnapshot(pendingCount(), localVoucherCount) || pendingAdjustmentCount > 0 || grnCount > 0) return false
        replaceCatalog(products)
        if (!scope.isNullOrBlank()) clearReportSnapshots(scope)
        return true
    }

    @Query("SELECT COUNT(*) FROM local_ledger_vouchers WHERE scope = :scope")
    suspend fun localLedgerVoucherCountForCatalogRefresh(scope: String): Int

    @Query("SELECT COUNT(*) FROM local_ledger_vouchers")
    suspend fun localLedgerVoucherCountForAllCompanies(): Int

    /**
     * Local stock decrement so an offline device stops selling air.
     *
     * `stock IS NOT NULL` leaves services alone: their stock is null by design,
     * and MAX(0, NULL - n) would write a 0, which every stock check reads as
     * "out of stock" — a service would become unsellable after being sold once.
     */
    @Query("UPDATE products SET stock = MAX(0, stock - :qtyMilli) WHERE id = :id AND stock IS NOT NULL")
    suspend fun decrementStock(id: String, qtyMilli: Long)

    /** Local sale projection update; zero rows means missing/unknown/insufficient cached stock. */
    @Query("UPDATE products SET stock = stock - :qtyMilli WHERE id = :id AND stock IS NOT NULL AND stock >= :qtyMilli")
    suspend fun decrementStockIfAvailable(id: String, qtyMilli: Long): Int

    /** Restore stock for a locally returned item without overflowing the supported integer quantity. */
    @Query("UPDATE products SET stock = stock + :qtyMilli WHERE id = :id AND stock IS NOT NULL AND stock <= 9007199254740991 - :qtyMilli")
    suspend fun incrementStockIfAvailable(id: String, qtyMilli: Long): Int

    // No per-term lookup queries here on purpose. A catalog is hundreds of rows,
    // the till already holds all of them in memory to draw the tiles, and
    // `findItem` in ui/Totals.kt searches that list — synchronously, with no
    // coroutine hop between a keystroke and a result, and unit-tested without a
    // database. A DAO round trip per keypress would be slower and harder to test.

    // --- offline queue -----------------------------------------------------
    @Insert
    suspend fun queueSale(sale: SaleEntity)

    /** Sales still worth sending. Excludes ones the server permanently refused. */
    @Query("SELECT * FROM sales WHERE synced = 0 AND failed = 0 ORDER BY soldAtMillis")
    suspend fun pendingSales(): List<SaleEntity>

    @Query("SELECT COUNT(*) FROM sales WHERE synced = 0 AND failed = 0")
    suspend fun pendingCount(): Int

    /** Sales the server refused. These need a human to look at them. */
    @Query("SELECT COUNT(*) FROM sales WHERE failed = 1")
    suspend fun failedCount(): Int

    @Query("SELECT * FROM sales WHERE failed = 1 ORDER BY soldAtMillis")
    suspend fun failedSales(): List<SaleEntity>

    @Query("UPDATE sales SET synced = 1 WHERE clientRef = :ref")
    suspend fun markSynced(ref: String)

    @Query("UPDATE sales SET failed = 1 WHERE clientRef = :ref")
    suspend fun markFailed(ref: String)

    /** Put failed sales back in the queue, e.g. after fixing a bad token. */
    @Query("UPDATE sales SET failed = 0 WHERE failed = 1")
    suspend fun retryFailed()
}

/**
 * Schema version 2: `products` gained GST, entry-code and image columns, and
 * `priceCents` became `pricePaise`.
 *
 * A real migration is written even though no APK has shipped yet. The cost is
 * twenty lines; the cost of getting it wrong is a crash loop on a till that
 * holds unsynced sales, and by then the only fix in the field would be
 * uninstalling — which destroys the record of money already taken.
 *
 * NEVER use fallbackToDestructiveMigration() here. It drops tables, and `sales`
 * is the only place an offline sale exists until it reaches the server.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // `products` is only a cache of the server catalog, so it can be rebuilt
        // from scratch — the next successful fetch refills it, and until then the
        // till shows an empty catalog rather than wrong prices. Recreating is
        // safer than a column-by-column rename on a table whose old rows carry a
        // now-ambiguous money unit.
        db.execSQL("DROP TABLE IF EXISTS products")
        // NO SQL DEFAULT clauses here, deliberately.
        //
        // A Kotlin default (`val kind: String = "good"`) is not a SQL DEFAULT, and
        // Room compares column defaults when it validates the schema after a
        // migration. A DEFAULT here that no @ColumnInfo(defaultValue) declares
        // would fail that check and crash the app on upgrade. They would also
        // never be used: Room always supplies every column on insert.
        db.execSQL(
            """CREATE TABLE products (
                 id TEXT NOT NULL PRIMARY KEY,
                 name TEXT NOT NULL,
                 pricePaise INTEGER NOT NULL,
                 stock INTEGER,
                 kind TEXT NOT NULL,
                 taxCode TEXT NOT NULL,
                 gstRateBps INTEGER NOT NULL,
                 unit TEXT NOT NULL,
                 priceMode TEXT,
                 code TEXT,
                 barcode TEXT,
                 imageKey TEXT
               )"""
        )
        // `sales` is migrated by copying, never dropped outright: every unsynced
        // row in it is money that exists nowhere else yet.
        //
        // Copy-and-rename rather than ALTER TABLE ... RENAME COLUMN, which needs
        // SQLite 3.25+ (Android 11 / API 30) while minSdk here is 24. Branching on
        // the version would mean one path that runs on modern phones and one that
        // only runs on old ones and so never gets exercised — on the code that
        // moves unsynced sales. One path that works everywhere is worth more than
        // the three statements it costs.
        //
        // "cents" and "paise" were both already 1/100 of the currency unit, so
        // this renames a column; it does not convert any value.
        //
        // Only `paymentMode` carries a SQL DEFAULT, because only it declares
        // @ColumnInfo(defaultValue). Room compares defaults when validating the
        // schema after a migration, so a DEFAULT here that the entity does not
        // declare would crash the app on upgrade.
        db.execSQL(
            """CREATE TABLE sales_new (
                 clientRef TEXT NOT NULL PRIMARY KEY,
                 totalPaise INTEGER NOT NULL,
                 itemsJson TEXT NOT NULL,
                 soldAtMillis INTEGER NOT NULL,
                 synced INTEGER NOT NULL,
                 failed INTEGER NOT NULL,
                 paymentMode TEXT NOT NULL DEFAULT 'cash'
               )"""
        )
        db.execSQL(
            """INSERT INTO sales_new
                 (clientRef, totalPaise, itemsJson, soldAtMillis, synced, failed, paymentMode)
               SELECT clientRef, totalCents, itemsJson, soldAtMillis, synced, failed, 'cash'
                 FROM sales"""
        )
        db.execSQL("DROP TABLE sales")
        db.execSQL("ALTER TABLE sales_new RENAME TO sales")
    }
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sales ADD COLUMN paymentsJson TEXT")
    }
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Nullable so every existing cash/UPI/card/credit queue row remains valid.
        // The selected customer is immutable once a sale is queued and is sent
        // from this row during retry, never reconstructed from Activity state.
        db.execSQL("ALTER TABLE sales ADD COLUMN partyId INTEGER")
    }
}

/** Schema version 5 adds the tenant-scoped, minimal customer lookup cache. */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE customers (
                 scope TEXT NOT NULL,
                 id INTEGER NOT NULL,
                 code TEXT NOT NULL,
                 name TEXT NOT NULL,
                 PRIMARY KEY (scope, id)
               )"""
        )
        db.execSQL("CREATE INDEX index_customers_scope ON customers (scope)")
    }
}

/** Schema version 6 stores the server's three-decimal stock quantity in milli-units. */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // Products are a replaceable cache. Convert whole quantities to milli-units;
        // NULL remains NULL for non-stock services and unknown quantities.
        db.execSQL("UPDATE products SET stock = stock * 1000 WHERE stock IS NOT NULL")
        db.execSQL("ALTER TABLE products ADD COLUMN category TEXT NOT NULL DEFAULT 'general'")
    }
}

/** Schema version 7 caches the server's purchase price for offline item cards. */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        // The catalogue is a cache; old rows keep a null price until refreshed.
        db.execSQL("ALTER TABLE products ADD COLUMN purchase_price_paise INTEGER")
    }
}

/** Schema version 8 adds a tenant-scoped party-list cache; it contains no balances. */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE company_parties (
                 scope TEXT NOT NULL,
                 id INTEGER NOT NULL,
                 code TEXT NOT NULL,
                 name TEXT NOT NULL,
                 party_type TEXT NOT NULL,
                 gstin TEXT,
                 phone TEXT,
                 group_id INTEGER,
                 last_transaction_date TEXT,
                 PRIMARY KEY (scope, id)
               )"""
        )
    }
}

/** Schema version 9 adds a bounded company-scoped cache for read-only reports. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE report_snapshots (
                 scope TEXT NOT NULL,
                 cache_key TEXT NOT NULL,
                 payload TEXT NOT NULL,
                 cached_at_millis INTEGER NOT NULL,
                 PRIMARY KEY (scope, cache_key)
               )"""
        )
    }
}

/** Schema version 10 retains optional invoice metadata on queued offline sales. */
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE sales ADD COLUMN documentDetailsJson TEXT NOT NULL DEFAULT '{}' ")
    }
}

/** Schema version 11 caches company-scoped party geofences for offline sale lookup. */
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE company_parties ADD COLUMN latitude_e7 INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN longitude_e7 INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN radius_m INTEGER")
        db.execSQL("ALTER TABLE company_parties ADD COLUMN capture_accuracy_m INTEGER")
    }
}

/** Schema version 12 adds the immutable, company-scoped local journal. */
val MIGRATION_11_12 = object : Migration(11, 12) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_ledger_accounts (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 account_code TEXT NOT NULL CHECK(length(trim(account_code)) > 0),
                 name TEXT NOT NULL CHECK(length(trim(name)) > 0),
                 type TEXT NOT NULL CHECK(length(trim(type)) > 0),
                 PRIMARY KEY (scope, account_code)
               )"""
        )
        db.execSQL("CREATE INDEX index_local_ledger_accounts_scope_name ON local_ledger_accounts (scope, name)")
        db.execSQL(
            """CREATE TABLE local_ledger_vouchers (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) > 0),
                 type TEXT NOT NULL CHECK(length(trim(type)) > 0),
                 reference TEXT,
                 narration TEXT NOT NULL,
                 voucher_date TEXT NOT NULL CHECK(length(trim(voucher_date)) > 0),
                 total_paise INTEGER NOT NULL CHECK(total_paise > 0),
                 line_count INTEGER NOT NULL CHECK(line_count > 0),
                 posted_at_millis INTEGER NOT NULL,
                 PRIMARY KEY (scope, client_ref)
               )"""
        )
        db.execSQL("CREATE INDEX index_local_ledger_vouchers_scope_voucher_date ON local_ledger_vouchers (scope, voucher_date)")
        db.execSQL(
            """CREATE TABLE local_ledger_lines (
                 scope TEXT NOT NULL,
                 client_ref TEXT NOT NULL,
                 line_number INTEGER NOT NULL CHECK(line_number >= 0),
                 account_code TEXT NOT NULL CHECK(length(trim(account_code)) > 0),
                 debit_paise INTEGER NOT NULL CHECK(debit_paise >= 0),
                 credit_paise INTEGER NOT NULL CHECK(credit_paise >= 0),
                 CHECK(debit_paise > 0 OR credit_paise > 0),
                 PRIMARY KEY (scope, client_ref, line_number),
                 FOREIGN KEY (scope, client_ref) REFERENCES local_ledger_vouchers (scope, client_ref)
                   ON UPDATE RESTRICT ON DELETE RESTRICT DEFERRABLE INITIALLY DEFERRED,
                 FOREIGN KEY (scope, account_code) REFERENCES local_ledger_accounts (scope, account_code)
                   ON UPDATE RESTRICT ON DELETE RESTRICT
               )"""
        )
        db.execSQL("CREATE INDEX index_local_ledger_lines_scope_account_code ON local_ledger_lines (scope, account_code)")
        db.execSQL(
            """CREATE TRIGGER local_ledger_voucher_balance_check BEFORE INSERT ON local_ledger_vouchers
               BEGIN
                 SELECT CASE WHEN (SELECT COUNT(*) FROM local_ledger_lines
                   WHERE scope = NEW.scope AND client_ref = NEW.client_ref) != NEW.line_count
                   THEN RAISE(ABORT, 'local journal line count mismatch') END;
                 SELECT CASE WHEN
                   COALESCE((SELECT SUM(debit_paise) FROM local_ledger_lines
                     WHERE scope = NEW.scope AND client_ref = NEW.client_ref), 0) != NEW.total_paise
                   OR COALESCE((SELECT SUM(credit_paise) FROM local_ledger_lines
                     WHERE scope = NEW.scope AND client_ref = NEW.client_ref), 0) != NEW.total_paise
                   THEN RAISE(ABORT, 'local journal is unbalanced') END;
               END"""
        )
        db.execSQL(
            """CREATE TRIGGER local_ledger_line_no_append_after_post
               BEFORE INSERT ON local_ledger_lines
               WHEN EXISTS (SELECT 1 FROM local_ledger_vouchers
                 WHERE scope = NEW.scope AND client_ref = NEW.client_ref)
               BEGIN SELECT RAISE(ABORT, 'posted local journal lines are immutable'); END"""
        )
        db.execSQL(
            """CREATE TRIGGER local_ledger_voucher_no_update BEFORE UPDATE ON local_ledger_vouchers
               BEGIN SELECT RAISE(ABORT, 'posted local journals are immutable'); END"""
        )
        db.execSQL(
            """CREATE TRIGGER local_ledger_voucher_no_delete BEFORE DELETE ON local_ledger_vouchers
               BEGIN SELECT RAISE(ABORT, 'posted local journals are immutable'); END"""
        )
        db.execSQL(
            """CREATE TRIGGER local_ledger_line_no_update BEFORE UPDATE ON local_ledger_lines
               BEGIN SELECT RAISE(ABORT, 'posted local journal lines are immutable'); END"""
        )
        db.execSQL(
            """CREATE TRIGGER local_ledger_line_no_delete BEFORE DELETE ON local_ledger_lines
               BEGIN SELECT RAISE(ABORT, 'posted local journal lines are immutable'); END"""
        )
    }
}

/** Schema version 13 caches costed FIFO lot provenance for offline sales/returns. */
val MIGRATION_12_13 = object : Migration(12, 13) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_fifo_lots (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 lot_id INTEGER NOT NULL CHECK(lot_id != 0),
                 product_id TEXT NOT NULL CHECK(length(trim(product_id)) > 0),
                 location_id TEXT,
                 qty_remaining_milli INTEGER NOT NULL CHECK(qty_remaining_milli >= 0),
                 cost_remaining_paise INTEGER NOT NULL CHECK(cost_remaining_paise >= 0),
                 received_at TEXT NOT NULL CHECK(length(trim(received_at)) > 0),
                 PRIMARY KEY (scope, lot_id)
               )""",
        )
        db.execSQL("CREATE INDEX index_local_fifo_lots_scope_product_fifo ON local_fifo_lots (scope, product_id, received_at, lot_id)")
    }
}

/** Schema version 14 persists the safe company settings needed to start the till offline. */
val MIGRATION_13_14 = object : Migration(13, 14) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_shop_snapshots (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 company_id TEXT NOT NULL CHECK(company_id = scope),
                 settings_json TEXT NOT NULL CHECK(length(settings_json) BETWEEN 2 AND 65536),
                 captured_at_millis INTEGER NOT NULL CHECK(captured_at_millis > 0),
                 PRIMARY KEY (scope)
               )""",
        )
    }
}

/** Schema version 15 stores immutable local sale inputs, FIFO provenance, and a separate verifier outbox. */
val MIGRATION_14_15 = object : Migration(14, 15) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_sale_documents (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) > 0),
                 business_date TEXT NOT NULL CHECK(length(business_date) = 10),
                 document_number TEXT NOT NULL CHECK(length(trim(document_number)) > 0),
                 total_paise INTEGER NOT NULL CHECK(total_paise > 0),
                 payment_mode TEXT NOT NULL CHECK(payment_mode IN ('cash','bank','card','upi','credit','cheque','split')),
                 party_id TEXT,
                 source_json TEXT NOT NULL CHECK(length(source_json) BETWEEN 2 AND 1048576),
                 calculation_json TEXT NOT NULL CHECK(length(calculation_json) BETWEEN 2 AND 1048576),
                 created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
                 PRIMARY KEY (scope, client_ref)
               )""",
        )
        db.execSQL("CREATE UNIQUE INDEX index_local_sale_documents_scope_document_number ON local_sale_documents (scope, document_number)")
        db.execSQL("CREATE INDEX index_local_sale_documents_scope_business_date_created_at_millis ON local_sale_documents (scope, business_date, created_at_millis)")
        db.execSQL(
            """CREATE TABLE local_sale_verification_outbox (
                 scope TEXT NOT NULL,
                 client_ref TEXT NOT NULL,
                 business_date TEXT NOT NULL CHECK(length(business_date) = 10),
                 created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
                 status TEXT NOT NULL CHECK(status IN ('pending','verified','mismatch')),
                 attempt_count INTEGER NOT NULL CHECK(attempt_count >= 0),
                 last_attempt_at_millis INTEGER,
                 last_error_code TEXT,
                 verified_at_millis INTEGER,
                 PRIMARY KEY (scope, client_ref),
                 FOREIGN KEY (scope, client_ref) REFERENCES local_sale_documents (scope, client_ref)
                   ON UPDATE RESTRICT ON DELETE RESTRICT
               )""",
        )
        db.execSQL("CREATE INDEX index_local_sale_verification_outbox_scope_business_date_status_created_at_millis ON local_sale_verification_outbox (scope, business_date, status, created_at_millis)")
        db.execSQL(
            """CREATE TABLE local_sale_fifo_allocations (
                 scope TEXT NOT NULL,
                 client_ref TEXT NOT NULL,
                 line_number INTEGER NOT NULL CHECK(line_number >= 0),
                 allocation_number INTEGER NOT NULL CHECK(allocation_number >= 0),
                 lot_id INTEGER NOT NULL,
                 qty_milli INTEGER NOT NULL CHECK(qty_milli > 0),
                 cost_paise INTEGER NOT NULL CHECK(cost_paise >= 0),
                 PRIMARY KEY (scope, client_ref, line_number, allocation_number),
                 FOREIGN KEY (scope, client_ref) REFERENCES local_sale_documents (scope, client_ref)
                   ON UPDATE RESTRICT ON DELETE RESTRICT,
                 FOREIGN KEY (scope, lot_id) REFERENCES local_fifo_lots (scope, lot_id)
                   ON UPDATE RESTRICT ON DELETE RESTRICT
               )""",
        )
        db.execSQL("CREATE INDEX index_local_sale_fifo_allocations_scope_lot_id ON local_sale_fifo_allocations (scope, lot_id)")
        db.execSQL(
            """CREATE TABLE local_voucher_counters (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 financial_year TEXT NOT NULL CHECK(length(trim(financial_year)) > 0),
                 series TEXT NOT NULL CHECK(length(trim(series)) > 0),
                 next_number INTEGER NOT NULL CHECK(next_number > 0),
                 PRIMARY KEY (scope, financial_year, series)
               )""",
        )
        db.execSQL(
            """CREATE TRIGGER local_sale_document_no_update BEFORE UPDATE ON local_sale_documents
               BEGIN SELECT RAISE(ABORT, 'posted local sale documents are immutable'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER local_sale_document_no_delete BEFORE DELETE ON local_sale_documents
               BEGIN SELECT RAISE(ABORT, 'posted local sale documents are immutable'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER local_sale_fifo_no_append_after_post
               BEFORE INSERT ON local_sale_fifo_allocations
               WHEN EXISTS (SELECT 1 FROM local_ledger_vouchers
                 WHERE scope = NEW.scope AND client_ref = NEW.client_ref)
               BEGIN SELECT RAISE(ABORT, 'posted sale FIFO allocations are immutable'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER local_sale_fifo_no_update BEFORE UPDATE ON local_sale_fifo_allocations
               BEGIN SELECT RAISE(ABORT, 'posted sale FIFO allocations are immutable'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER local_sale_fifo_no_delete BEFORE DELETE ON local_sale_fifo_allocations
               BEGIN SELECT RAISE(ABORT, 'posted sale FIFO allocations are immutable'); END""",
        )
    }
}

/** Schema version 16 records whether a complete company master snapshot is available offline. */
val MIGRATION_15_16 = object : Migration(15, 16) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_bootstrap_states (
                 scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                 ready INTEGER NOT NULL CHECK(ready IN (0, 1)),
                 completed_at_millis INTEGER,
                 last_error TEXT,
                 PRIMARY KEY (scope),
                 CHECK((ready = 1 AND completed_at_millis IS NOT NULL AND last_error IS NULL)
                    OR (ready = 0 AND completed_at_millis IS NULL))
               )""",
        )
    }
}

/** Schema version 17 caches the existing party opening-balance inputs for offline statements. */
val MIGRATION_16_17 = object : Migration(16, 17) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "ALTER TABLE company_parties ADD COLUMN opening_balance_paise INTEGER NOT NULL DEFAULT 0 CHECK(opening_balance_paise >= 0)",
        )
        db.execSQL(
            "ALTER TABLE company_parties ADD COLUMN opening_balance_dir TEXT NOT NULL DEFAULT 'none' CHECK(opening_balance_dir IN ('dr','cr','none'))",
        )
        db.execSQL("ALTER TABLE company_parties ADD COLUMN opening_balance_as_on TEXT")
        db.execSQL(
            """CREATE TRIGGER company_party_opening_balance_insert_valid
               BEFORE INSERT ON company_parties
               WHEN (NEW.opening_balance_paise = 0 AND NEW.opening_balance_dir != 'none')
                 OR (NEW.opening_balance_paise > 0 AND NEW.opening_balance_dir = 'none')
               BEGIN SELECT RAISE(ABORT, 'invalid party opening balance'); END""",
        )
        db.execSQL(
            """CREATE TRIGGER company_party_opening_balance_update_valid
               BEFORE UPDATE OF opening_balance_paise, opening_balance_dir ON company_parties
               WHEN (NEW.opening_balance_paise = 0 AND NEW.opening_balance_dir != 'none')
                 OR (NEW.opening_balance_paise > 0 AND NEW.opening_balance_dir = 'none')
               BEGIN SELECT RAISE(ABORT, 'invalid party opening balance'); END""",
        )
    }
}

/**
 * v15 upgrades carry a three-state CHECK that Room's fresh schema did not generate.
 * Quarantine their unverifiable rows as mismatches before the original migration.
 * The error code distinguishes these from a calculation mismatch.
 */
val COMPATIBLE_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """UPDATE local_sale_verification_outbox
                  SET status = 'mismatch', last_error_code = 'unsequenced_legacy'
                WHERE status = 'pending' AND EXISTS (
                    SELECT 1 FROM sqlite_master WHERE type = 'table'
                      AND name = 'local_sale_verification_outbox'
                      AND instr(sql, 'CHECK(status IN') > 0
                )""",
        )
        MIGRATION_17_18.migrate(db)
    }
}

/** Schema version 18 records the enrolled writer and monotonic sequence for local sale verification. */
val MIGRATION_17_18 = object : Migration(17, 18) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_sale_documents ADD COLUMN device_id TEXT")
        db.execSQL("ALTER TABLE local_sale_documents ADD COLUMN device_sequence INTEGER")
        db.execSQL(
            "CREATE UNIQUE INDEX index_local_sale_documents_scope_device_id_device_sequence ON local_sale_documents (scope, device_id, device_sequence)",
        )
        db.execSQL(
            "UPDATE local_sale_verification_outbox SET status = 'unsequenced_legacy', last_error_code = 'unsequenced_legacy' WHERE status = 'pending'",
        )
    }
}

/** Schema version 19 stores company-scoped effective product GST rates for offline invoice dates. */
val MIGRATION_18_19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE local_product_gst_rates (
                scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
                product_id TEXT NOT NULL CHECK(length(trim(product_id)) > 0),
                gst_rate_bps INTEGER NOT NULL CHECK(gst_rate_bps >= 0),
                effective_from TEXT NOT NULL CHECK(length(effective_from) = 10),
                PRIMARY KEY (scope, product_id, effective_from)
            )""",
        )
    }
}

/** Schema version 20 records local voucher actors and cached FY lock state. */
val MIGRATION_19_20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_ledger_vouchers ADD COLUMN actor_user_id INTEGER")
        db.execSQL("ALTER TABLE local_voucher_counters ADD COLUMN is_locked INTEGER NOT NULL DEFAULT 0")
    }
}

/** Schema version 21 stores full Other Income source snapshots beside local ledger entries. */
val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_other_income_documents (
            scope TEXT NOT NULL,
            client_ref TEXT NOT NULL,
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'cheque')),
            txn_date TEXT NOT NULL,
            narration TEXT NOT NULL,
            item_id TEXT,
            item_name TEXT,
            category_name TEXT,
            cheque_number_enc TEXT,
            cheque_last4 TEXT,
            cheque_date TEXT,
            cheque_bank_name TEXT,
            posted_at_millis INTEGER NOT NULL,
            actor_user_id INTEGER NOT NULL,
            PRIMARY KEY(scope, client_ref),
            CHECK((item_id IS NULL AND item_name IS NULL) OR (item_id IS NOT NULL AND item_name IS NOT NULL)),
            CHECK((mode = 'cheque' AND cheque_number_enc IS NOT NULL AND cheque_last4 IS NOT NULL AND cheque_date IS NOT NULL AND cheque_bank_name IS NOT NULL)
               OR (mode != 'cheque' AND cheque_number_enc IS NULL AND cheque_last4 IS NULL AND cheque_date IS NULL AND cheque_bank_name IS NULL))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_other_income_documents_scope_txn_date ON local_other_income_documents(scope, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_other_income_documents_scope_category_date ON local_other_income_documents(scope, category_name, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_other_income_documents_scope_item_date ON local_other_income_documents(scope, item_id, txn_date)")
    }
}

/** Schema version 22 stores local Expense source snapshots beside immutable ledger entries. */
val MIGRATION_21_22 = object : Migration(21, 22) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_expense_documents (
            scope TEXT NOT NULL,
            client_ref TEXT NOT NULL,
            category_id INTEGER NOT NULL CHECK(category_id > 0),
            category_account_code TEXT NOT NULL CHECK(length(category_account_code) > 0),
            category_name TEXT NOT NULL CHECK(length(category_name) > 0),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'cheque')),
            txn_date TEXT NOT NULL,
            narration TEXT NOT NULL,
            item_id TEXT,
            item_name TEXT,
            cheque_number_enc TEXT,
            cheque_last4 TEXT,
            cheque_date TEXT,
            cheque_bank_name TEXT,
            posted_at_millis INTEGER NOT NULL,
            actor_user_id INTEGER NOT NULL,
            PRIMARY KEY(scope, client_ref),
            CHECK((item_id IS NULL AND item_name IS NULL) OR (item_id IS NOT NULL AND item_name IS NOT NULL)),
            CHECK((mode = 'cheque' AND cheque_number_enc IS NOT NULL AND cheque_last4 IS NOT NULL AND cheque_date IS NOT NULL AND cheque_bank_name IS NOT NULL)
               OR (mode != 'cheque' AND cheque_number_enc IS NULL AND cheque_last4 IS NULL AND cheque_date IS NULL AND cheque_bank_name IS NULL))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_expense_documents_scope_txn_date ON local_expense_documents(scope, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_expense_documents_scope_category_date ON local_expense_documents(scope, category_id, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_expense_documents_scope_item_date ON local_expense_documents(scope, item_id, txn_date)")
    }
}

/** Schema version 23 stores immutable company-scoped supplier advance source snapshots. */
val MIGRATION_22_23 = object : Migration(22, 23) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_supplier_advance_payments (
            scope TEXT NOT NULL,
            client_ref TEXT NOT NULL,
            party_id INTEGER NOT NULL CHECK(party_id > 0),
            party_name TEXT NOT NULL CHECK(length(party_name) > 0),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'upi', 'card', 'cheque')),
            txn_date TEXT NOT NULL,
            narration TEXT NOT NULL,
            cheque_number_enc TEXT,
            cheque_last4 TEXT,
            cheque_date TEXT,
            cheque_bank_name TEXT,
            posted_at_millis INTEGER NOT NULL,
            actor_user_id INTEGER NOT NULL,
            PRIMARY KEY(scope, client_ref),
            CHECK((mode = 'cheque' AND cheque_number_enc IS NOT NULL AND cheque_last4 IS NOT NULL AND cheque_date IS NOT NULL AND cheque_bank_name IS NOT NULL)
               OR (mode != 'cheque' AND cheque_number_enc IS NULL AND cheque_last4 IS NULL AND cheque_date IS NULL AND cheque_bank_name IS NULL))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_supplier_advance_payments_scope_party_date ON local_supplier_advance_payments(scope, party_id, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_supplier_advance_payments_scope_date ON local_supplier_advance_payments(scope, txn_date)")
    }
}

/** Schema version 24 stores immutable customer on-account receipt sources. */
val MIGRATION_23_24 = object : Migration(23, 24) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_customer_receipts (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) BETWEEN 1 AND 128),
            party_id INTEGER NOT NULL CHECK(party_id > 0),
            party_name TEXT NOT NULL CHECK(length(trim(party_name)) BETWEEN 1 AND 255),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'upi', 'card', 'cheque')),
            payment_in_no TEXT NOT NULL CHECK(length(trim(payment_in_no)) BETWEEN 1 AND 16),
            txn_date TEXT NOT NULL CHECK(length(txn_date) = 10),
            narration TEXT NOT NULL CHECK(length(narration) <= 500),
            cheque_number_enc TEXT,
            cheque_last4 TEXT,
            cheque_date TEXT,
            cheque_bank_name TEXT,
            posted_at_millis INTEGER NOT NULL CHECK(posted_at_millis > 0),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            PRIMARY KEY(scope, client_ref),
            CHECK((mode = 'cheque' AND cheque_number_enc IS NOT NULL AND cheque_last4 IS NOT NULL AND cheque_date IS NOT NULL AND cheque_bank_name IS NOT NULL)
               OR (mode != 'cheque' AND cheque_number_enc IS NULL AND cheque_last4 IS NULL AND cheque_date IS NULL AND cheque_bank_name IS NULL))
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_customer_receipts_scope_payment_in_no ON local_customer_receipts(scope, payment_in_no)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_customer_receipts_scope_party_date ON local_customer_receipts(scope, party_id, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_customer_receipts_scope_date ON local_customer_receipts(scope, txn_date)")
    }
}

/** Schema version 25 stores durable company-scoped local stock-out sources and history. */
val MIGRATION_24_25 = object : Migration(24, 25) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_stock_adjustments (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) BETWEEN 1 AND 128),
            product_id TEXT NOT NULL CHECK(length(trim(product_id)) BETWEEN 1 AND 128),
            reason TEXT NOT NULL CHECK(reason IN ('recount_down', 'shrinkage')),
            qty_milli INTEGER NOT NULL CHECK(qty_milli BETWEEN 1 AND 100000000),
            txn_date TEXT NOT NULL CHECK(length(txn_date) = 10),
            narration TEXT NOT NULL CHECK(length(narration) <= 500),
            status TEXT NOT NULL CHECK(status IN ('pending', 'posted')),
            fifo_cost_paise INTEGER,
            created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            PRIMARY KEY(scope, client_ref),
            CHECK((status = 'pending' AND fifo_cost_paise IS NULL)
               OR (status = 'posted' AND fifo_cost_paise IS NOT NULL AND fifo_cost_paise > 0))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_stock_adjustments_scope_product_status_date ON local_stock_adjustments(scope, product_id, status, txn_date)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_stock_adjustments_scope_status_created_at_millis ON local_stock_adjustments(scope, status, created_at_millis)")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_stock_adjustments_no_update_posted BEFORE UPDATE ON local_stock_adjustments WHEN OLD.status = 'posted' BEGIN SELECT RAISE(ABORT, 'posted stock adjustment source is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_stock_adjustments_no_delete_posted BEFORE DELETE ON local_stock_adjustments WHEN OLD.status = 'posted' BEGIN SELECT RAISE(ABORT, 'posted stock adjustment source is immutable'); END")
    }
}

/** Schema version 26 stores immutable company-scoped local credit-note sources. */
val MIGRATION_25_26 = object : Migration(25, 26) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_credit_notes (
            scope TEXT NOT NULL CHECK(length(trim(scope)) BETWEEN 1 AND 128),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) BETWEEN 1 AND 128),
            original_sale_client_ref TEXT NOT NULL CHECK(length(trim(original_sale_client_ref)) BETWEEN 1 AND 128),
            business_date TEXT NOT NULL CHECK(length(business_date) = 10),
            document_number TEXT NOT NULL CHECK(length(trim(document_number)) BETWEEN 1 AND 128),
            total_paise INTEGER NOT NULL CHECK(total_paise > 0),
            refund_mode TEXT NOT NULL CHECK(refund_mode IN ('cash', 'bank', 'card', 'upi', 'cheque', 'credit')),
            tax_adjusted INTEGER NOT NULL CHECK(tax_adjusted IN (0, 1)),
            source_json TEXT NOT NULL CHECK(length(trim(source_json)) > 1),
            calculation_json TEXT NOT NULL CHECK(length(trim(calculation_json)) > 1),
            created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            PRIMARY KEY(scope, client_ref),
            FOREIGN KEY(scope, original_sale_client_ref)
                REFERENCES local_sale_documents(scope, client_ref) ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_credit_notes_scope_document_number ON local_credit_notes(scope, document_number)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_credit_notes_scope_original_sale_date ON local_credit_notes(scope, original_sale_client_ref, business_date)")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_credit_notes_no_update BEFORE UPDATE ON local_credit_notes BEGIN SELECT RAISE(ABORT, 'posted credit note source is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_credit_notes_no_delete BEFORE DELETE ON local_credit_notes BEGIN SELECT RAISE(ABORT, 'posted credit note source is immutable'); END")
    }
}

/** Schema version 27 stores immutable scoped allocations for local receipts. */
val MIGRATION_26_27 = object : Migration(26, 27) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_customer_receipt_allocations (
            scope TEXT NOT NULL CHECK(length(trim(scope)) BETWEEN 1 AND 128),
            receipt_client_ref TEXT NOT NULL CHECK(length(trim(receipt_client_ref)) BETWEEN 1 AND 128),
            document_ref TEXT NOT NULL CHECK(length(trim(document_ref)) BETWEEN 1 AND 128),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            PRIMARY KEY(scope, receipt_client_ref, document_ref),
            FOREIGN KEY(scope, receipt_client_ref)
                REFERENCES local_customer_receipts(scope, client_ref) ON UPDATE RESTRICT ON DELETE RESTRICT,
            FOREIGN KEY(scope, document_ref)
                REFERENCES local_sale_documents(scope, client_ref) ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_customer_receipt_allocations_receipt ON local_customer_receipt_allocations(scope, receipt_client_ref)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_customer_receipt_allocations_document ON local_customer_receipt_allocations(scope, document_ref)")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_customer_receipt_allocations_no_update BEFORE UPDATE ON local_customer_receipt_allocations BEGIN SELECT RAISE(ABORT, 'posted receipt allocation is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_customer_receipt_allocations_no_delete BEFORE DELETE ON local_customer_receipt_allocations BEGIN SELECT RAISE(ABORT, 'posted receipt allocation is immutable'); END")
    }
}

/** Schema version 28 adds source direction and total input cost for stock-in adjustments. */
val MIGRATION_27_28 = object : Migration(27, 28) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_stock_adjustments ADD COLUMN direction TEXT NOT NULL DEFAULT 'out'")
        db.execSQL("ALTER TABLE local_stock_adjustments ADD COLUMN input_cost_paise INTEGER")
    }
}

/** Schema version 29 stores immutable split receipt payment-mode breakdowns. */
val MIGRATION_28_29 = object : Migration(28, 29) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_customer_receipt_settlements (
            scope TEXT NOT NULL CHECK(length(trim(scope)) BETWEEN 1 AND 128),
            receipt_client_ref TEXT NOT NULL CHECK(length(trim(receipt_client_ref)) BETWEEN 1 AND 128),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'upi', 'card')),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            PRIMARY KEY(scope, receipt_client_ref, mode),
            FOREIGN KEY(scope, receipt_client_ref)
                REFERENCES local_customer_receipts(scope, client_ref) ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_customer_receipt_settlements_receipt ON local_customer_receipt_settlements(scope, receipt_client_ref)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_customer_receipt_settlements_require_split
            BEFORE INSERT ON local_customer_receipt_settlements
            WHEN COALESCE((SELECT mode FROM local_customer_receipts WHERE scope = NEW.scope AND client_ref = NEW.receipt_client_ref), '') != 'split'
            BEGIN
                SELECT RAISE(ABORT, 'receipt settlements require split receipt');
            END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_customer_receipt_settlements_amount_limit
            BEFORE INSERT ON local_customer_receipt_settlements
            WHEN COALESCE((SELECT SUM(amount_paise) FROM local_customer_receipt_settlements WHERE scope = NEW.scope AND receipt_client_ref = NEW.receipt_client_ref), 0)
                   > COALESCE((SELECT amount_paise - NEW.amount_paise FROM local_customer_receipts WHERE scope = NEW.scope AND client_ref = NEW.receipt_client_ref), -1)
            BEGIN
                SELECT RAISE(ABORT, 'receipt settlement total exceeds receipt amount');
            END""")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_customer_receipt_settlements_no_update BEFORE UPDATE ON local_customer_receipt_settlements BEGIN SELECT RAISE(ABORT, 'posted receipt settlement is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_customer_receipt_settlements_no_delete BEFORE DELETE ON local_customer_receipt_settlements BEGIN SELECT RAISE(ABORT, 'posted receipt settlement is immutable'); END")
    }
}

/** Schema version 30 stores immutable split supplier payment breakdowns. */
val MIGRATION_29_30 = object : Migration(29, 30) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_supplier_advance_settlements (
            scope TEXT NOT NULL CHECK(length(trim(scope)) BETWEEN 1 AND 128),
            payment_client_ref TEXT NOT NULL CHECK(length(trim(payment_client_ref)) BETWEEN 1 AND 128),
            mode TEXT NOT NULL CHECK(mode IN ('cash', 'bank', 'upi', 'card')),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            PRIMARY KEY(scope, payment_client_ref, mode),
            FOREIGN KEY(scope, payment_client_ref)
                REFERENCES local_supplier_advance_payments(scope, client_ref) ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_supplier_advance_settlements_payment ON local_supplier_advance_settlements(scope, payment_client_ref)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_supplier_advance_settlements_require_split
            BEFORE INSERT ON local_supplier_advance_settlements
            WHEN COALESCE((SELECT mode FROM local_supplier_advance_payments WHERE scope = NEW.scope AND client_ref = NEW.payment_client_ref), '') != 'split'
            BEGIN
                SELECT RAISE(ABORT, 'supplier settlements require split payment');
            END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_supplier_advance_settlements_amount_limit
            BEFORE INSERT ON local_supplier_advance_settlements
            WHEN COALESCE((SELECT SUM(amount_paise) FROM local_supplier_advance_settlements WHERE scope = NEW.scope AND payment_client_ref = NEW.payment_client_ref), 0)
                   > COALESCE((SELECT amount_paise - NEW.amount_paise FROM local_supplier_advance_payments WHERE scope = NEW.scope AND client_ref = NEW.payment_client_ref), -1)
            BEGIN
                SELECT RAISE(ABORT, 'supplier payment settlement total exceeds parent');
            END""")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_supplier_advance_settlements_no_update BEFORE UPDATE ON local_supplier_advance_settlements BEGIN SELECT RAISE(ABORT, 'posted supplier settlement is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_supplier_advance_settlements_no_delete BEFORE DELETE ON local_supplier_advance_settlements BEGIN SELECT RAISE(ABORT, 'posted supplier settlement is immutable'); END")
    }
}

/** Schema version 31 records immutable GRN receipt sources before invoice matching. */
val MIGRATION_30_31 = object : Migration(30, 31) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_fifo_lots ADD COLUMN cost_pending INTEGER NOT NULL DEFAULT 0 CHECK(cost_pending IN (0, 1))")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grns (
            scope TEXT NOT NULL, client_ref TEXT NOT NULL, supplier_id INTEGER NOT NULL,
            business_date TEXT NOT NULL, document_number TEXT NOT NULL,
            source_json TEXT NOT NULL, total_cost_paise INTEGER NOT NULL CHECK(total_cost_paise >= 0),
            actor_user_id INTEGER NOT NULL, created_at_millis INTEGER NOT NULL,
            PRIMARY KEY(scope, client_ref)
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grn_lines (
            scope TEXT NOT NULL, grn_client_ref TEXT NOT NULL, line_number INTEGER NOT NULL,
            product_id TEXT NOT NULL, quantity_milli INTEGER NOT NULL CHECK(quantity_milli > 0),
            unit_cost_paise INTEGER NOT NULL CHECK(unit_cost_paise >= 0),
            total_cost_paise INTEGER NOT NULL CHECK(total_cost_paise >= 0),
            cost_source TEXT NOT NULL CHECK(cost_source IN ('approved_po', 'delivery_document', 'last_approved_invoice', 'cost_pending')),
            cost_pending INTEGER NOT NULL CHECK(cost_pending IN (0, 1)), lot_id INTEGER NOT NULL,
            purchase_order_id TEXT, purchase_order_line_no INTEGER,
            po_unit_price_paise INTEGER CHECK(po_unit_price_paise >= 0),
            source_document_ref TEXT,
            owner_approved INTEGER NOT NULL DEFAULT 0 CHECK(owner_approved IN (0, 1)),
            owner_approval_reason TEXT,
            over_receipt_approved INTEGER NOT NULL DEFAULT 0 CHECK(over_receipt_approved IN (0, 1)),
            over_receipt_approver_user_id INTEGER,
            allow_pending_sale INTEGER NOT NULL DEFAULT 0 CHECK(allow_pending_sale IN (0, 1)),
            CHECK((cost_pending = 0 AND cost_source != 'cost_pending') OR
                  (cost_pending = 1 AND cost_source = 'cost_pending' AND unit_cost_paise = 0 AND total_cost_paise = 0)),
            CHECK((purchase_order_id IS NULL) = (purchase_order_line_no IS NULL)),
            CHECK((purchase_order_id IS NULL) = (po_unit_price_paise IS NULL)),
            CHECK(cost_source != 'approved_po' OR purchase_order_id IS NOT NULL),
            CHECK(cost_source != 'delivery_document' OR length(trim(source_document_ref)) BETWEEN 1 AND 200),
            CHECK(cost_source = 'approved_po' OR owner_approved = 1),
            CHECK(owner_approved = 0 OR length(trim(owner_approval_reason)) BETWEEN 1 AND 500),
            CHECK((over_receipt_approved = 1) = (over_receipt_approver_user_id IS NOT NULL)),
            CHECK(over_receipt_approved = 0 OR purchase_order_id IS NOT NULL),
            CHECK(allow_pending_sale = 0 OR cost_pending = 1),
            PRIMARY KEY(scope, grn_client_ref, line_number),
            FOREIGN KEY(scope, grn_client_ref) REFERENCES local_grns(scope, client_ref)
                ON UPDATE RESTRICT ON DELETE RESTRICT,
            FOREIGN KEY(scope, lot_id) REFERENCES local_fifo_lots(scope, lot_id)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_grn_lines_scope_lot_id ON local_grn_lines(scope, lot_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_grn_lines_scope_po ON local_grn_lines(scope, purchase_order_id, purchase_order_line_no)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_line_lot_guard BEFORE INSERT ON local_grn_lines
            WHEN NOT EXISTS (SELECT 1 FROM local_fifo_lots l
                WHERE l.scope = NEW.scope AND l.lot_id = NEW.lot_id AND l.product_id = NEW.product_id
                  AND l.qty_remaining_milli = NEW.quantity_milli
                  AND l.cost_remaining_paise = NEW.total_cost_paise
                  AND l.cost_pending = NEW.cost_pending)
            BEGIN SELECT RAISE(ABORT, 'GRN FIFO lot does not match its receipt line'); END""")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_grns_no_update BEFORE UPDATE ON local_grns BEGIN SELECT RAISE(ABORT, 'posted GRN is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_grns_no_delete BEFORE DELETE ON local_grns BEGIN SELECT RAISE(ABORT, 'posted GRN is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_grn_lines_no_update BEFORE UPDATE ON local_grn_lines BEGIN SELECT RAISE(ABORT, 'posted GRN line is immutable'); END")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS local_grn_lines_no_delete BEFORE DELETE ON local_grn_lines BEGIN SELECT RAISE(ABORT, 'posted GRN line is immutable'); END")
    }
}

/** Schema version 32 caches company-scoped approved purchase order source lines. */
val MIGRATION_31_32 = object : Migration(31, 32) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_orders (
            scope TEXT NOT NULL, order_id TEXT NOT NULL, client_ref TEXT NOT NULL,
            supplier_id INTEGER NOT NULL CHECK(supplier_id > 0), order_date TEXT NOT NULL,
            document_kind TEXT NOT NULL CHECK(document_kind = 'order'), document_number TEXT,
            status TEXT NOT NULL CHECK(status IN ('open', 'cancelled')),
            source_json TEXT NOT NULL, fetched_at_millis INTEGER NOT NULL CHECK(fetched_at_millis > 0),
            PRIMARY KEY(scope, order_id)
        )""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_order_lines (
            scope TEXT NOT NULL, order_id TEXT NOT NULL, line_number INTEGER NOT NULL CHECK(line_number > 0),
            product_id TEXT NOT NULL CHECK(length(trim(product_id)) BETWEEN 1 AND 128),
            product_name TEXT NOT NULL CHECK(length(trim(product_name)) BETWEEN 1 AND 200),
            unit TEXT NOT NULL CHECK(length(trim(unit)) BETWEEN 1 AND 50),
            quantity_milli INTEGER NOT NULL CHECK(quantity_milli > 0 AND quantity_milli <= 100000000000),
            unit_price_paise INTEGER NOT NULL CHECK(unit_price_paise >= 0 AND unit_price_paise <= 9007199254740991),
            PRIMARY KEY(scope, order_id, line_number),
            FOREIGN KEY(scope, order_id) REFERENCES local_purchase_orders(scope, order_id)
                ON UPDATE RESTRICT ON DELETE CASCADE
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_purchase_orders_scope_client_ref ON local_purchase_orders(scope, client_ref)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_purchase_orders_scope_status_date ON local_purchase_orders(scope, status, order_date, order_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_purchase_order_lines_scope_product ON local_purchase_order_lines(scope, product_id, order_id)")
    }
}

val MIGRATION_32_33 = object : Migration(32, 33) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grn_sync_outbox (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            grn_client_ref TEXT NOT NULL CHECK(length(trim(grn_client_ref)) > 0),
            state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending', 'verified', 'failed')),
            attempt_count INTEGER NOT NULL DEFAULT 0 CHECK(attempt_count >= 0),
            last_attempt_at_millis INTEGER,
            last_error TEXT CHECK(last_error IS NULL OR length(last_error) <= 500),
            remote_grn_id INTEGER CHECK(remote_grn_id IS NULL OR remote_grn_id > 0),
            synced_at_millis INTEGER,
            PRIMARY KEY(scope, grn_client_ref),
            CHECK((state = 'verified') = (remote_grn_id IS NOT NULL AND synced_at_millis IS NOT NULL)),
            FOREIGN KEY(scope, grn_client_ref) REFERENCES local_grns(scope, client_ref)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_grn_sync_outbox_scope_state ON local_grn_sync_outbox(scope, state, grn_client_ref)")
        db.execSQL("INSERT INTO local_grn_sync_outbox(scope, grn_client_ref) SELECT scope, client_ref FROM local_grns")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grn_remote_lot_mappings (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            grn_client_ref TEXT NOT NULL CHECK(length(trim(grn_client_ref)) > 0),
            line_number INTEGER NOT NULL CHECK(line_number > 0),
            local_lot_id INTEGER NOT NULL CHECK(local_lot_id > 0),
            remote_lot_id INTEGER NOT NULL CHECK(remote_lot_id > 0),
            product_id TEXT NOT NULL CHECK(length(trim(product_id)) > 0),
            PRIMARY KEY(scope, grn_client_ref, line_number),
            FOREIGN KEY(scope, grn_client_ref, line_number)
                REFERENCES local_grn_lines(scope, grn_client_ref, line_number)
                ON UPDATE RESTRICT ON DELETE RESTRICT,
            FOREIGN KEY(scope, local_lot_id) REFERENCES local_fifo_lots(scope, lot_id)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_grn_remote_mapping_scope_local_lot ON local_grn_remote_lot_mappings(scope, local_lot_id)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_grn_remote_mapping_scope_remote_lot ON local_grn_remote_lot_mappings(scope, remote_lot_id)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_remote_mapping_matches_line
            BEFORE INSERT ON local_grn_remote_lot_mappings
            WHEN NOT EXISTS (SELECT 1 FROM local_grn_lines l WHERE l.scope = NEW.scope
                AND l.grn_client_ref = NEW.grn_client_ref AND l.line_number = NEW.line_number
                AND l.lot_id = NEW.local_lot_id AND l.product_id = NEW.product_id)
              OR NOT EXISTS (SELECT 1 FROM local_grn_sync_outbox o WHERE o.scope = NEW.scope
                AND o.grn_client_ref = NEW.grn_client_ref AND o.state = 'pending')
            BEGIN SELECT RAISE(ABORT, 'GRN remote lot mapping does not match its local receipt line'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_sync_verified_requires_mappings
            BEFORE UPDATE OF state ON local_grn_sync_outbox
            WHEN NEW.state = 'verified' AND (SELECT COUNT(*) FROM local_grn_remote_lot_mappings m
                WHERE m.scope = NEW.scope AND m.grn_client_ref = NEW.grn_client_ref) !=
              (SELECT COUNT(*) FROM local_grn_lines l WHERE l.scope = NEW.scope
                AND l.grn_client_ref = NEW.grn_client_ref)
            BEGIN SELECT RAISE(ABORT, 'GRN verification requires a remote mapping for every receipt line'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_sync_terminal_state
            BEFORE UPDATE ON local_grn_sync_outbox
            WHEN OLD.state != 'pending'
            BEGIN SELECT RAISE(ABORT, 'terminal GRN sync state is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_sync_no_delete
            BEFORE DELETE ON local_grn_sync_outbox
            BEGIN SELECT RAISE(ABORT, 'GRN sync evidence is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_remote_mapping_no_update
            BEFORE UPDATE ON local_grn_remote_lot_mappings
            BEGIN SELECT RAISE(ABORT, 'GRN remote lot mapping is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_remote_mapping_no_delete
            BEFORE DELETE ON local_grn_remote_lot_mappings
            BEGIN SELECT RAISE(ABORT, 'GRN remote lot mapping is immutable'); END""")
    }
}

val MIGRATION_33_34 = object : Migration(33, 34) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_invoices (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) > 0),
            remote_purchase_id INTEGER CHECK(remote_purchase_id IS NULL OR remote_purchase_id > 0),
            state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending', 'verified', 'rejected')),
            supplier_id INTEGER NOT NULL CHECK(supplier_id > 0),
            business_date TEXT NOT NULL,
            supplier_invoice_no TEXT,
            taxable_paise INTEGER NOT NULL CHECK(taxable_paise > 0 AND taxable_paise <= 9007199254740991),
            total_paise INTEGER CHECK(total_paise IS NULL OR (total_paise >= taxable_paise AND total_paise <= 9007199254740991)),
            source_json TEXT NOT NULL CHECK(length(source_json) BETWEEN 2 AND 1000000),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
            PRIMARY KEY(scope, client_ref),
            CHECK((state = 'verified') = (remote_purchase_id IS NOT NULL AND total_paise IS NOT NULL)),
            CHECK(state != 'pending' OR (remote_purchase_id IS NULL AND total_paise IS NULL))
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_purchase_invoice_remote_id ON local_purchase_invoices(scope, remote_purchase_id)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_grn_matches (
            scope TEXT NOT NULL,
            purchase_client_ref TEXT NOT NULL,
            line_number INTEGER NOT NULL CHECK(line_number > 0),
            remote_purchase_line_id INTEGER NOT NULL CHECK(remote_purchase_line_id > 0),
            grn_client_ref TEXT NOT NULL,
            grn_line_number INTEGER NOT NULL CHECK(grn_line_number > 0),
            product_id TEXT NOT NULL CHECK(length(trim(product_id)) > 0),
            matched_quantity_milli INTEGER NOT NULL CHECK(matched_quantity_milli > 0),
            matched_on_hand_quantity_milli INTEGER NOT NULL CHECK(matched_on_hand_quantity_milli BETWEEN 0 AND matched_quantity_milli),
            provisional_cost_paise INTEGER NOT NULL CHECK(provisional_cost_paise >= 0),
            invoice_cost_paise INTEGER NOT NULL CHECK(invoice_cost_paise >= 0),
            inventory_variance_paise INTEGER NOT NULL,
            cogs_variance_paise INTEGER NOT NULL,
            PRIMARY KEY(scope, purchase_client_ref, line_number),
            FOREIGN KEY(scope, purchase_client_ref) REFERENCES local_purchase_invoices(scope, client_ref)
                ON UPDATE RESTRICT ON DELETE RESTRICT,
            FOREIGN KEY(scope, grn_client_ref, grn_line_number)
                REFERENCES local_grn_lines(scope, grn_client_ref, line_number)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_purchase_grn_matches_source ON local_purchase_grn_matches(scope, grn_client_ref, grn_line_number)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_purchase_grn_matches_remote_line ON local_purchase_grn_matches(scope, remote_purchase_line_id)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_grn_match_product_guard
            BEFORE INSERT ON local_purchase_grn_matches
            WHEN NOT EXISTS (SELECT 1 FROM local_grn_lines g WHERE g.scope = NEW.scope
                AND g.grn_client_ref = NEW.grn_client_ref AND g.line_number = NEW.grn_line_number
                AND g.product_id = NEW.product_id)
            BEGIN SELECT RAISE(ABORT, 'purchase invoice match does not match its local GRN line'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_grn_match_requires_pending
            BEFORE INSERT ON local_purchase_grn_matches
            WHEN NOT EXISTS (SELECT 1 FROM local_purchase_invoices p WHERE p.scope = NEW.scope
                AND p.client_ref = NEW.purchase_client_ref AND p.state = 'pending')
            BEGIN SELECT RAISE(ABORT, 'purchase invoice match requires a pending mirror source'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_invoice_identity_immutable
            BEFORE UPDATE ON local_purchase_invoices
            WHEN OLD.scope != NEW.scope OR OLD.client_ref != NEW.client_ref OR OLD.supplier_id != NEW.supplier_id
                OR OLD.business_date != NEW.business_date OR OLD.supplier_invoice_no IS NOT NEW.supplier_invoice_no
                OR OLD.taxable_paise != NEW.taxable_paise OR OLD.source_json != NEW.source_json
                OR OLD.actor_user_id != NEW.actor_user_id OR OLD.created_at_millis != NEW.created_at_millis
            BEGIN SELECT RAISE(ABORT, 'local purchase invoice identity is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_invoice_terminal_state
            BEFORE UPDATE ON local_purchase_invoices
            WHEN OLD.state != 'pending' OR NEW.state NOT IN ('verified', 'rejected')
            BEGIN SELECT RAISE(ABORT, 'purchase invoice mirror state transition is invalid'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_invoice_no_delete
            BEFORE DELETE ON local_purchase_invoices
            BEGIN SELECT RAISE(ABORT, 'local purchase invoice source is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_grn_match_no_update
            BEFORE UPDATE ON local_purchase_grn_matches
            BEGIN SELECT RAISE(ABORT, 'local purchase GRN match is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_grn_match_no_delete
            BEFORE DELETE ON local_purchase_grn_matches
            BEGIN SELECT RAISE(ABORT, 'local purchase GRN match is immutable'); END""")
    }
}

val MIGRATION_34_35 = object : Migration(34, 35) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_party_geofence_sync_outbox (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            party_id INTEGER NOT NULL CHECK(party_id > 0),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            latitude_e7 INTEGER NOT NULL CHECK(latitude_e7 BETWEEN -900000000 AND 900000000),
            longitude_e7 INTEGER NOT NULL CHECK(longitude_e7 BETWEEN -1800000000 AND 1800000000),
            radius_m INTEGER NOT NULL CHECK(radius_m BETWEEN 30 AND 500),
            capture_accuracy_m INTEGER NOT NULL CHECK(capture_accuracy_m BETWEEN 0 AND 1000),
            state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending', 'synced')),
            attempt_count INTEGER NOT NULL DEFAULT 0 CHECK(attempt_count >= 0),
            last_attempt_at_millis INTEGER,
            last_error TEXT,
            synced_at_millis INTEGER,
            PRIMARY KEY(scope, party_id),
            CHECK((state = 'synced') = (synced_at_millis IS NOT NULL))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_party_geofence_outbox_scope_state ON local_party_geofence_sync_outbox(scope, state, party_id)")
    }
}

val MIGRATION_35_36 = object : Migration(35, 36) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE products ADD COLUMN primary_unit_label TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE products ADD COLUMN secondary_unit_label TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE products ADD COLUMN secondary_unit_uqc TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE products ADD COLUMN secondary_to_primary_milli INTEGER")
        db.execSQL("UPDATE products SET primary_unit_label = unit WHERE primary_unit_label = ''")
    }
}

val MIGRATION_36_37 = object : Migration(36, 37) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN invoice_taxable_paise INTEGER NOT NULL DEFAULT 0 CHECK(invoice_taxable_paise >= 0)")
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN invoice_cgst_paise INTEGER NOT NULL DEFAULT 0 CHECK(invoice_cgst_paise >= 0)")
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN invoice_sgst_paise INTEGER NOT NULL DEFAULT 0 CHECK(invoice_sgst_paise >= 0)")
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN invoice_igst_paise INTEGER NOT NULL DEFAULT 0 CHECK(invoice_igst_paise >= 0)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_debit_notes (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) BETWEEN 1 AND 255),
            state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending', 'verified', 'rejected')),
            remote_debit_note_no TEXT,
            remote_purchase_id INTEGER NOT NULL CHECK(remote_purchase_id > 0),
            purchase_client_ref TEXT NOT NULL,
            business_date TEXT NOT NULL,
            reason TEXT NOT NULL CHECK(reason IN ('wrong_item', 'quality_issue', 'excess_supply', 'damaged_in_transit')),
            taxable_paise INTEGER,
            cgst_paise INTEGER,
            sgst_paise INTEGER,
            igst_paise INTEGER,
            stock_cost_paise INTEGER,
            total_paise INTEGER,
            source_json TEXT NOT NULL CHECK(length(source_json) BETWEEN 2 AND 1000000),
            actor_user_id INTEGER NOT NULL CHECK(actor_user_id > 0),
            created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
            PRIMARY KEY(scope, client_ref),
            CHECK(state != 'verified' OR (remote_debit_note_no IS NOT NULL AND taxable_paise >= 0
                AND cgst_paise >= 0 AND sgst_paise >= 0 AND igst_paise >= 0
                AND stock_cost_paise >= 0 AND total_paise >= 0)),
            CHECK(state = 'verified' OR (remote_debit_note_no IS NULL AND taxable_paise IS NULL
                AND cgst_paise IS NULL AND sgst_paise IS NULL AND igst_paise IS NULL
                AND stock_cost_paise IS NULL AND total_paise IS NULL)),
            FOREIGN KEY(scope, purchase_client_ref) REFERENCES local_purchase_invoices(scope, client_ref)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_purchase_debit_note_remote_number ON local_purchase_debit_notes(scope, remote_debit_note_no)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_purchase_debit_note_purchase ON local_purchase_debit_notes(scope, purchase_client_ref, created_at_millis)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_purchase_debit_note_lines (
            scope TEXT NOT NULL,
            client_ref TEXT NOT NULL,
            line_number INTEGER NOT NULL CHECK(line_number > 0),
            remote_debit_note_line_id INTEGER NOT NULL CHECK(remote_debit_note_line_id > 0),
            purchase_client_ref TEXT NOT NULL,
            purchase_match_line_number INTEGER NOT NULL CHECK(purchase_match_line_number > 0),
            remote_purchase_line_id INTEGER NOT NULL CHECK(remote_purchase_line_id > 0),
            grn_client_ref TEXT NOT NULL,
            grn_line_number INTEGER NOT NULL CHECK(grn_line_number > 0),
            product_id TEXT NOT NULL CHECK(length(trim(product_id)) > 0),
            quantity_milli INTEGER NOT NULL CHECK(quantity_milli > 0),
            taxable_paise INTEGER NOT NULL CHECK(taxable_paise >= 0),
            cgst_paise INTEGER NOT NULL CHECK(cgst_paise >= 0),
            sgst_paise INTEGER NOT NULL CHECK(sgst_paise >= 0),
            igst_paise INTEGER NOT NULL CHECK(igst_paise >= 0),
            stock_cost_paise INTEGER NOT NULL CHECK(stock_cost_paise >= 0),
            allocation_json TEXT NOT NULL CHECK(length(allocation_json) BETWEEN 2 AND 1000000),
            PRIMARY KEY(scope, client_ref, line_number),
            FOREIGN KEY(scope, client_ref) REFERENCES local_purchase_debit_notes(scope, client_ref)
                ON UPDATE RESTRICT ON DELETE RESTRICT,
            FOREIGN KEY(scope, purchase_client_ref, purchase_match_line_number)
                REFERENCES local_purchase_grn_matches(scope, purchase_client_ref, line_number)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_purchase_debit_note_line_source ON local_purchase_debit_note_lines(scope, purchase_client_ref, purchase_match_line_number)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_local_purchase_debit_note_line_remote_id ON local_purchase_debit_note_lines(scope, remote_debit_note_line_id)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_insert_guard
            BEFORE INSERT ON local_purchase_debit_notes
            WHEN NOT EXISTS (SELECT 1 FROM local_purchase_invoices p WHERE p.scope = NEW.scope
                AND p.client_ref = NEW.purchase_client_ref AND p.state = 'verified'
                AND p.remote_purchase_id = NEW.remote_purchase_id)
            BEGIN SELECT RAISE(ABORT, 'purchase debit note requires its verified local invoice'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_line_insert_guard
            BEFORE INSERT ON local_purchase_debit_note_lines
            WHEN NOT EXISTS (SELECT 1 FROM local_purchase_debit_notes n WHERE n.scope = NEW.scope
                AND n.client_ref = NEW.client_ref AND n.state = 'pending')
              OR NOT EXISTS (SELECT 1 FROM local_purchase_grn_matches m WHERE m.scope = NEW.scope
                AND m.purchase_client_ref = NEW.purchase_client_ref AND m.line_number = NEW.purchase_match_line_number
                AND m.remote_purchase_line_id = NEW.remote_purchase_line_id AND m.grn_client_ref = NEW.grn_client_ref
                AND m.grn_line_number = NEW.grn_line_number AND m.product_id = NEW.product_id)
            BEGIN SELECT RAISE(ABORT, 'purchase debit note line does not match its verified invoice source'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_verify_requires_lines
            BEFORE UPDATE OF state ON local_purchase_debit_notes
            WHEN NEW.state = 'verified' AND NOT EXISTS (SELECT 1 FROM local_purchase_debit_note_lines l
                WHERE l.scope = NEW.scope AND l.client_ref = NEW.client_ref)
            BEGIN SELECT RAISE(ABORT, 'verified purchase debit note requires immutable source lines'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_terminal_state
            BEFORE UPDATE ON local_purchase_debit_notes
            WHEN OLD.state != 'pending' OR NEW.state NOT IN ('verified', 'rejected')
              OR OLD.scope != NEW.scope OR OLD.client_ref != NEW.client_ref
              OR OLD.remote_purchase_id != NEW.remote_purchase_id OR OLD.purchase_client_ref != NEW.purchase_client_ref
              OR OLD.business_date != NEW.business_date OR OLD.reason != NEW.reason
              OR OLD.source_json != NEW.source_json OR OLD.actor_user_id != NEW.actor_user_id
              OR OLD.created_at_millis != NEW.created_at_millis
            BEGIN SELECT RAISE(ABORT, 'purchase debit note identity or terminal state is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_no_delete
            BEFORE DELETE ON local_purchase_debit_notes
            BEGIN SELECT RAISE(ABORT, 'purchase debit note evidence is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_line_no_update
            BEFORE UPDATE ON local_purchase_debit_note_lines
            BEGIN SELECT RAISE(ABORT, 'purchase debit note line is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_purchase_debit_note_line_no_delete
            BEFORE DELETE ON local_purchase_debit_note_lines
            BEGIN SELECT RAISE(ABORT, 'purchase debit note line is immutable'); END""")
    }
}

val MIGRATION_37_38 = object : Migration(37, 38) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_cash_bank_operations (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            client_ref TEXT NOT NULL CHECK(length(trim(client_ref)) BETWEEN 1 AND 128),
            operation_type TEXT NOT NULL CHECK(operation_type IN ('cash_count', 'bank_adjustment', 'cash_bank_transfer')),
            bank_account_id TEXT,
            kind TEXT NOT NULL CHECK(length(trim(kind)) BETWEEN 1 AND 40),
            amount_paise INTEGER NOT NULL CHECK(amount_paise > 0),
            txn_date TEXT NOT NULL CHECK(length(txn_date) = 10),
            reason TEXT NOT NULL CHECK(length(trim(reason)) BETWEEN 1 AND 500),
            contra_account_code TEXT,
            narration TEXT NOT NULL DEFAULT '',
            state TEXT NOT NULL DEFAULT 'pending' CHECK(state IN ('pending', 'synced', 'rejected')),
            attempt_count INTEGER NOT NULL DEFAULT 0 CHECK(attempt_count >= 0),
            last_error TEXT,
            created_at_millis INTEGER NOT NULL CHECK(created_at_millis > 0),
            synced_at_millis INTEGER,
            PRIMARY KEY(scope, client_ref),
            CHECK((operation_type = 'cash_count' AND bank_account_id IS NULL AND contra_account_code IS NULL) OR
                  (operation_type = 'bank_adjustment' AND bank_account_id IS NOT NULL AND contra_account_code IS NOT NULL) OR
                  (operation_type = 'cash_bank_transfer' AND bank_account_id IS NOT NULL AND contra_account_code IS NULL)),
            CHECK((state = 'synced') = (synced_at_millis IS NOT NULL))
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_cash_bank_operations_scope_state_created ON local_cash_bank_operations(scope, state, created_at_millis)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_cash_bank_operation_source_immutable
            BEFORE UPDATE ON local_cash_bank_operations
            WHEN OLD.scope != NEW.scope OR OLD.client_ref != NEW.client_ref
              OR OLD.operation_type != NEW.operation_type OR OLD.bank_account_id IS NOT NEW.bank_account_id
              OR OLD.kind != NEW.kind OR OLD.amount_paise != NEW.amount_paise OR OLD.txn_date != NEW.txn_date
              OR OLD.reason != NEW.reason OR OLD.contra_account_code IS NOT NEW.contra_account_code
              OR OLD.narration != NEW.narration OR OLD.created_at_millis != NEW.created_at_millis
            BEGIN SELECT RAISE(ABORT, 'cash/bank operation source is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_cash_bank_operation_no_delete
            BEFORE DELETE ON local_cash_bank_operations
            BEGIN SELECT RAISE(ABORT, 'cash/bank operation source cannot be deleted'); END""")
    }
}

val MIGRATION_38_39 = object : Migration(38, 39) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TRIGGER IF EXISTS local_grn_sync_terminal_state")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_sync_terminal_state
            BEFORE UPDATE ON local_grn_sync_outbox
            WHEN OLD.scope != NEW.scope OR OLD.grn_client_ref != NEW.grn_client_ref OR NOT (
              (OLD.state = 'pending' AND NEW.state = 'pending'
                AND NEW.attempt_count = OLD.attempt_count + 1 AND NEW.last_attempt_at_millis IS NOT NULL
                AND NEW.last_error IS OLD.last_error AND NEW.remote_grn_id IS OLD.remote_grn_id
                AND NEW.synced_at_millis IS OLD.synced_at_millis)
              OR (OLD.state = 'pending' AND NEW.state = 'failed'
                AND NEW.attempt_count = OLD.attempt_count
                AND NEW.last_attempt_at_millis IS OLD.last_attempt_at_millis
                AND NEW.last_error IS NOT NULL AND NEW.remote_grn_id IS OLD.remote_grn_id
                AND NEW.synced_at_millis IS OLD.synced_at_millis)
              OR (OLD.state = 'pending' AND NEW.state = 'verified'
                AND NEW.attempt_count = OLD.attempt_count
                AND NEW.last_attempt_at_millis IS OLD.last_attempt_at_millis
                AND NEW.last_error IS NULL AND NEW.remote_grn_id > 0 AND NEW.synced_at_millis IS NOT NULL)
              OR (OLD.state = 'failed' AND NEW.state = 'pending'
                AND NEW.attempt_count = OLD.attempt_count
                AND NEW.last_attempt_at_millis IS OLD.last_attempt_at_millis
                AND NEW.last_error IS NULL AND NEW.remote_grn_id IS OLD.remote_grn_id
                AND NEW.synced_at_millis IS OLD.synced_at_millis)
            )
            BEGIN SELECT RAISE(ABORT, 'GRN sync retry transition is invalid'); END""")
    }
}

val MIGRATION_39_40 = object : Migration(39, 40) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN matched_start_quantity_milli INTEGER NOT NULL DEFAULT 0 CHECK(matched_start_quantity_milli >= 0)")
        db.execSQL("""UPDATE local_purchase_grn_matches AS current_match
            SET matched_start_quantity_milli = COALESCE((
              SELECT SUM(previous_match.matched_quantity_milli)
                FROM local_purchase_grn_matches previous_match
                JOIN local_purchase_invoices previous_invoice
                  ON previous_invoice.scope = previous_match.scope
                 AND previous_invoice.client_ref = previous_match.purchase_client_ref
                JOIN local_purchase_invoices current_invoice
                  ON current_invoice.scope = current_match.scope
                 AND current_invoice.client_ref = current_match.purchase_client_ref
               WHERE previous_match.scope = current_match.scope
                 AND previous_match.grn_client_ref = current_match.grn_client_ref
                 AND previous_match.grn_line_number = current_match.grn_line_number
                 AND (previous_invoice.remote_purchase_id < current_invoice.remote_purchase_id
                   OR (previous_invoice.remote_purchase_id = current_invoice.remote_purchase_id
                     AND previous_match.line_number < current_match.line_number))
            ), 0)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grn_cost_reconciliations (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            grn_client_ref TEXT NOT NULL CHECK(length(trim(grn_client_ref)) > 0),
            line_number INTEGER NOT NULL CHECK(line_number > 0),
            remote_unit_cost_paise INTEGER NOT NULL CHECK(remote_unit_cost_paise >= 0 AND remote_unit_cost_paise <= 9007199254740991),
            remote_total_cost_paise INTEGER NOT NULL CHECK(remote_total_cost_paise >= 0 AND remote_total_cost_paise <= 9007199254740991),
            source_document_ref TEXT,
            estimated INTEGER NOT NULL CHECK(estimated IN (0, 1)),
            owner_approved INTEGER NOT NULL CHECK(owner_approved IN (0, 1)),
            allow_pending_sale INTEGER NOT NULL CHECK(allow_pending_sale IN (0, 1)),
            remote_remaining_quantity_milli INTEGER NOT NULL CHECK(remote_remaining_quantity_milli >= 0),
            remote_remaining_cost_paise INTEGER NOT NULL CHECK(remote_remaining_cost_paise >= 0 AND remote_remaining_cost_paise <= 9007199254740991),
            reconciled_at_millis INTEGER NOT NULL CHECK(reconciled_at_millis > 0),
            PRIMARY KEY(scope, grn_client_ref, line_number),
            FOREIGN KEY(scope, grn_client_ref, line_number)
                REFERENCES local_grn_lines(scope, grn_client_ref, line_number)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_grn_cost_reconciliation_source ON local_grn_cost_reconciliations(scope, source_document_ref)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_cost_reconciliation_no_update
            BEFORE UPDATE ON local_grn_cost_reconciliations
            BEGIN SELECT RAISE(ABORT, 'GRN Worker cost reconciliation is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_cost_reconciliation_no_delete
            BEFORE DELETE ON local_grn_cost_reconciliations
            BEGIN SELECT RAISE(ABORT, 'GRN Worker cost reconciliation is immutable'); END""")
    }
}

val MIGRATION_39_41 = object : Migration(39, 41) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE local_purchase_grn_matches ADD COLUMN matched_start_quantity_milli INTEGER NOT NULL DEFAULT 0 CHECK(matched_start_quantity_milli >= 0)")
        db.execSQL("""UPDATE local_purchase_grn_matches
            SET matched_start_quantity_milli = COALESCE((
              SELECT SUM(previous_match.matched_quantity_milli)
                FROM local_purchase_grn_matches previous_match
                JOIN local_purchase_invoices previous_invoice
                  ON previous_invoice.scope = previous_match.scope
                 AND previous_invoice.client_ref = previous_match.purchase_client_ref
                JOIN local_purchase_invoices current_invoice
                  ON current_invoice.scope = local_purchase_grn_matches.scope
                 AND current_invoice.client_ref = local_purchase_grn_matches.purchase_client_ref
               WHERE previous_match.scope = local_purchase_grn_matches.scope
                 AND previous_match.grn_client_ref = local_purchase_grn_matches.grn_client_ref
                 AND previous_match.grn_line_number = local_purchase_grn_matches.grn_line_number
                 AND (previous_invoice.remote_purchase_id < current_invoice.remote_purchase_id
                   OR (previous_invoice.remote_purchase_id = current_invoice.remote_purchase_id
                     AND previous_match.line_number < local_purchase_grn_matches.line_number))
            ), 0)""")
        db.execSQL("""CREATE TABLE IF NOT EXISTS local_grn_cost_reconciliations (
            scope TEXT NOT NULL CHECK(length(trim(scope)) > 0),
            grn_client_ref TEXT NOT NULL CHECK(length(trim(grn_client_ref)) > 0),
            line_number INTEGER NOT NULL CHECK(line_number > 0),
            remote_unit_cost_paise INTEGER NOT NULL CHECK(remote_unit_cost_paise >= 0 AND remote_unit_cost_paise <= 9007199254740991),
            remote_total_cost_paise INTEGER NOT NULL CHECK(remote_total_cost_paise >= 0 AND remote_total_cost_paise <= 9007199254740991),
            source_document_ref TEXT,
            estimated INTEGER NOT NULL CHECK(estimated IN (0, 1)),
            owner_approved INTEGER NOT NULL CHECK(owner_approved IN (0, 1)),
            allow_pending_sale INTEGER NOT NULL CHECK(allow_pending_sale IN (0, 1)),
            remote_remaining_quantity_milli INTEGER NOT NULL CHECK(remote_remaining_quantity_milli >= 0),
            remote_remaining_cost_paise INTEGER NOT NULL CHECK(remote_remaining_cost_paise >= 0 AND remote_remaining_cost_paise <= 9007199254740991),
            reconciled_at_millis INTEGER NOT NULL CHECK(reconciled_at_millis > 0),
            PRIMARY KEY(scope, grn_client_ref, line_number),
            FOREIGN KEY(scope, grn_client_ref, line_number)
                REFERENCES local_grn_lines(scope, grn_client_ref, line_number)
                ON UPDATE RESTRICT ON DELETE RESTRICT
        )""")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_grn_cost_reconciliation_source ON local_grn_cost_reconciliations(scope, source_document_ref)")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_cost_reconciliation_no_update
            BEFORE UPDATE ON local_grn_cost_reconciliations
            BEGIN SELECT RAISE(ABORT, 'GRN Worker cost reconciliation is immutable'); END""")
        db.execSQL("""CREATE TRIGGER IF NOT EXISTS local_grn_cost_reconciliation_no_delete
            BEFORE DELETE ON local_grn_cost_reconciliations
            BEGIN SELECT RAISE(ABORT, 'GRN Worker cost reconciliation is immutable'); END""")
    }
}

val MIGRATION_40_41 = object : Migration(40, 41) {
    override fun migrate(db: SupportSQLiteDatabase) = Unit
}

val MIGRATION_41_42 = object : Migration(41, 42) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val hasPartyId = db.query("PRAGMA table_info(`local_ledger_lines`)").use { cursor ->
            val nameColumn = cursor.getColumnIndex("name")
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(nameColumn) == "party_id") {
                    found = true
                    break
                }
            }
            found
        }
        if (!hasPartyId) {
            db.execSQL("ALTER TABLE local_ledger_lines ADD COLUMN party_id INTEGER")
        }
        db.execSQL("CREATE INDEX IF NOT EXISTS index_local_ledger_lines_scope_party_id ON local_ledger_lines (scope, party_id)")
    }
}

@Database(entities = [ProductEntity::class, CustomerEntity::class, CachedPartyEntity::class, LocalPartyGeofenceSyncOutboxEntity::class, LocalCashBankOperationEntity::class, ReportSnapshotEntity::class, SaleEntity::class, LocalShopSnapshotEntity::class, LocalBootstrapStateEntity::class, LocalLedgerAccountEntity::class, LocalLedgerVoucherEntity::class, LocalOtherIncomeEntity::class, LocalExpenseEntity::class, LocalSupplierAdvancePaymentEntity::class, LocalSupplierAdvanceSettlementEntity::class, LocalCustomerReceiptEntity::class, LocalCustomerReceiptAllocationEntity::class, LocalCustomerReceiptSettlementEntity::class, LocalStockAdjustmentEntity::class, LocalCreditNoteEntity::class, LocalGrnEntity::class, LocalGrnLineEntity::class, LocalGrnSyncOutboxEntity::class, LocalGrnRemoteLotMappingEntity::class, LocalGrnCostReconciliationEntity::class, LocalPurchaseInvoiceEntity::class, LocalPurchaseGrnMatchEntity::class, LocalPurchaseDebitNoteEntity::class, LocalPurchaseDebitNoteLineEntity::class, LocalPurchaseOrderEntity::class, LocalPurchaseOrderLineEntity::class, LocalLedgerLineEntity::class, LocalFifoLotEntity::class, LocalSaleDocumentEntity::class, LocalSaleVerificationOutboxEntity::class, LocalSaleFifoAllocationEntity::class, LocalVoucherCounterEntity::class, LocalProductGstRateEntity::class], version = 42)
abstract class PosDb : RoomDatabase() {
    abstract fun dao(): PosDao

    companion object {
        @Volatile private var instance: PosDb? = null

        private const val CATALOG_SCOPE_PREFS = "hisab.catalog_scope"
        private const val CATALOG_SCOPE_KEY = "company_id"
        private const val CATALOG_SCOPE_GENERATION_KEY = "generation"

        /** Single shared instance; Room is thread-safe once built. */
        fun get(context: Context): PosDb = instance ?: synchronized(this) {
            instance ?: open(context, "pos.db").also { instance = it }
        }

        internal fun open(context: Context, name: String): PosDb =
            Room.databaseBuilder(context.applicationContext, PosDb::class.java, name)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, COMPATIBLE_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33, MIGRATION_33_34, MIGRATION_34_35, MIGRATION_35_36, MIGRATION_36_37, MIGRATION_37_38, MIGRATION_38_39, MIGRATION_39_41, MIGRATION_40_41, MIGRATION_41_42)
                .addCallback(LocalBookIntegrity)
                .build()

        /** Read the unscoped replaceable catalogue only while its active-company marker is stable. */
        suspend fun productsForCatalogScope(context: Context, companyId: String): List<ProductEntity>? {
            val app = context.applicationContext
            val scope = CatalogScopePolicy.normalize(companyId) ?: return null
            val prefs = app.getSharedPreferences(CATALOG_SCOPE_PREFS, Context.MODE_PRIVATE)
            if (prefs.getString(CATALOG_SCOPE_KEY, null) != scope) return null
            val generation = prefs.getLong(CATALOG_SCOPE_GENERATION_KEY, 0L)
            val products = get(app).dao().products()
            return products.takeIf {
                prefs.getString(CATALOG_SCOPE_KEY, null) == scope &&
                    prefs.getLong(CATALOG_SCOPE_GENERATION_KEY, 0L) == generation
            }
        }

        /**
         * Products are a replaceable cache, unlike the offline sales queue.
         * Clear only that cache when the server session changes company so a new
         * tenant never sees another tenant's catalogue on the device.
         */
        suspend fun switchCatalogScope(context: Context, companyId: String?) {
            val app = context.applicationContext
            val prefs = app.getSharedPreferences(CATALOG_SCOPE_PREFS, Context.MODE_PRIVATE)
            val previous = prefs.getString(CATALOG_SCOPE_KEY, null)
            val current = CatalogScopePolicy.normalize(companyId)
            if (!CatalogScopePolicy.shouldClear(previous, current)) return

            val dao = get(app).dao()
            dao.clearProducts()
            CatalogScopePolicy.bootstrapScopesToInvalidate(previous, current).forEach { scope ->
                dao.clearLocalBootstrapState(scope)
            }
            val generation = Math.addExact(prefs.getLong(CATALOG_SCOPE_GENERATION_KEY, 0L), 1L)
            prefs.edit().apply {
                if (current == null) remove(CATALOG_SCOPE_KEY)
                else putString(CATALOG_SCOPE_KEY, current)
                putLong(CATALOG_SCOPE_GENERATION_KEY, generation)
            }.apply()
        }

        /** Remove tenant-private lookup and report snapshots on sign-out or company purge. */
        suspend fun clearCompanyCache(context: Context, companyId: String) {
            get(context.applicationContext).dao().apply {
                clearCustomers(companyId)
                clearCompanyParties(companyId)
                clearReportSnapshots(companyId)
                clearLocalShopSnapshot(companyId)
                clearLocalBootstrapState(companyId)
            }
        }
    }
}
