package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.data.ProductEntity
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.databinding.DialogItemCreateBinding
import com.example.pos.net.PosApi
import com.example.pos.item.ItemDetailsPolicy
import com.example.pos.ui.displayName
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Item detail and master-data controls backed by the tenant-scoped catalogue. */
class ItemDetailsFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = requireArguments()
        val name = args.getString(ARG_NAME).orEmpty()
        val kind = args.getString(ARG_KIND).orEmpty()
        val unit = args.getString(ARG_UNIT).orEmpty()
        val stock = if (args.containsKey(ARG_STOCK)) args.getInt(ARG_STOCK) else null
        val isActive = args.getBoolean(ARG_IS_ACTIVE, true)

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

        if (PosApi.configured && PosApi.signedIn && PosApi.canWriteInventory) {
            val manage = Sections.section(b.pageBody, getString(R.string.item_manage_section))
            Sections.row(manage, R.drawable.ic_nav_stock, getString(R.string.item_edit_action), displayName(name)) {
                showEdit(args)
            }
            val actionTitle = getString(if (isActive) R.string.item_delete_action else R.string.item_activate_action)
            val actionHint = getString(if (isActive) R.string.item_delete_confirm_message else R.string.item_active_confirm_message)
            Sections.row(manage, R.drawable.ic_nav_stock, actionTitle, actionHint) {
                confirmActiveChange(args.getString(ARG_ID).orEmpty(), isActive)
            }
        }
    }

    private fun showEdit(args: Bundle) {
        val content = DialogItemCreateBinding.inflate(layoutInflater)
        val id = args.getString(ARG_ID).orEmpty()
        val kind = args.getString(ARG_KIND).orEmpty()
        content.itemId.setText(id)
        content.itemId.isEnabled = false
        content.itemKind.setText(kind, false)
        content.itemKind.isEnabled = false
        content.itemName.setText(args.getString(ARG_NAME).orEmpty())
        content.itemPrice.setText(BigDecimal.valueOf(args.getInt(ARG_PRICE).toLong(), 2).toPlainString())
        content.itemTaxCode.setText(args.getString(ARG_TAX_CODE).orEmpty())
        content.itemCode.setText(args.getString(ARG_CODE).orEmpty())
        content.itemBarcode.setText(args.getString(ARG_BARCODE).orEmpty())

        val rates = listOf(0 to "0%", 25 to "0.25%", 300 to "3%", 500 to "5%", 1200 to "12%", 1800 to "18%", 2800 to "28%")
        content.itemGstRate.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, rates.map { it.second }))
        content.itemGstRate.setText(rates.firstOrNull { it.first == args.getInt(ARG_GST_BPS) }?.second ?: "0%", false)
        val units = listOf("PCS", "KGS", "GMS", "LTR", "MLT", "MTR", "BOX", "PAC", "BAG", "DOZ", "BTL", "TUB", "SET", "PRS", "NOS", "NA")
        content.itemUnit.setAdapter(ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, units))
        content.itemUnit.setText(args.getString(ARG_UNIT).orEmpty(), false)

        // These fields affect opening stock or metadata not present in this
        // detail projection; they belong in dedicated stock/import flows.
        listOf(content.itemPurchasePrice, content.itemOpeningStockQty, content.itemMinimumStockQty,
            content.itemLocation, content.itemDiscountType, content.itemSaleDiscount, content.itemTaxInclusive)
            .forEach(::hideField)
        content.itemStatus.visibility = View.GONE

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.item_edit_title)
            .setView(content.root)
            .setPositiveButton(R.string.item_save_action, null)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = content.itemName.text?.toString().orEmpty().trim()
                val pricePaise = parsePricePaise(content.itemPrice.text?.toString())
                val rate = rates.firstOrNull { it.second == content.itemGstRate.text?.toString() }?.first
                val selectedUnit = content.itemUnit.text?.toString().orEmpty()
                if (name.isBlank() || pricePaise == null || rate == null || selectedUnit !in units) {
                    content.itemStatus.visibility = View.VISIBLE
                    content.itemStatus.setText(R.string.item_edit_invalid)
                    return@setOnClickListener
                }
                val fields = JSONObject()
                    .put("name", name)
                    .put("price", pricePaise)
                    .put("gst_rate_bps", rate)
                    .put("unit", selectedUnit)
                val taxCode = content.itemTaxCode.text?.toString().orEmpty().trim()
                if (taxCode.isNotBlank()) fields.put("tax_code", taxCode)
                val code = content.itemCode.text?.toString().orEmpty().trim()
                if (code.isNotBlank()) fields.put("code", code)
                val barcode = content.itemBarcode.text?.toString().orEmpty().trim()
                if (barcode.isNotBlank()) fields.put("barcode", barcode)

                content.itemStatus.visibility = View.VISIBLE
                content.itemStatus.setText(R.string.item_edit_saving)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.updateItem(id, fields) }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            dialog.dismiss()
                            android.widget.Toast.makeText(requireContext(), R.string.item_edit_saved, android.widget.Toast.LENGTH_SHORT).show()
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        }
                        is PosApi.WriteResult.NotSignedIn -> content.itemStatus.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError -> content.itemStatus.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected -> content.itemStatus.text = getString(R.string.item_edit_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmActiveChange(id: String, isActive: Boolean) {
        val activate = !isActive
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(if (activate) R.string.item_active_confirm_title else R.string.item_delete_confirm_title)
            .setMessage(if (activate) R.string.item_active_confirm_message else R.string.item_delete_confirm_message)
            .setPositiveButton(if (activate) R.string.item_activate_action else R.string.item_delete_action) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.setItemActive(id, activate) }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            android.widget.Toast.makeText(requireContext(), R.string.item_active_updated, android.widget.Toast.LENGTH_SHORT).show()
                            requireActivity().onBackPressedDispatcher.onBackPressed()
                        }
                        is PosApi.WriteResult.NotSignedIn -> android.widget.Toast.makeText(requireContext(), R.string.parties_not_signed_in, android.widget.Toast.LENGTH_LONG).show()
                        is PosApi.WriteResult.NetworkError -> android.widget.Toast.makeText(requireContext(), R.string.parties_network_error, android.widget.Toast.LENGTH_LONG).show()
                        is PosApi.WriteResult.Rejected -> android.widget.Toast.makeText(requireContext(), getString(R.string.item_active_failed, result.message), android.widget.Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun hideField(field: View) {
        ((field.parent as? View)?.parent as? View)?.visibility = View.GONE
    }

    private fun parsePricePaise(text: String?): Int? {
        val amount = text?.trim()?.toBigDecimalOrNull() ?: return null
        if (amount.signum() < 0) return null
        return runCatching {
            val paise = amount.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact()
            paise.takeIf { it <= 100_000_000L }?.toInt()
        }.getOrNull()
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
        private const val ARG_IS_ACTIVE = "item_is_active"

        fun newInstance(item: ProductEntity, isActive: Boolean = true) = ItemDetailsFragment().apply {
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
                putBoolean(ARG_IS_ACTIVE, isActive)
            }
        }
    }
}
