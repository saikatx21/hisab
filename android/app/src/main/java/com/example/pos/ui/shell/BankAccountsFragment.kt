package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.net.PosApi
import com.example.pos.ui.displayName
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Company-scoped account directory; balances remain in the bank register report. */
class BankAccountsFragment : BindingFragment<com.example.pos.databinding.FragmentPageBinding>(
    com.example.pos.databinding.FragmentPageBinding::inflate,
) {
    private var loadGeneration = 0

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.bank_accounts_title)
        b.header.headerSubtitle.setText(R.string.bank_accounts_subtitle)
        configurePullToRefresh(b.root) { loadAccounts() }
        loadAccounts()
    }

    private fun loadAccounts() {
        val request = ++loadGeneration
        b.pageBody.removeAllViews()
        Sections.empty(
            b.pageBody,
            R.drawable.ic_nav_books,
            getString(R.string.bank_accounts_loading_title),
            getString(R.string.bank_accounts_loading),
        )
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val accounts = withContext(Dispatchers.IO) { PosApi.fetchBankAccounts() }
                if (!isAdded || request != loadGeneration) return@launch
                b.pageBody.removeAllViews()
                when {
                    accounts == null -> showLoadError()
                    accounts.isEmpty() -> Sections.empty(
                        b.pageBody,
                        R.drawable.ic_nav_books,
                        getString(R.string.dashboard_no_bank_activity_title),
                        getString(R.string.dashboard_no_bank_activity_body),
                    )
                    else -> {
                        val rows = Sections.section(b.pageBody, getString(R.string.bank_accounts_title))
                        accounts.forEach { account ->
                            val bankName = account.bankName?.let(::displayName)
                            val maskedNumber = BankAccountDisplayPolicy.maskAccountNumber(account.accountNumber)
                            val subtitle = when {
                                bankName != null && maskedNumber != null -> getString(
                                    R.string.bank_accounts_subtitle_with_number,
                                    bankName,
                                    maskedNumber,
                                )
                                bankName != null -> bankName
                                maskedNumber != null -> maskedNumber
                                else -> getString(R.string.bank_accounts_number_unavailable)
                            }
                            Sections.row(
                                rows,
                                R.drawable.ic_nav_books,
                                displayName(account.accountName),
                                subtitle,
                                getString(if (account.active) R.string.bank_accounts_active else R.string.bank_accounts_inactive),
                            )
                        }
                        b.pageBody.addView(MaterialButton(requireContext()).apply {
                            setText(R.string.report_bank_register)
                            setOnClickListener { shell.openBookReport(BookReportKind.BANK_REGISTER) }
                        }, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                        ).apply { setMargins(dp(14), dp(8), dp(14), dp(12)) })
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isAdded && request == loadGeneration) {
                    b.pageBody.removeAllViews()
                    showLoadError()
                }
            } finally {
                if (request == loadGeneration) finishPullToRefresh()
            }
        }
    }

    private fun showLoadError() {
        Sections.empty(
            b.pageBody,
            R.drawable.ic_cloud,
            getString(R.string.bank_accounts_load_failed_title),
            getString(R.string.bank_accounts_load_failed_body),
        )
        b.pageBody.addView(MaterialButton(requireContext()).apply {
            setText(R.string.company_users_retry)
            setOnClickListener { loadAccounts() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(dp(14), dp(8), dp(14), dp(12)) })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
