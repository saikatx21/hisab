package com.example.pos.ui.shell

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
import com.example.pos.databinding.ItemListRowBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import java.math.BigDecimal

/** Read-only catalogue rows with opt-in multi-selection for availability actions. */
class CatalogAdapter(
    private val onClick: (ProductEntity) -> Unit,
    private val onSelectionChanged: (Set<String>) -> Unit,
    private val canSelect: () -> Boolean,
) :
    ListAdapter<ProductEntity, CatalogAdapter.Holder>(DIFF) {

    private val selectedIds = linkedSetOf<String>()
    private var selectionEnabled = false

    class Holder(val binding: ItemListRowBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        ItemListRowBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = getItem(position)
        val b = holder.binding
        val ctx = b.root.context
        b.rowTitle.text = displayName(item.name)
        b.rowTitle.maxLines = 2
        bindImage(b, item)
        b.rowInitials.isVisible = false
        b.rowSubtitle.text = buildString {
            append(ctx.getString(if (item.kind == "service") R.string.item_service else R.string.item_goods))
            append(" · ").append(item.category)
            item.code?.let { append(" · ").append(it) }
            append(" · ").append(
                when {
                    item.kind == "service" -> ctx.getString(R.string.item_non_stock)
                    item.stockMilli == null -> ctx.getString(R.string.item_stock_unknown)
                    item.stockMilli <= 0 -> ctx.getString(R.string.item_unavailable)
                    else -> ctx.getString(R.string.item_cached_quantity, StockQuantityPolicy.decimalText(item.stockMilli), item.unit)
                },
            )
        }
        b.rowTrailing.text = ctx.getString(R.string.item_price, cachedPrice(item))
        b.rowSelection.isVisible = selectionEnabled
        b.rowSelection.isChecked = item.id in selectedIds
        b.rowChevron.isVisible = !selectionEnabled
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

    private fun bindImage(b: ItemListRowBinding, item: ProductEntity) {
        // Prevent an in-flight photo request from painting into a reused row.
        b.rowIcon.dispose()
        val key = item.imageKey
        if (!key.isNullOrBlank() && PosApi.configured) {
            b.rowIcon.layoutParams = android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            )
            b.rowIcon.imageTintList = null
            b.rowIcon.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            b.rowIcon.load(PosApi.imageUrl(key)) { crossfade(true) }
        } else {
            val iconSize = (22 * b.root.resources.displayMetrics.density).toInt()
            b.rowIcon.layoutParams = android.widget.FrameLayout.LayoutParams(
                iconSize,
                iconSize,
                android.view.Gravity.CENTER,
            )
            b.rowIcon.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            b.rowIcon.imageTintList = android.content.res.ColorStateList.valueOf(
                androidx.core.content.ContextCompat.getColor(b.root.context, R.color.color_brand_teal_dark),
            )
            b.rowIcon.setImageResource(if (item.kind == "service") R.drawable.ic_nav_sell else R.drawable.ic_nav_stock)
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
    BigDecimal.valueOf(item.pricePaise.toLong(), 2).toPlainString()
