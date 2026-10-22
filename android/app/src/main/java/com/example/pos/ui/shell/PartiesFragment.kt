package com.example.pos.ui.shell

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.example.pos.R
import com.example.pos.databinding.DialogPartyCreateBinding
import com.example.pos.databinding.FragmentPageBinding
import com.example.pos.net.PosApi
import com.example.pos.party.PartyPolicy
import com.example.pos.ui.displayName
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Party master screen. Reached from More → Parties (pushed over the shell, like
 * the services workspace). Party data is admin.all on the server, so this is
 * usable only when signed in as owner/admin; otherwise it shows the same
 * truthful secure-sign-in state the old dialog showed.
 */
class PartiesFragment : BindingFragment<FragmentPageBinding>(FragmentPageBinding::inflate) {

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        b.header.headerTitle.setText(R.string.parties_title)
        b.header.headerSubtitle.setText(R.string.parties_screen_subtitle)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    private fun render() {
        b.pageBody.removeAllViews()

        if (!PosApi.configured || !PosApi.signedIn || !PosApi.isAdmin) {
            val access = Sections.section(b.pageBody, getString(R.string.parties_section_access))
            Sections.empty(
                access,
                R.drawable.ic_lock,
                getString(R.string.signin_required_title),
                getString(R.string.parties_requires_admin),
            )
            return
        }

        val actions = Sections.section(b.pageBody, getString(R.string.parties_section_manage))
        Sections.row(
            actions,
            R.drawable.ic_nav_stock,
            getString(R.string.parties_new),
            getString(R.string.parties_new_hint),
        ) { showCreate() }

        val list = Sections.section(b.pageBody, getString(R.string.parties_section_list))
        Sections.empty(list, R.drawable.ic_cloud, getString(R.string.loading_title), getString(R.string.parties_loading))
        viewLifecycleOwner.lifecycleScope.launch {
            val parties = withContext(Dispatchers.IO) { PosApi.fetchParties() }
            if (!isAdded) return@launch
            list.removeAllViews()
            when {
                parties == null -> Sections.empty(
                    list, R.drawable.ic_cloud,
                    getString(R.string.parties_load_failed_title),
                    getString(R.string.parties_load_failed_body),
                )
                parties.isEmpty() -> Sections.empty(
                    list, R.drawable.ic_nav_stock,
                    getString(R.string.parties_empty_title),
                    getString(R.string.parties_empty_body),
                )
                else -> parties.forEach { p ->
                    val typeLabel = getString(
                        if (p.partyType == "supplier") R.string.party_type_supplier
                        else R.string.party_type_customer
                    )
                    val subtitle = buildString {
                        append(p.code).append(" · ").append(typeLabel)
                        p.phone?.let { append(" · ").append(it) }
                    }
                    Sections.row(list, R.drawable.ic_nav_stock, displayName(p.name), subtitle)
                }
            }
        }
    }

    private fun showCreate() {
        val content = DialogPartyCreateBinding.inflate(layoutInflater)
        var type = PartyPolicy.PartyType.CUSTOMER
        content.partyCustomer.isChecked = true
        content.partyType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            type = if (checkedId == R.id.party_supplier) PartyPolicy.PartyType.SUPPLIER
            else PartyPolicy.PartyType.CUSTOMER
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.parties_new)
            .setView(content.root)
            .setPositiveButton(R.string.parties_create_action, null) // set below to keep open on error
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val code = content.partyCode.text?.toString().orEmpty()
                val name = content.partyName.text?.toString().orEmpty()
                val gstin = content.partyGstin.text?.toString().orEmpty()
                val phone = content.partyPhone.text?.toString().orEmpty()

                val problem = PartyPolicy.validate(code, name, gstin)
                if (problem != null) {
                    content.partyStatus.visibility = View.VISIBLE
                    content.partyStatus.text = problem
                    return@setOnClickListener
                }
                content.partyStatus.visibility = View.VISIBLE
                content.partyStatus.setText(R.string.parties_creating)
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        PosApi.createParty(code, name, type, gstin, phone)
                    }
                    when (result) {
                        is PosApi.WriteResult.Ok -> {
                            Toast.makeText(requireContext(), R.string.parties_created, Toast.LENGTH_SHORT).show()
                            dialog.dismiss()
                            render() // reload the list
                        }
                        is PosApi.WriteResult.NotSignedIn ->
                            content.partyStatus.setText(R.string.parties_not_signed_in)
                        is PosApi.WriteResult.NetworkError ->
                            content.partyStatus.setText(R.string.parties_network_error)
                        is PosApi.WriteResult.Rejected ->
                            content.partyStatus.text = getString(R.string.parties_create_failed, result.message)
                    }
                }
            }
        }
        dialog.show()
    }
}
