package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import android.text.InputType
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.net.PosApi
import com.example.pos.ui.formatMoney
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Company-scoped instrument register. Clearing posts its ledger transfer through the Worker. */
class ChequesFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(
    com.example.pos.databinding.FragmentPageBinding::inflate,
) {
    private var loadGeneration = 0
    private var selectedStatus: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.cheques_title)
        b.header.headerSubtitle.setText(R.string.cheques_subtitle)
        configurePullToRefresh(b.root) { loadCheques() }
        loadCheques()
    }

    private fun loadCheques() {
        val request = ++loadGeneration
        b.pageBody.removeAllViews()
        Sections.loading(b.pageBody, getString(R.string.cheques_loading_title), getString(R.string.cheques_loading_body))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    ChequeRegisterLoadPolicy.load(
                        fetchCheques = { PosApi.fetchCheques(status = selectedStatus) },
                        fetchAccounts = { PosApi.fetchBankAccounts() },
                    )
                }
                val cheques = loaded.cheques
                val accounts = loaded.accounts
                if (!isAdded || request != loadGeneration) return@launch
                b.pageBody.removeAllViews()
                if (cheques == null) {
                    showLoadError()
                    return@launch
                }
                renderFilters()
                if (cheques.isEmpty()) {
                    Sections.empty(
                        b.pageBody,
                        R.drawable.ic_nav_books,
                        getString(R.string.cheques_empty_title),
                        getString(R.string.cheques_empty_body),
                    )
                    return@launch
                }
                val rows = Sections.section(b.pageBody, getString(R.string.cheques_list_title))
                cheques.forEach { cheque ->
                    val direction = if (cheque.direction == "received") {
                        getString(R.string.cheques_received)
                    } else getString(R.string.cheques_issued)
                    val status = if (cheque.status == "cleared") {
                        getString(R.string.cheques_cleared_on, cheque.clearedOn.orEmpty())
                    } else getString(R.string.cheques_pending)
                    val subtitle = getString(
                        R.string.cheques_row_subtitle,
                        direction,
                        cheque.instrumentLast4,
                        cheque.bankName,
                        cheque.instrumentDate,
                        formatMoney(cheque.amountPaise),
                    )
                    Sections.row(
                        rows,
                        R.drawable.ic_nav_books,
                        getString(R.string.cheques_number_masked, cheque.instrumentLast4),
                        subtitle,
                        status,
                        onClick = if (cheque.status == "pending") {
                            {
                                if (accounts == null) {
                                    MaterialAlertDialogBuilder(requireContext())
                                        .setMessage(R.string.cheques_bank_load_error)
                                        .setPositiveButton(R.string.cheques_retry) { _, _ -> loadCheques() }
                                        .setNegativeButton(R.string.close, null)
                                        .show()
                                } else {
                                    showClearDialog(cheque, accounts.filter { it.active })
                                }
                            }
                        } else null,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isAdded || request != loadGeneration) return@launch
                showLoadError()
            } finally {
                if (request == loadGeneration) finishPullToRefresh()
            }
        }
    }

    private fun showLoadError() {
        b.pageBody.removeAllViews()
        Sections.empty(
            b.pageBody,
            R.drawable.ic_cloud,
            getString(R.string.cheques_load_error_title),
            getString(R.string.cheques_load_error_body),
        )
        b.pageBody.addView(MaterialButton(requireContext()).apply {
            setText(R.string.cheques_retry)
            setOnClickListener { loadCheques() }
        })
    }

    private fun renderFilters() {
        val filters = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.HORIZONTAL
            val choices = listOf(
                null to R.string.cheques_filter_all,
                "pending" to R.string.cheques_filter_pending,
                "cleared" to R.string.cheques_filter_cleared,
            )
            choices.forEach { (status, label) ->
                addView(MaterialButton(context).apply {
                    setText(label)
                    isCheckable = false
                    setOnClickListener {
                        if (selectedStatus != status) {
                            selectedStatus = status
                            loadCheques()
                        }
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        b.pageBody.addView(filters, 0)
    }

    private fun showClearDialog(
        cheque: PosApi.ChequeInstrument,
        accounts: List<PosApi.BankAccount>,
    ) {
        if (accounts.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setMessage(R.string.cheques_no_active_bank)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val date = EditText(requireContext()).apply {
            hint = getString(R.string.cheques_clearance_date)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
        }
        val accountPicker = Spinner(requireContext()).apply {
            adapter = ArrayAdapter(
                requireContext(),
                android.R.layout.simple_spinner_dropdown_item,
                accounts.map { it.accountName + it.bankName?.let { bank -> " · $bank" }.orEmpty() },
            )
        }
        val form = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 8, 48, 0)
            addView(accountPicker)
            addView(date)
        }
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(getString(R.string.cheques_clear_title, cheque.instrumentLast4))
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.cheques_clear_action, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val clearedOn = date.text?.toString()?.trim().orEmpty()
                if (!validDate(clearedOn)) {
                    date.error = getString(R.string.finance_error_date)
                    return@setOnClickListener
                }
                dialog.dismiss()
                clear(cheque, accounts[accountPicker.selectedItemPosition].id, clearedOn)
            }
        }
        dialog.show()
    }

    private fun clear(cheque: PosApi.ChequeInstrument, accountId: String, date: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = ChequeClearRequestPolicy.execute {
                withContext(Dispatchers.IO) {
                    PosApi.clearCheque(cheque.id, accountId, date)
                }
            }
            if (!isAdded) return@launch
            when (result) {
                PosApi.WriteResult.Ok -> {
                    Sections.success(b.root, getString(R.string.cheques_clear_success))
                    loadCheques()
                }
                is PosApi.WriteResult.Rejected -> Toast.makeText(
                    requireContext(),
                    result.message,
                    Toast.LENGTH_LONG,
                ).show()
                PosApi.WriteResult.NetworkError -> Toast.makeText(
                    requireContext(),
                    R.string.cheques_network_error,
                    Toast.LENGTH_LONG,
                ).show()
                PosApi.WriteResult.NotSignedIn -> Toast.makeText(
                    requireContext(),
                    R.string.cheques_sign_in_required,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun validDate(value: String): Boolean = runCatching {
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
        format.parse(value)?.let { format.format(it) == value } == true
    }.getOrDefault(false)
}
