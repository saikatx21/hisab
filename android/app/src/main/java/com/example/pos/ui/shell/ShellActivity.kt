package com.example.pos.ui.shell

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.pos.BuildConfig
import com.example.pos.MainActivity
import com.example.pos.R
import com.example.pos.net.PosApi
import com.example.pos.security.InactivityLockController
import com.example.pos.security.RootWarningDetector
import com.example.pos.ui.BillPrinter
import com.example.pos.ui.ThemeManager
import com.example.pos.update.ClientUpdate
import com.example.pos.data.PosDb
import com.example.pos.update.UpdateNoticePolicy
import com.example.pos.update.UpdateNoticeStore
import com.example.pos.sync.ReportRefreshWorker
import com.google.android.material.navigation.NavigationBarView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * App shell: bottom navigation on phones, a navigation rail on tablets
 * (layout-sw600dp). Both are NavigationBarView, so one code path drives them.
 *
 * Tabs are presentation only. Nothing here posts, edits or caches financial
 * records; the till (MainActivity) remains the only writer and is unchanged.
 */
class ShellActivity : AppCompatActivity() {

    lateinit var themeManager: ThemeManager
        private set
    private lateinit var nav: NavigationBarView
    private lateinit var tabPrimaryAction: com.google.android.material.button.MaterialButton
    private lateinit var shellTopBar: View
    private lateinit var shellCompanyProfile: View
    private lateinit var shellCompanyName: TextView
    private lateinit var shellCompanyMark: TextView
    private lateinit var shellSyncStatus: android.widget.ImageButton
    private lateinit var inactivityLock: InactivityLockController
    private var companyHeaderRequestGeneration = 0L
    private var companyHeaderRequestInFlight = false
    private var companyHeaderScope: Pair<String?, String?>? = null
    private var openingTill = false
    private var rootWarningShown = false
    private val updateNoticeStore by lazy { UpdateNoticeStore(this) }
    private var updateCheckInFlight = false
    val hasPushedScreen: Boolean get() = supportFragmentManager.backStackEntryCount > 0
    private val unlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::inactivityLock.isInitialized) {
            inactivityLock.onUnlockResult(result.resultCode)
            if (result.resultCode == RESULT_OK) {
                lifecycleScope.launch(Dispatchers.IO) {
                    PosApi.refreshSessionAfterDeviceUnlock()
                }
                checkForUpdate()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeManager = ThemeManager(this)
        themeManager.apply(this)
        super.onCreate(savedInstanceState)
        LauncherShortcutRegistry.publish(this)
        PosApi.restoreSession(this)
        // After a restart, the device catalogue may still be scoped to a
        // previous session. Sync it to the restored company so a freshly
        // imported catalog/parties are not hidden behind stale scope or filters.
        // This runs before any tab is shown.
        lifecycleScope.launch {
            if (!::inactivityLock.isInitialized) return@launch
            if (PosApi.signedIn) {
                withContext(Dispatchers.IO) {
                    PosDb.switchCatalogScope(applicationContext, PosApi.currentCompanyId)
                }
            }
        }
        // Every tab can show business figures; block screenshots and recordings.
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        setContentView(R.layout.activity_shell)
        inactivityLock = InactivityLockController(this)
        inactivityLock.setUnlockAction { inactivityLock.requestUnlock(unlockLauncher) }
        inactivityLock.install()
        rootWarningShown = savedInstanceState?.getBoolean(KEY_ROOT_WARNING_SHOWN) == true

        nav = findViewById(R.id.nav)
        tabPrimaryAction = findViewById(R.id.tab_primary_action)
        shellTopBar = findViewById(R.id.shell_top_bar)
        shellCompanyProfile = findViewById(R.id.shell_company_profile)
        shellCompanyName = findViewById(R.id.shell_company_name)
        shellCompanyMark = findViewById(R.id.shell_company_mark)
        shellSyncStatus = findViewById(R.id.shell_sync_status)
        shellCompanyProfile.setOnClickListener { openCompanyProfile() }
        shellSyncStatus.setOnClickListener { openSalesQueue() }
        findViewById<View>(R.id.shell_settings).setOnClickListener { navigateTo(ShellDestination.MORE) }
        tabPrimaryAction.setOnClickListener { openTill() }
        nav.setOnItemSelectedListener { item ->
            val dest = destinationFor(item.itemId) ?: return@setOnItemSelectedListener false
            if (dest.opensTill) {
                openTill()
                false   // keep the current tab highlighted
            } else {
                while (supportFragmentManager.backStackEntryCount > 0) {
                    if (!supportFragmentManager.popBackStackImmediate()) break
                }
                show(dest)
                updatePrimaryTabAction()
                true
            }
        }
        nav.setOnItemReselectedListener { /* already showing */ }
        supportFragmentManager.addOnBackStackChangedListener { updateNavigationVisibility() }

        val shortcutAction = intent?.action?.takeIf(::isStockShortcut)
        val start = shortcutDestination(shortcutAction)
            ?: ShellDestination.parse(savedInstanceState?.getString(KEY_DEST))
        // This saved destination is the single source of navigation state, even
        // when rotation changes the bottom bar into a tablet rail.
        nav.selectedItemId = menuIdFor(start)
        show(start)
        updateNavigationVisibility()
        refreshShellCompanyHeader()
        if (savedInstanceState == null && shortcutAction != null) {
            window.decorView.post {
                if (isFinishing || isDestroyed) return@post
                when (shortcutAction) {
                    AppShortcutAction.STOCK_REPORTS -> openBookReport(BookReportKind.STOCK_SUMMARY)
                    AppShortcutAction.CREATE_ITEM, AppShortcutAction.STOCK_ACTIONS,
                    AppShortcutAction.ITEM_CATALOGUE, AppShortcutAction.ADD_STOCK ->
                        (supportFragmentManager.findFragmentByTag(ShellDestination.STOCK.name) as? StockFragment)
                        ?.handleLauncherShortcut(shortcutAction)
                }
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (supportFragmentManager.backStackEntryCount > 0) {
                    // A pushed detail screen (e.g. the service workspace) is on top.
                    supportFragmentManager.popBackStack()
                } else if (current() != ShellDestination.HOME) {
                    navigateTo(ShellDestination.HOME)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        if (!rootWarningShown && RootWarningDetector.current()) {
            rootWarningShown = true
            window.decorView.post { showRootWarning() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (PosApi.signedIn && PosApi.isAdmin) ReportRefreshWorker.schedule(this)
        openingTill = false
        inactivityLock.onResume()
        lifecycleScope.launch(Dispatchers.IO) {
            PosApi.refreshSessionOnForeground()
            ReportRefreshWorker.enqueueBootstrapIfRequired(this@ShellActivity)
        }
        cleanupInstalledUpdateApk()
        if (!inactivityLock.isLocked) checkForUpdate()
        refreshShellCompanyHeader()
    }

    private fun cleanupInstalledUpdateApk() {
        val requestedVersion = updateNoticeStore.pendingInstallVersionCode() ?: return
        if (!UpdateNoticePolicy.shouldDeleteDownloadedApk(BuildConfig.VERSION_CODE, requestedVersion)) return

        File(cacheDir, "updates/hisab-update.apk").delete()
        updateNoticeStore.clearPendingInstall()
    }

    override fun onPause() {
        inactivityLock.onPause(internalTransition = openingTill)
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        inactivityLock.onUserInteraction()
    }

    override fun onDestroy() {
        inactivityLock.onDestroy()
        super.onDestroy()
    }

    /** For in-app links such as Home quick actions. */
    fun navigateTo(dest: ShellDestination) {
        when {
            dest.opensTill -> openTill()
            dest == ShellDestination.BOOKS -> openBooks()
            else -> {
                while (supportFragmentManager.backStackEntryCount > 0) {
                    if (!supportFragmentManager.popBackStackImmediate()) break
                }
                nav.selectedItemId = menuIdFor(dest)
            }
        }
    }

    fun openBookReport(kind: BookReportKind) {
        openBooks()
        (supportFragmentManager.findFragmentByTag(TAG_BOOKS) as? BooksFragment)
            ?.openReportFromShortcut(kind)
    }

    fun openPartyItemReport(partyId: Int) {
        if (partyId <= 0) return
        openBooks()
        (supportFragmentManager.findFragmentByTag(TAG_BOOKS) as? BooksFragment)
            ?.openPartyItemReport(partyId)
    }

    fun openBankAccounts() {
        val existing = supportFragmentManager.findFragmentByTag(TAG_BANK_ACCOUNTS) as? BankAccountsFragment
        if (existing != null) {
            if (!existing.isVisible) supportFragmentManager.popBackStackImmediate(TAG_BANK_ACCOUNTS, 0)
            updateNavigationVisibility()
            return
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, BankAccountsFragment(), TAG_BANK_ACCOUNTS)
            .addToBackStack(TAG_BANK_ACCOUNTS)
            .commit()
        supportFragmentManager.executePendingTransactions()
        updateNavigationVisibility()
    }

    fun openCheques() {
        val existing = supportFragmentManager.findFragmentByTag(TAG_CHEQUES) as? ChequesFragment
        if (existing != null) {
            if (!existing.isVisible) supportFragmentManager.popBackStackImmediate(TAG_CHEQUES, 0)
            updateNavigationVisibility()
            return
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, ChequesFragment(), TAG_CHEQUES)
            .addToBackStack(TAG_CHEQUES)
            .commit()
        supportFragmentManager.executePendingTransactions()
        updateNavigationVisibility()
    }

    /** Prints or shares an already-synced sale using the Worker-rendered bill. */
    fun printOrShareSaleBill(clientRef: String, share: Boolean) {
        lifecycleScope.launch {
            val bill = SuspendFallbackPolicy.capture { PosApi.fetchBill(clientRef, "") }.getOrNull()
            if (isFinishing || isDestroyed) return@launch
            if (bill == null) {
                Toast.makeText(this@ShellActivity, R.string.home_bill_unavailable, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (share) BillPrinter.share(this@ShellActivity, bill.html, bill.invoiceNo)
            else BillPrinter.print(this@ShellActivity, bill.html, bill.invoiceNo ?: getString(R.string.home_bill_title))
        }
    }

    fun openCompanyProfile() {
        navigateTo(ShellDestination.MORE)
        (supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as? MoreFragment)
            ?.showCompanyProfile()
    }

    fun updateShellCompanyNameAfterProfileSave(name: String) {
        val scope = companyHeaderScope ?: return
        if (!ShellCompanyHeaderPolicy.isSameScope(
                scope.first, scope.second, PosApi.currentCompanyId, PosApi.customerLookupSessionId,
            )
        ) return
        if (::shellCompanyName.isInitialized) setShellCompanyName(name)
    }

    fun updateShellSyncStatus(label: String, tintResource: Int) {
        if (!::shellSyncStatus.isInitialized) return
        shellSyncStatus.contentDescription = label
        shellSyncStatus.imageTintList = android.content.res.ColorStateList.valueOf(
            androidx.core.content.ContextCompat.getColor(this, tintResource),
        )
    }

    fun openTransactionSettings() {
        navigateTo(ShellDestination.MORE)
        (supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as? MoreFragment)
            ?.openTransactionSettings()
    }

    fun openRecycleBin() {
        navigateTo(ShellDestination.MORE)
        (supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as? MoreFragment)
            ?.openRecycleBin()
    }

    fun openBillFormatSettings() {
        navigateTo(ShellDestination.MORE)
        (supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as? MoreFragment)
            ?.openBillFormatSettings()
    }

    fun openPartyReminderSettings() {
        if (!PosApi.signedIn || !PosApi.isAdmin) return
        navigateTo(ShellDestination.HOME)
        (supportFragmentManager.findFragmentByTag(ShellDestination.HOME.name) as? HomeFragment)
            ?.openPartyReminderSettingsFromSettings()
    }

    private fun openBooks() {
        val existing = supportFragmentManager.findFragmentByTag(TAG_BOOKS) as? BooksFragment
        if (existing != null) {
            if (!existing.isVisible) supportFragmentManager.popBackStackImmediate(TAG_BOOKS, 0)
            updateNavigationVisibility()
            return
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, BooksFragment(), TAG_BOOKS)
            .addToBackStack(TAG_BOOKS)
            .commit()
        supportFragmentManager.executePendingTransactions()
        updateNavigationVisibility()
    }

    private fun updateNavigationVisibility() {
        if (::nav.isInitialized) {
            val onRootTab = supportFragmentManager.backStackEntryCount == 0
            nav.visibility = if (onRootTab) View.VISIBLE else View.GONE
            if (::shellTopBar.isInitialized) {
                shellTopBar.visibility = if (onRootTab) View.VISIBLE else View.GONE
            }
        }
        updatePrimaryTabAction()
    }

    fun refreshShellCompanyHeader() {
        if (!::shellCompanyName.isInitialized) return
        val companyId = PosApi.currentCompanyId
        val sessionId = PosApi.customerLookupSessionId
        val scope = companyId to sessionId
        val showingFallback = shellCompanyName.text.toString() == getString(R.string.shell_company_name_fallback)
        if (companyHeaderScope == scope && (companyHeaderRequestInFlight || !showingFallback)) return
        companyHeaderScope = scope
        if (companyId.isNullOrBlank()) {
            setShellCompanyName(null)
            return
        }
        val generation = ++companyHeaderRequestGeneration
        companyHeaderRequestInFlight = true
        lifecycleScope.launch {
            val profile = try {
                withContext(Dispatchers.IO) { PosApi.fetchCompanyProfile() }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
            if (generation != companyHeaderRequestGeneration) return@launch
            companyHeaderRequestInFlight = false
            if (isFinishing || isDestroyed || !ShellCompanyHeaderPolicy.isSameScope(
                    companyId, sessionId, PosApi.currentCompanyId, PosApi.customerLookupSessionId,
                )
            ) return@launch
            if (profile?.companyId == companyId) setShellCompanyName(profile.legalName)
        }
    }

    private fun setShellCompanyName(savedName: String?) {
        val displayName = ShellCompanyHeaderPolicy.displayName(savedName)
        shellCompanyName.text = displayName
        shellCompanyMark.text = ShellCompanyHeaderPolicy.mark(displayName)
    }

    private fun updatePrimaryTabAction() {
        if (!::tabPrimaryAction.isInitialized || !::nav.isInitialized) return
        val destination = current()
        val visible = supportFragmentManager.backStackEntryCount == 0 &&
            (destination == ShellDestination.DASHBOARD || destination == ShellDestination.MORE)
        tabPrimaryAction.visibility = if (visible) View.VISIBLE else View.GONE
        val fragmentView = supportFragmentManager.findFragmentByTag(destination.name)?.view ?: return
        val scroll = fragmentView.findViewById<androidx.core.widget.NestedScrollView>(R.id.page_scroll)
            ?: (fragmentView as? androidx.core.widget.NestedScrollView)
            ?: return
        val content = scroll.getChildAt(0) ?: return
        val bottomPadding = (if (visible) 88 else 24).let { (it * resources.displayMetrics.density).toInt() }
        if (content.paddingBottom != bottomPadding) {
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, bottomPadding)
        }
    }

    /** Keep the shared-device lock from treating Android's document picker as leaving Hisab. */
    fun launchDocumentPicker(launch: () -> Unit) {
        inactivityLock.prepareForDocumentPicker()
        try {
            launch()
        } catch (error: RuntimeException) {
            inactivityLock.cancelDocumentPickerTransition()
            throw error
        }
    }

    /**
     * Push the service workspace as a detail screen over the current tab. It is
     * not a tab itself: it is a read-only Phase 3 presentation reached from More,
     * and system back pops it (see the back callback) rather than switching tabs.
     */
    fun openServices() {
        if (supportFragmentManager.findFragmentByTag(TAG_SERVICES) != null) return
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, ServicesFragment(), TAG_SERVICES)
            .addToBackStack(TAG_SERVICES)
            .commit()
    }

    /** Push the party master over the shell, like the service workspace. */
    fun openParties(create: Boolean = false, openImport: Boolean = false) {
        val existing = supportFragmentManager.findFragmentByTag(TAG_PARTIES) as? PartiesFragment
        if (existing != null) {
            if (create) existing.requestCreateShortcut()
            if (openImport) existing.requestImportShortcut()
            if (!existing.isVisible) supportFragmentManager.popBackStack(TAG_PARTIES, 0)
            return
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, PartiesFragment.newInstance(create, openImport), TAG_PARTIES)
            .addToBackStack(TAG_PARTIES)
            .commit()
    }

    fun openPartyTransactionShortcut(partyType: String) {
        if (partyType != "customer" && partyType != "supplier") return
        openParties()
        supportFragmentManager.executePendingTransactions()
        (supportFragmentManager.findFragmentByTag(TAG_PARTIES) as? PartiesFragment)
            ?.requestTransactionShortcut(partyType)
    }

    fun openPartyTransactionShortcut(party: PosApi.Party) {
        if (party.partyType != "customer" && party.partyType != "supplier") return
        openParties()
        supportFragmentManager.executePendingTransactions()
        (supportFragmentManager.findFragmentByTag(TAG_PARTIES) as? PartiesFragment)
            ?.requestTransactionShortcut(party)
    }

    fun openPartySale(party: PosApi.Party, credit: Boolean) {
        if (party.id <= 0 || party.partyType != "customer") return
        openingTill = true
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SELECTED_PARTY_ID, party.id)
                .putExtra(MainActivity.EXTRA_SELECTED_PARTY_NAME, party.name)
                .putExtra(MainActivity.EXTRA_START_CREDIT_SALE, credit),
        )
    }

    internal fun openHomeTransactionShortcut(action: AddTransactionMenuPolicy.Action) {
        navigateTo(ShellDestination.MORE)
        supportFragmentManager.executePendingTransactions()
        (supportFragmentManager.findFragmentByTag(ShellDestination.MORE.name) as? MoreFragment)
            ?.openHomeTransactionShortcut(action)
    }

    fun openPartyBalanceBreakdown(partyType: String) {
        if (partyType != "customer" && partyType != "supplier" && partyType != "all") return
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, PartyBalanceBreakdownFragment.newInstance(partyType), TAG_PARTY_BALANCES)
            .addToBackStack(TAG_PARTY_BALANCES)
            .commit()
    }

    /** Open the established interactive party ledger from a dashboard balance row. */
    fun openPartyLedger(partyId: Int) {
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, PartiesFragment.newInstanceForLedger(partyId), TAG_PARTY_LEDGER_DRILLDOWN)
            .addToBackStack(TAG_PARTY_LEDGER_DRILLDOWN)
            .commit()
    }

    /** Push the combined item/party search screen, reached from the Home entry row. */
    fun openSearch() {
        if (supportFragmentManager.findFragmentByTag(TAG_SEARCH) != null) return
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, GlobalSearchFragment(), TAG_SEARCH)
            .addToBackStack(TAG_SEARCH)
            .commit()
    }

    /** Push a server-backed party profile and statement over the party list. */
    fun openPartyDetails(party: PosApi.Party) {
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, PartyDetailsFragment.newInstance(party), TAG_PARTY_DETAILS)
            .addToBackStack(TAG_PARTY_DETAILS)
            .commit()
    }

    /** Push a read-only cached catalogue item detail page over Stock. */
    fun openItemDetails(item: com.example.pos.data.ProductEntity, isActive: Boolean = true) {
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, ItemDetailsFragment.newInstance(item, isActive), TAG_ITEM_DETAILS)
            .addToBackStack(TAG_ITEM_DETAILS)
            .commit()
    }

    private fun openTill() {
        openingTill = true
        startActivity(Intent(this, MainActivity::class.java))
    }

    /** Open the existing local recovery view directly from Home's sync status. */
    fun openSalesQueue() {
        openingTill = true
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_OPEN_SALES_QUEUE, true),
        )
    }

    private fun isStockShortcut(action: String): Boolean = action in setOf(
        AppShortcutAction.CREATE_ITEM,
        AppShortcutAction.STOCK_ACTIONS,
        AppShortcutAction.STOCK_REPORTS,
        AppShortcutAction.ITEM_CATALOGUE,
        AppShortcutAction.ADD_STOCK,
    )

    private fun shortcutDestination(action: String?): ShellDestination? = when (action) {
        AppShortcutAction.STOCK_REPORTS -> ShellDestination.STOCK
        AppShortcutAction.CREATE_ITEM, AppShortcutAction.STOCK_ACTIONS,
        AppShortcutAction.ITEM_CATALOGUE, AppShortcutAction.ADD_STOCK -> ShellDestination.STOCK
        else -> null
    }

    private fun current(): ShellDestination =
        destinationFor(nav.selectedItemId) ?: ShellDestination.HOME

    private fun show(dest: ShellDestination) {
        if (dest !in ROOT_TABS) return
        val manager = supportFragmentManager
        val transaction = manager.beginTransaction().setReorderingAllowed(true)
        ROOT_TABS.forEach { tab ->
            val fragment = manager.findFragmentByTag(tab.name)
            if (fragment == null) {
                if (tab == dest) {
                    val newFragment = rootFragment(tab)
                    transaction.add(R.id.shell_content, newFragment, tab.name)
                        .setMaxLifecycle(newFragment, androidx.lifecycle.Lifecycle.State.RESUMED)
                }
                return@forEach
            }
            if (tab == dest) transaction.show(fragment) else transaction.hide(fragment)
            transaction.setMaxLifecycle(
                fragment,
                if (tab == dest) androidx.lifecycle.Lifecycle.State.RESUMED
                else androidx.lifecycle.Lifecycle.State.STARTED,
            )
        }
        // Hidden root fragments keep their view state; only the selected tab is resumed.
        transaction.commitNow()
        updatePrimaryTabAction()
    }

    private fun rootFragment(destination: ShellDestination) = when (destination) {
        ShellDestination.HOME -> HomeFragment()
        ShellDestination.STOCK -> StockFragment()
        ShellDestination.DASHBOARD -> DashboardFragment()
        ShellDestination.MORE -> MoreFragment()
        ShellDestination.SELL, ShellDestination.BOOKS -> error("Not a root tab: $destination")
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_DEST, current().name)
        outState.putBoolean(KEY_ROOT_WARNING_SHOWN, rootWarningShown)
        super.onSaveInstanceState(outState)
    }

    private fun showRootWarning() {
        AlertDialog.Builder(this)
            .setTitle(R.string.root_warning_title)
            .setMessage(R.string.root_warning_body)
            .setPositiveButton(R.string.root_warning_continue, null)
            .show()
    }

    private fun checkForUpdate() {
        if (!PosApi.configured || updateCheckInFlight) return
        updateCheckInFlight = true
        lifecycleScope.launch {
            val update = withContext(Dispatchers.IO) { PosApi.fetchClientUpdate() }
            updateCheckInFlight = false
            if (!isFinishing && update != null && UpdateNoticePolicy.shouldPrompt(
                    BuildConfig.VERSION_CODE,
                    update,
                    updateNoticeStore.dismissedVersionCode(),
                )
            ) {
                showUpdateNotice(update)
            } else if (!isFinishing && update != null && UpdateNoticePolicy.shouldShowAnnouncement(
                    update,
                    updateNoticeStore.dismissedAnnouncementVersion(),
                )
            ) {
                showAnnouncement(update)
            }
        }
    }

    private fun showUpdateNotice(update: ClientUpdate) {
        val required = UpdateNoticePolicy.isRequired(BuildConfig.VERSION_CODE, update)
        val notes = update.releaseNotes.ifBlank { getString(R.string.update_no_notes) }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (required) R.string.update_required_title else R.string.update_available_title)
            .setMessage(getString(R.string.update_available_body, update.latestVersionName, notes))
            .setPositiveButton(R.string.update_download) { _, _ ->
                if (!UpdateNoticePolicy.hasVerifiedDownload(update)) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.update_secure_download_unavailable_title)
                        .setMessage(R.string.update_secure_download_unavailable_message)
                        .setPositiveButton(R.string.close, null)
                        .show()
                } else {
                    downloadAndInstallUpdate(update, required)
                }
            }

        if (!required) {
            dialog.setNegativeButton(R.string.update_later) { _, _ ->
                updateNoticeStore.dismiss(update.latestVersionCode)
            }
        }
        dialog.setCancelable(!required).show()
    }

    private fun showAnnouncement(update: ClientUpdate) {
        MaterialAlertDialogBuilder(this)
            .setTitle(update.announcementTitle)
            .setMessage(update.announcementMessage)
            .setPositiveButton(R.string.close) { _, _ ->
                updateNoticeStore.dismissAnnouncement(update.announcementVersion)
            }
            .setOnCancelListener {
                updateNoticeStore.dismissAnnouncement(update.announcementVersion)
            }
            .show()
    }

    private fun downloadAndInstallUpdate(update: ClientUpdate, required: Boolean) {
        val progress = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_progress_title)
            .setMessage(R.string.update_downloading)
            .setCancelable(false)
            .create()
        progress.show()
        lifecycleScope.launch {
            val apk = withContext(Dispatchers.IO) {
                PosApi.downloadClientUpdate(applicationContext, update)
            }
            if (isFinishing || isDestroyed) return@launch
            progress.dismiss()
            if (apk == null) {
                MaterialAlertDialogBuilder(this@ShellActivity)
                    .setTitle(R.string.update_download_failed_title)
                    .setMessage(R.string.update_download_failed)
                    .setPositiveButton(R.string.close, null)
                    .show()
                return@launch
            }
            val readyDialog = MaterialAlertDialogBuilder(this@ShellActivity)
                .setTitle(R.string.update_ready_title)
                .setMessage(getString(R.string.update_ready_message, update.latestVersionName))
                .setPositiveButton(R.string.update_install) { _, _ ->
                    installDownloadedUpdate(apk, update)
                }
                .setCancelable(!required)
            if (!required) readyDialog.setNegativeButton(R.string.update_later, null)
            readyDialog.show()
        }
    }

    private fun installDownloadedUpdate(apk: File, update: ClientUpdate) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", apk)
            val install = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            updateNoticeStore.markInstallPending(update.latestVersionCode)
            startActivity(install)
        } catch (_: Exception) {
            updateNoticeStore.clearPendingInstall()
            apk.delete()
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.update_install_failed_title)
                .setMessage(R.string.update_install_failed)
                .setPositiveButton(R.string.close, null)
                .show()
        }
    }

    private fun destinationFor(menuId: Int): ShellDestination? = when (menuId) {
        R.id.nav_home -> ShellDestination.HOME
        R.id.nav_stock -> ShellDestination.STOCK
        R.id.nav_dashboard -> ShellDestination.DASHBOARD
        R.id.nav_more -> ShellDestination.MORE
        else -> null
    }

    private fun menuIdFor(dest: ShellDestination): Int = when (dest) {
        ShellDestination.HOME -> R.id.nav_home
        ShellDestination.SELL -> R.id.nav_home
        ShellDestination.STOCK -> R.id.nav_stock
        ShellDestination.DASHBOARD -> R.id.nav_dashboard
        ShellDestination.BOOKS -> R.id.nav_more
        ShellDestination.MORE -> R.id.nav_more
    }

    private companion object {
        val ROOT_TABS = listOf(
            ShellDestination.HOME,
            ShellDestination.DASHBOARD,
            ShellDestination.STOCK,
            ShellDestination.MORE,
        )
        const val KEY_DEST = "shell_destination"
        const val KEY_ROOT_WARNING_SHOWN = "root_warning_shown"
        const val TAG_SERVICES = "services_workspace"
        const val TAG_PARTIES = "parties_workspace"
        const val TAG_PARTY_BALANCES = "party_balance_breakdown"
        const val TAG_PARTY_LEDGER_DRILLDOWN = "party_ledger_drilldown"
        const val TAG_SEARCH = "global_search"
        const val TAG_BOOKS = "books_reports"
        private const val TAG_BANK_ACCOUNTS = "bank_accounts"
        private const val TAG_CHEQUES = "cheques_register"
        const val TAG_PARTY_DETAILS = "party_details_workspace"
        const val TAG_ITEM_DETAILS = "item_details_workspace"
    }
}
