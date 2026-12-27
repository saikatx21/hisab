package com.example.pos.ui

import com.example.pos.ui.masterRecordName
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import coil.dispose
import coil.load
import com.example.pos.R
import com.example.pos.data.ProductEntity
import com.example.pos.stock.StockQuantityPolicy
import com.example.pos.databinding.ItemCartBinding
import com.example.pos.databinding.ItemProductBinding
import com.example.pos.net.PosApi
import kotlin.math.abs

/** One cart line: a product plus how many. */
data class CartLine(
    val product: ProductEntity,
    var qty: Int,
    var displayCount: String? = null,
    var countLabel: String? = null,
    var lineDiscountPaise: Int = 0,
    /** Units supplied free in a same-SKU promotion; included in stock, not consideration. */
    var freeQty: Int = 0,
) {
    val deliveredQty: Int get() = Math.addExact(qty, freeQty)
}

/**
 * Catalog grid. Tapping a tile adds one to the cart.
 *
 * Plain notifyDataSetChanged: a catalog is hundreds of items, not thousands, and
 * a DiffUtil setup here would be more moving parts for no perceptible gain.
 */
class ProductAdapter(
    private val onTap: (ProductEntity) -> Unit,
    private val onSwipeRight: (ProductEntity) -> Unit,
) : RecyclerView.Adapter<ProductAdapter.VH>() {

    private var items: List<ProductEntity> = emptyList()

    fun submit(products: List<ProductEntity>) {
        items = products
        notifyDataSetChanged()
    }

    class VH(val b: ItemProductBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemProductBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val p = items[position]
        val b = holder.b
        val name = masterRecordName(p.name)

        b.name.text = name
        b.price.text = formatMoney(p.pricePaise)

        // A service has no stock to report, so saying "0 left" would be both
        // wrong and alarming. Show what it is instead.
        b.stock.text = when {
            p.kind == "service" -> displayName("service")
            else -> "${StockQuantityPolicy.decimalText(p.stockMilli ?: 0)} ${displayName(p.unit)}"
        }
        b.code.text = p.code?.let { "[$it]" } ?: ""

        bindImage(b, p)

        val sellable = inStock(p)
        b.root.isEnabled = sellable
        b.root.alpha = if (sellable) 1f else 0.4f
        b.root.contentDescription = displayName(
            "$name, ${formatMoney(p.pricePaise)}, ${if (sellable) "add to cart" else "out of stock"}",
        )
        b.root.setOnClickListener { if (sellable) onTap(p) }
        var startX = 0f
        var startY = 0f
        var horizontalSwipe = false
        val slop = ViewConfiguration.get(b.root.context).scaledTouchSlop * 2
        @Suppress("ClickableViewAccessibility")
        b.root.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    horizontalSwipe = false
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    val dy = event.y - startY
                    if (dx > slop && dx > abs(dy) * 1.4f) {
                        horizontalSwipe = true
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        true
                    } else horizontalSwipe
                }
                MotionEvent.ACTION_UP -> {
                    if (horizontalSwipe) {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                        if (sellable && event.x - startX > slop) onSwipeRight(p)
                        true
                    } else false
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    horizontalSwipe
                }
                else -> horizontalSwipe
            }
        }
    }

    /**
     * Tile face: the photo if there is one, a coloured initial if not.
     *
     * Most items in a real catalog will never get a photo, so the no-image case
     * has to look deliberate rather than broken. The colour comes from the name,
     * so an item is always the same colour wherever it appears — that
     * position-independent recognition is the whole point of an image tile.
     */
    private fun bindImage(b: ItemProductBinding, p: ProductEntity) {
        // A recycled holder may still have an image request from its previous
        // item. Cancel it before binding either a photo or the initials tile.
        b.image.dispose()
        val key = p.imageKey
        if (key != null && PosApi.configured) {
            b.initial.text = ""
            b.image.load(PosApi.imageUrl(key)) {
                crossfade(true)
                // Coil caches to disk, so a tile image is fetched once per device
                // and then shows offline too.
            }
            b.image.alpha = 1f
        } else {
            b.image.setImageDrawable(null)
            val hue = abs(p.name.hashCode()) % 360
            b.image.setBackgroundColor(
                android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.18f, 0.94f))
            )
            b.initial.setTextColor(ContextCompat.getColor(b.root.context, R.color.color_product_initial))
            b.initial.text = masterRecordName(p.name).split(" ").take(2)
                .mapNotNull { it.firstOrNull()?.uppercase() }.joinToString("")
        }
    }
}

/** Cart list with +/- per line and a remove button. */
class CartAdapter(
    private val onQtyChange: (CartLine, Int) -> Unit,
    private val onDisplayCountClick: (CartLine) -> Unit = {},
    private val onDiscountClick: (CartLine) -> Unit = {},
) : RecyclerView.Adapter<CartAdapter.VH>() {

    private var lines: List<CartLine> = emptyList()
    /** The line +/- keys act on, highlighted so it is never a guess. */
    var lastId: String? = null
    var discountEnabled: Boolean = false

    fun submit(newLines: List<CartLine>) {
        lines = newLines
        notifyDataSetChanged()
    }

    class VH(val b: ItemCartBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemCartBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount() = lines.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val l = lines[position]
        val b = holder.b
        val name = masterRecordName(l.product.name)

        b.name.text = name
        val primaryUnit = l.product.primaryUnitLabel.ifBlank { l.product.unit }
        b.qty.text = if (l.freeQty > 0) "${l.qty} $primaryUnit + ${l.freeQty} free" else "${l.qty} $primaryUnit"
        b.amount.text = formatMoney(l.product.pricePaise * l.qty)
        b.count.text = l.displayCount?.let { "$it ${l.countLabel.orEmpty()}" } ?: "Count"
        b.discount.visibility = if (discountEnabled) View.VISIBLE else View.GONE
        b.discount.text = if (l.lineDiscountPaise > 0) "Discount ${formatMoney(l.lineDiscountPaise)}" else "Line discount"
        b.root.setBackgroundResource(
            if (l.product.id == lastId) R.drawable.cart_line_selected
            else R.drawable.cart_line_background
        )

        b.plus.setOnClickListener { onQtyChange(l, l.qty + 1) }
        b.minus.setOnClickListener { onQtyChange(l, l.qty - 1) }
        b.remove.setOnClickListener { onQtyChange(l, 0) }
        b.count.setOnClickListener { onDisplayCountClick(l) }
        b.discount.setOnClickListener { onDiscountClick(l) }

        b.plus.contentDescription = b.root.context.getString(R.string.cart_quantity_increase, name)
        b.minus.contentDescription = b.root.context.getString(R.string.cart_quantity_decrease, name)
        b.remove.contentDescription = b.root.context.getString(R.string.cart_remove_item, name)
        b.count.contentDescription = l.displayCount?.let { "Display count $it ${l.countLabel.orEmpty()} for $name" }
            ?: "Set display-only count for $name"
        b.discount.contentDescription = "Set taxable discount for $name"
    }
}
