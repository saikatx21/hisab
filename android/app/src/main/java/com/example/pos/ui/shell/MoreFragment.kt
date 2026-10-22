package com.example.pos.ui.shell

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import com.example.pos.BuildConfig
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.databinding.ItemListRowBinding
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.sync.SyncWorker
import com.example.pos.ui.ThemeDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings and app information. Only the display preference is persisted here. */
class MoreFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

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
        val content = DialogPartyAccessBinding.inflate(layoutInflater)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.close, null)
            .show()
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
