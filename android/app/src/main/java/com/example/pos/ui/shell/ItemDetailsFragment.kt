package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import com.example.pos.R
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.item.ItemDetailsPolicy
import com.example.pos.ui.displayName
import java.math.BigDecimal

/** Read-only detail presentation backed by the tenant-scoped catalogue cache. */
class ItemDetailsFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = requireArguments()
        val name = args.getString(ARG_NAME).orEmpty()
        val kind = args.getString(ARG_KIND).orEmpty()
        val unit = args.getString(ARG_UNIT).orEmpty()
        val stock = if (args.containsKey(ARG_STOCK)) args.getInt(ARG_STOCK) else null

        b.header.headerTitle.setText(R.string.item_details_title)
        b.header.headerSubtitle.text = displayName(name)

        val summary = Sections.section(b.pageBody, getString(R.string.item_details_summary))
        Sections.row(
            summary,
            if (kind == "service") R.drawable.ic_nav_sell else R.drawable.ic_nav_stock,
            displayName(name),
            ItemDetailsPolicy.kindLabel(kind),
            getString(
                R.string.item_price,
                BigDecimal.valueOf(args.getInt(ARG_PRICE).toLong(), 2).toPlainString(),
            ),
        )

        val inventory = Sections.section(b.pageBody, getString(R.string.item_details_inventory))
        Sections.row(
            inventory,
            R.drawable.ic_nav_stock,
            getString(R.string.item_details_stock_label),
            ItemDetailsPolicy.stockSummary(kind, stock, unit),
        )
        Sections.row(
            inventory,
            R.drawable.ic_nav_books,
            getString(R.string.item_details_price_basis),
            priceBasis(args.getString(ARG_PRICE_MODE)),
        )
        Sections.row(
            inventory,
            R.drawable.ic_nav_books,
            getString(R.string.item_details_gst),
            ItemDetailsPolicy.gstRateLabel(args.getInt(ARG_GST_BPS)),
        )

        val identifiers = Sections.section(b.pageBody, getString(R.string.item_details_identifiers))
        Sections.row(identifiers, null, getString(R.string.item_detail_id, args.getString(ARG_ID).orEmpty()))
        args.getString(ARG_CODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_details_code, it))
        }
        args.getString(ARG_BARCODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_detail_barcode, it))
        }
        args.getString(ARG_TAX_CODE)?.takeIf { it.isNotBlank() }?.let {
            Sections.row(identifiers, null, getString(R.string.item_detail_tax_code, it))
        }
        Sections.row(
            identifiers,
            R.drawable.ic_cloud,
            getString(R.string.item_details_cache_note),
            getString(R.string.stock_cache_scope),
        )
    }

    private fun priceBasis(mode: String?): String = when (mode) {
        "inclusive" -> getString(R.string.item_price_inclusive)
        "exclusive" -> getString(R.string.item_price_exclusive)
        else -> getString(R.string.item_price_shop_default)
    }

    companion object {
        private const val ARG_ID = "item_id"
        private const val ARG_NAME = "item_name"
        private const val ARG_KIND = "item_kind"
        private const val ARG_PRICE = "item_price"
        private const val ARG_STOCK = "item_stock"
        private const val ARG_UNIT = "item_unit"
        private const val ARG_GST_BPS = "item_gst_bps"
        private const val ARG_PRICE_MODE = "item_price_mode"
        private const val ARG_CODE = "item_code"
        private const val ARG_BARCODE = "item_barcode"
        private const val ARG_TAX_CODE = "item_tax_code"

        fun newInstance(item: com.example.pos.data.ProductEntity) = ItemDetailsFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_ID, item.id)
                putString(ARG_NAME, item.name)
                putString(ARG_KIND, item.kind)
                putInt(ARG_PRICE, item.pricePaise)
                item.stock?.let { putInt(ARG_STOCK, it) }
                putString(ARG_UNIT, item.unit)
                putInt(ARG_GST_BPS, item.gstRateBps)
                putString(ARG_PRICE_MODE, item.priceMode)
                putString(ARG_CODE, item.code)
                putString(ARG_BARCODE, item.barcode)
                putString(ARG_TAX_CODE, item.taxCode)
            }
        }
    }
}
