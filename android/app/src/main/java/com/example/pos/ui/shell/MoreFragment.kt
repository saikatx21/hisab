package com.example.pos.ui.shell

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.example.pos.BuildConfig
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.customer.CustomerLookupFailure
import com.example.pos.customer.CustomerLookupResult
import com.example.pos.databinding.ItemListRowBinding
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.sync.SyncWorker
import com.example.pos.ui.ThemeDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings and app information. Only the display preference is persisted here. */
class MoreFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {
    private var customerDialog: AlertDialog? = null
    private var customerJob: Job? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.more_title)
        b.header.headerSubtitle.setText(R.string.more_subtitle)

        val themeManager = shell.themeManager
        val display = Sections.section(b.pageBody, getString(R.string.more_section_display))
        Sections.row(
            display,
            R.drawable.ic_palette,
            getString(R.string.theme_dialog_title),
            themeManager.getThemeDisplayName(themeManager.themeMode),
        ) { ThemeDialog(requireContext(), themeManager).show() }

        val connection = Sections.section(b.pageBody, getString(R.string.more_section_connection))
        Sections.row(
            connection,
            R.drawable.ic_cloud,
            getString(R.string.more_server),
            getString(
                if (PosApi.configured) R.string.more_server_configured
                else R.string.more_server_not_configured
            ),
        ) { showConnectionDetails() }

        val account = Sections.section(b.pageBody, getString(R.string.more_section_account))
        lateinit var accountRow: ItemListRowBinding
        accountRow = Sections.row(
            account,
            R.drawable.ic_lock,
            if (PosApi.signedIn) getString(R.string.more_signed_in, PosApi.currentUsername.orEmpty())
            else getString(R.string.more_sign_in),
            if (PosApi.signedIn) getString(R.string.more_signed_in_hint, PosApi.currentRole.orEmpty())
            else getString(R.string.more_sign_in_hint),
        ) { showAccountAction(accountRow = accountRow) }

        val workspace = Sections.section(b.pageBody, getString(R.string.more_section_workspace))
        lateinit var entityRow: ItemListRowBinding
        entityRow = Sections.row(
            workspace,
            R.drawable.ic_nav_stock,
            PosApi.selectedEntityName?.let { getString(R.string.more_selected_entity, it) }
                ?: getString(R.string.more_select_entity),
            if (PosApi.selectedEntityName != null) getString(R.string.more_selected_entity_hint)
            else getString(R.string.more_select_entity_hint),
        ) { showEntityPicker(entityRow) }

        val parties = Sections.section(b.pageBody, getString(R.string.more_section_parties))
        Sections.row(
            parties,
            R.drawable.ic_lock,
            getString(R.string.parties_title),
            getString(R.string.parties_subtitle),
        ) { showPartyAccess() }

        val services = Sections.section(b.pageBody, getString(R.string.more_section_services))
        Sections.row(
            services,
            R.drawable.ic_nav_stock,
            getString(R.string.services_title),
            getString(R.string.services_subtitle),
        ) { shell.openServices() }

        val about = Sections.section(b.pageBody, getString(R.string.more_section_about))
        Sections.row(
            about,
            R.drawable.ic_info,
            getString(R.string.app_name),
            getString(R.string.more_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
        )
    }

    private fun showPartyAccess() {
        if (customerDialog?.isShowing == true) return
        val content = DialogPartyAccessBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.close, null)
            .setNeutralButton(R.string.customer_lookup_refresh, null)
            .create()

        fun loadCustomers() {
            if (customerJob?.isActive == true) return
            val request = PosApi.customerLookupRequest()
            dialog.setTitle(request.entityName?.let { getString(R.string.customer_lookup_entity_title, it) }
                ?: getString(R.string.parties_dialog_title))
            content.partyDialogCustomers.adapter = null
            content.partyDialogCustomers.isVisible = false
            content.partyDialogBody.setText(R.string.parties_dialog_body)
            val refresh = dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL)
            refresh.isEnabled = false
            customerJob = viewLifecycleOwner.lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { PosApi.fetchCustomers(request) }
                if (!isAdded || !dialog.isShowing) return@launch
                refresh.isEnabled = true
                if (!PosApi.isCustomerLookupCurrent(request)) {
                    content.partyDialogBody.setText(R.string.customer_lookup_session_changed)
                    return@launch
                }
                when (result) {
                    is CustomerLookupResult.Loaded -> {
                        content.partyDialogBody.setText(if (result.customers.isEmpty())
                            R.string.customer_lookup_empty else R.string.customer_lookup_ready)
                        content.partyDialogCustomers.adapter = ArrayAdapter(
                            requireContext(), android.R.layout.simple_list_item_1,
                            result.customers.map { getString(R.string.customer_lookup_row, it.name, it.code) },
                        )
                        content.partyDialogCustomers.isVisible = result.customers.isNotEmpty()
                    }
                    is CustomerLookupResult.Failed -> content.partyDialogBody.setText(when (result.reason) {
                        CustomerLookupFailure.SIGN_IN_REQUIRED -> R.string.customer_lookup_sign_in
                        CustomerLookupFailure.ENTITY_REQUIRED -> R.string.customer_lookup_entity_required
                        CustomerLookupFailure.FORBIDDEN -> R.string.customer_lookup_forbidden
                        CustomerLookupFailure.UNAVAILABLE -> R.string.customer_lookup_unavailable
                        CustomerLookupFailure.CONNECTION -> R.string.customer_lookup_connection
                        CustomerLookupFailure.SERVER_ERROR -> R.string.customer_lookup_server_error
                        CustomerLookupFailure.INVALID_RESPONSE -> R.string.customer_lookup_invalid_response
                        CustomerLookupFailure.SESSION_CHANGED -> R.string.customer_lookup_session_changed
                    })
                }
            }
        }

        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener { loadCustomers() }
            loadCustomers()
        }
        dialog.setOnDismissListener {
            content.partyDialogCustomers.adapter = null
            content.partyDialogBody.text = ""
            if (customerDialog === dialog) {
                customerJob?.cancel()
                customerJob = null
                customerDialog = null
            }
        }
        customerDialog = dialog
        dialog.show()
    }

    override fun onStop() {
        // Do not retain customer rows behind logout/entity changes or in the
        // background. Reopening always checks the current server session again.
        customerDialog?.dismiss()
        super.onStop()
    }

    override fun onDestroyView() {
        customerDialog?.dismiss()
        customerJob?.cancel()
        customerJob = null
        super.onDestroyView()
    }

    private fun showAccountAction(accountRow: ItemListRowBinding) {
        if (PosApi.signedIn) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.auth_sign_out_title)
                .setMessage(R.string.auth_sign_out_body)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.auth_sign_out) { _, _ ->
                    val host = requireActivity()
                    lifecycleScope.launch(Dispatchers.IO) {
                        PosApi.logout()
                        host.runOnUiThread { if (!host.isFinishing) host.recreate() }
                    }
                }
                .show()
        } else {
            showLogin(accountRow)
        }
    }

    private fun showLogin(accountRow: ItemListRowBinding) {
        val padding = (24 * resources.displayMetrics.density).toInt()
        val form = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
        }
        val username = EditText(requireContext()).apply {
            hint = getString(R.string.auth_username_hint)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
        }
        val password = EditText(requireContext()).apply {
            hint = getString(R.string.auth_password_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        form.addView(username, LinearLayout.LayoutParams(-1, -2))
        form.addView(password, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = (8 * resources.displayMetrics.density).toInt()
        })

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.auth_dialog_title)
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.auth_sign_in, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val error = SessionAuthPolicy.validate(username.text.toString(), password.text.toString())
                if (error != null) {
                    username.error = error
                    return@setOnClickListener
                }
                val positive = dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE)
                positive.isEnabled = false
                positive.text = getString(R.string.auth_signing_in)
                lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) {
                        PosApi.login(username.text.toString(), password.text.toString())
                    }
                    if (!isAdded) return@launch
                    if (session == null) {
                        positive.isEnabled = true
                        positive.text = getString(R.string.auth_sign_in)
                        password.error = getString(R.string.auth_sign_in_failed)
                    } else {
                        dialog.dismiss()
                        accountRow.rowTitle.text = getString(R.string.more_signed_in, session.username)
                        accountRow.rowSubtitle.text = getString(R.string.more_signed_in_hint, session.role)
                        if (session.entities.size == 1) {
                            val host = requireActivity()
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) { PosApi.selectEntity(session.entities.first().id) }
                                if (isAdded && !host.isFinishing) host.recreate()
                            }
                        } else {
                            showEntityPicker(accountRow)
                        }
                        android.widget.Toast.makeText(
                            requireContext(),
                            getString(R.string.auth_signed_in_message, session.username),
                            android.widget.Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
        dialog.show()
        username.requestFocus()
    }

    private fun showEntityPicker(row: ItemListRowBinding) {
        if (!PosApi.signedIn) {
            showLogin(row)
            return
        }
        val entities = PosApi.entities
        if (entities.isEmpty()) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.auth_entity_picker_title)
                .setMessage(R.string.auth_no_entities)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val selected = entities.indexOfFirst { it.id == PosApi.selectedEntityId }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.auth_entity_picker_title)
            .setSingleChoiceItems(entities.map { it.legalName }.toTypedArray(), selected) { dialog, which ->
                dialog.dismiss()
                val entity = entities[which]
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { PosApi.selectEntity(entity.id) }
                    if (!isAdded) return@launch
                    if (result == null) {
                        android.widget.Toast.makeText(requireContext(), R.string.auth_entity_selection_failed, android.widget.Toast.LENGTH_LONG).show()
                        // A lost response leaves the local context unselected;
                        // do not keep displaying the previous entity's label.
                        requireActivity().recreate()
                    } else {
                        SyncWorker.enqueue(requireContext())
                        requireActivity().recreate()
                    }
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun showConnectionDetails() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.more_server)
            .setMessage(
                getString(
                    if (PosApi.configured) {
                        R.string.more_connection_configured_body
                    } else {
                        R.string.more_connection_not_configured_body
                    },
                ),
            )
            .setPositiveButton(R.string.close, null)
            .show()
    }
}
