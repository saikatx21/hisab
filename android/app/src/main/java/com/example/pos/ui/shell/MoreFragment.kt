package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import com.example.pos.BuildConfig
import com.example.pos.R
import com.example.pos.databinding.DialogPartyAccessBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.ui.ThemeDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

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
