package com.example.pos.ui.shell

import android.content.Intent
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.example.pos.R
import com.example.pos.data.ProductEntity
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.databinding.ItemCatalogRowBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.IndianNumberPolicy
import com.example.pos.ui.displayName

/** Read-only catalogue rows with opt-in multi-selection for availability actions. */
class CatalogAdapter(
    private val onClick: (ProductEntity) -> Unit,
    private val onSelectionChanged: (Set<String>) -> Unit,
    private val canSelect: () -> Boolean,
) :
    ListAdapter<ProductEntity, CatalogAdapter.Holder>(DIFF) {

    private val selectedIds = linkedSetOf<String>()
    private var selectionEnabled = false

    class Holder(val binding: ItemCatalogRowBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemCatalogRowBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        val b = holder.binding
        val ctx = b.root.context
        b.name.text = displayName(item.name)
        b.unitTag.text = item.unit
        bindImage(b, item)
        b.itemId.text = ctx.getString(R.string.item_detail_id, item.id)
        b.category.text = buildString {
            append(ctx.getString(if (item.kind == "service") R.string.item_service else R.string.item_goods))
            append(" · ").append(item.category)
            item.code?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
        }
        b.salePrice.text = ctx.getString(R.string.item_catalog_sale_price, cachedPrice(item))
        b.purchasePrice.text = item.purchasePricePaise?.let { paise ->
            ctx.getString(
                R.string.item_catalog_purchase_price,
                IndianNumberPolicy.amountFromPaise(paise),
            )
        } ?: ctx.getString(R.string.item_catalog_purchase_price_unavailable)
        b.stockQuantity.isVisible = item.kind == "good"
        b.stockQuantity.text = when {
            item.kind == "service" -> ""
            item.stockMilli == null -> ctx.getString(R.string.item_stock_unknown)
            item.stockMilli <= 0 -> ctx.getString(R.string.item_unavailable)
            else -> ctx.getString(R.string.item_cached_quantity, StockQuantityPolicy.decimalText(item.stockMilli), item.unit)
        }
        b.selection.isVisible = selectionEnabled
        b.selection.isChecked = item.id in selectedIds
        b.shareItem.isVisible = !selectionEnabled
        b.shareItem.contentDescription = ctx.getString(R.string.item_share_content_description, displayName(item.name))
        b.shareItem.setOnClickListener {
            val itemCode = CatalogSharePolicy.identifier(item.code, item.id)
            val shareText = ctx.getString(
                R.string.item_share_message,
                displayName(item.name),
                itemCode,
                ctx.getString(R.string.item_price, cachedPrice(item)),
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            runCatching { ctx.startActivity(Intent.createChooser(intent, ctx.getString(R.string.item_share_title))) }
                .onFailure { android.widget.Toast.makeText(ctx, R.string.item_share_unavailable, android.widget.Toast.LENGTH_SHORT).show() }
        }
        b.chevron.isVisible = !selectionEnabled
        b.root.setOnClickListener {
            if (selectionEnabled) toggleSelection(item.id) else onClick(item)
        }
        b.root.setOnLongClickListener {
            if (!canSelect()) return@setOnLongClickListener false
            if (!selectionEnabled) {
                selectionEnabled = true
                selectedIds.add(item.id)
                notifySelectionChanged()
            }
            true
        }
    }

    fun clearSelection() {
        if (!selectionEnabled && selectedIds.isEmpty()) return
        selectionEnabled = false
        selectedIds.clear()
        notifySelectionChanged()
    }

    private fun toggleSelection(id: String) {
        if (!selectedIds.add(id)) selectedIds.remove(id)
        if (selectedIds.isEmpty()) selectionEnabled = false
        notifySelectionChanged()
    }

    private fun notifySelectionChanged() {
        onSelectionChanged(selectedIds.toSet())
        notifyDataSetChanged()
    }

    private fun bindImage(b: ItemCatalogRowBinding, item: ProductEntity) {
        // Prevent an in-flight photo request from painting into a reused row.
        b.photo.dispose()
        val key = item.imageKey
        if (!key.isNullOrBlank() && PosApi.configured) {
            b.photo.isVisible = true
            b.initial.isVisible = false
            b.photo.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            b.photo.load(PosApi.imageUrl(key)) { crossfade(true) }
        } else {
            b.photo.isVisible = false
            b.initial.isVisible = true
            b.initial.text = displayName(item.name).take(1)
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<ProductEntity>() {
            override fun areItemsTheSame(oldItem: ProductEntity, newItem: ProductEntity) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: ProductEntity, newItem: ProductEntity) = oldItem == newItem
        }
    }
}

/** Fixed-scale display of the stored paise; no floating-point conversion or repricing. */
internal fun cachedPrice(item: ProductEntity): String =
    IndianNumberPolicy.amountFromPaise(item.pricePaise.toLong())
