package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import androidx.annotation.StringRes
import com.example.pos.R
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Service workspace (Phase 3). Presents the service master, rate cards,
 * projects and timesheets as a truthful access boundary.
 *
 * Managing any of this is admin / inventory-write master data on the server,
 * and an admin credential is never compiled into the APK, so — like the Books
 * tab — it shows "secure sign-in required" until server-side user sign-in
 * exists. The one thing a till-only build can do is browse the service items
 * already cached in the Stock catalogue, so that row is a real capability.
 *
 * This screen reads and presents only. It never posts: Phase 3 billing / WIP /
 * revenue recognition is a separate, unbuilt slice.
 */
class ServicesFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    // No server-side user sign-in exists yet; only the two shared tokens. The
    // policy still takes this flag so the rows flip to capabilities with no copy
    // change once sign-in ships.
    private val signedIn = false

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.services_title)
        b.header.headerSubtitle.setText(R.string.services_subtitle)

        if (serviceWorkspaceReadOnly(signedIn)) {
            val access = Sections.section(b.pageBody, getString(R.string.services_section_access))
            Sections.empty(
                access,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.signin_required_body),
            )
        }

        val apiConfigured = PosApi.configured

        val catalogue = Sections.section(b.pageBody, getString(R.string.services_section_catalogue))
        accessRow(
            catalogue,
            ServiceWorkspaceRow.CACHED_SERVICES,
            R.string.services_row_cached,
            R.string.services_row_cached_hint,
            apiConfigured,
        )

        val master = Sections.section(b.pageBody, getString(R.string.services_section_master))
        accessRow(master, ServiceWorkspaceRow.RATE_CARDS, R.string.services_row_rate_cards, R.string.services_row_rate_cards_hint, apiConfigured)
        accessRow(master, ServiceWorkspaceRow.PROJECTS, R.string.services_row_projects, R.string.services_row_projects_hint, apiConfigured)
        accessRow(master, ServiceWorkspaceRow.TIMESHEETS, R.string.services_row_timesheets, R.string.services_row_timesheets_hint, apiConfigured)
    }

    private fun accessRow(
        container: LinearLayout,
        row: ServiceWorkspaceRow,
        @StringRes title: Int,
        @StringRes hint: Int,
        apiConfigured: Boolean,
    ) {
        val access = serviceRowAccess(row, signedIn, apiConfigured)
        val icon = when (access) {
            ServiceAccess.CAPABILITY -> R.drawable.ic_info
            ServiceAccess.SECURE_SIGN_IN -> R.drawable.ic_lock
            ServiceAccess.CONFIGURE -> R.drawable.ic_cloud
        }
        Sections.row(container, icon, getString(title), getString(hint)) {
            val detail = when (access) {
                ServiceAccess.CAPABILITY -> getString(R.string.services_access_capability_body)
                ServiceAccess.SECURE_SIGN_IN -> getString(R.string.signin_required_body)
                ServiceAccess.CONFIGURE -> getString(R.string.services_access_configure_body)
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(getString(hint) + "\n\n" + detail)
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }
}
