package com.example.pos.ui.shell

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.example.pos.R
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.ItemListRowBinding
import com.example.pos.ui.displayName
import java.math.BigDecimal

/** Read-only cached catalogue rows. Opening details never changes stock or prices. */
class CatalogAdapter(private val onClick: (ProductEntity) -> Unit) :
    ListAdapter<ProductEntity, CatalogAdapter.Holder>(DIFF) {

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
        b.rowIcon.setImageResource(if (item.kind == "service") R.drawable.ic_nav_sell else R.drawable.ic_nav_stock)
        b.rowInitials.isVisible = false
        b.rowSubtitle.text = buildString {
            append(ctx.getString(if (item.kind == "service") R.string.item_service else R.string.item_goods))
            item.code?.let { append(" · ").append(it) }
            append(" · ").append(
                when {
                    item.kind == "service" -> ctx.getString(R.string.item_non_stock)
                    item.stock == null -> ctx.getString(R.string.item_stock_unknown)
                    item.stock <= 0 -> ctx.getString(R.string.item_unavailable)
                    else -> ctx.getString(R.string.item_cached_quantity, item.stock, item.unit)
                },
            )
        }
        b.rowTrailing.text = ctx.getString(R.string.item_price, cachedPrice(item))
        b.root.setOnClickListener { onClick(item) }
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
