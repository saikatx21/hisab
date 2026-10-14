package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.pos.BuildConfig
import com.example.pos.R
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.databinding.DialogLoginBinding
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.ThemeDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Settings and app information. Only the display preference is persisted here. */
class MoreFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    private var signedInUser: String? = null

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.more_title)
        b.header.headerSubtitle.setText(R.string.more_subtitle)
        render()
    }

    /** Rebuild the page body so the account row reflects the current state. */
    private fun render() {
        b.pageBody.removeAllViews()

        val themeManager = shell.themeManager
        val display = Sections.section(b.pageBody, getString(R.string.more_section_display))
        Sections.row(
            display,
            R.drawable.ic_palette,
            getString(R.string.theme_dialog_title),
            themeManager.getThemeDisplayName(themeManager.themeMode),
        ) { ThemeDialog(requireContext(), themeManager).show() }

        val account = Sections.section(b.pageBody, getString(R.string.more_section_account))
        val user = signedInUser
        Sections.row(
            account,
            R.drawable.ic_lock,
            getString(R.string.login_title),
            if (user != null) getString(R.string.login_signed_in, user, "session")
            else getString(R.string.login_signed_out),
        ) { if (user != null) confirmSignOut() else showLogin() }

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

    private fun showLogin() {
        if (!PosApi.configured) {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.login_title)
                .setMessage(R.string.login_not_configured)
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }
        val content = DialogLoginBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.login_title)
            .setView(content.root)
            .setPositiveButton(R.string.login_action, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val username = content.loginUsername.text?.toString()?.trim().orEmpty()
                val password = content.loginPassword.text?.toString().orEmpty()
                val problem = SessionAuthPolicy.validate(username, password)
                if (problem != null) {
                    content.loginStatus.visibility = View.VISIBLE
                    content.loginStatus.text = problem
                    return@setOnClickListener
                }
                content.loginStatus.visibility = View.VISIBLE
                content.loginStatus.setText(R.string.login_in_progress)
                viewLifecycleOwner.lifecycleScope.launch {
                    val session = withContext(Dispatchers.IO) { PosApi.login(username, password) }
                    if (session != null) {
                        signedInUser = session.username
                        Toast.makeText(
                            requireContext(),
                            getString(R.string.login_success, session.username),
                            Toast.LENGTH_SHORT,
                        ).show()
                        dialog.dismiss()
                        render()
                    } else {
                        content.loginStatus.setText(R.string.login_failed)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmSignOut() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.login_title)
            .setMessage(getString(R.string.login_signed_in, signedInUser ?: "", "session"))
            .setPositiveButton(R.string.login_signout_action) { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    withContext(Dispatchers.IO) { PosApi.logout() }
                    signedInUser = null
                    Toast.makeText(requireContext(), R.string.login_signed_out_toast, Toast.LENGTH_SHORT).show()
                    render()
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun showPartyAccess() {
        val content = DialogPartyAccessBinding.inflate(layoutInflater)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_dialog_title)
            .setView(content.root)
            .setPositiveButton(R.string.close, null)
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
