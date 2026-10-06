package com.example.pos.ui.shell

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.example.pos.MainActivity
import com.example.pos.R
import com.example.pos.security.InactivityLockController
import com.example.pos.security.RootWarningDetector
import com.example.pos.ui.ThemeManager
import com.google.android.material.navigation.NavigationBarView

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
    private lateinit var inactivityLock: InactivityLockController
    private var rootWarningShown = false
    private val unlockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (::inactivityLock.isInitialized) inactivityLock.onUnlockResult(result.resultCode)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        themeManager = ThemeManager(this)
        themeManager.apply(this)
        super.onCreate(savedInstanceState)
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
        nav.setOnItemSelectedListener { item ->
            val dest = destinationFor(item.itemId) ?: return@setOnItemSelectedListener false
            if (dest.opensTill) {
                openTill()
                false   // keep the current tab highlighted
            } else {
                show(dest)
                true
            }
        }
        nav.setOnItemReselectedListener { /* already showing */ }

        val start = ShellDestination.parse(savedInstanceState?.getString(KEY_DEST))
        // This saved destination is the single source of navigation state, even
        // when rotation changes the bottom bar into a tablet rail.
        nav.selectedItemId = menuIdFor(start)
        show(start)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (current() != ShellDestination.HOME) {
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
        inactivityLock.onResume()
    }

    override fun onPause() {
        inactivityLock.onPause()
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
        if (dest.opensTill) openTill() else nav.selectedItemId = menuIdFor(dest)
    }

    private fun openTill() = startActivity(Intent(this, MainActivity::class.java))

    private fun current(): ShellDestination =
        ShellDestination.parse(supportFragmentManager.findFragmentById(R.id.shell_content)?.tag)

    private fun show(dest: ShellDestination) {
        val existing = supportFragmentManager.findFragmentById(R.id.shell_content)
        if (existing?.tag == dest.name) return
        val fragment = when (dest) {
            ShellDestination.HOME -> HomeFragment()
            ShellDestination.STOCK -> StockFragment()
            ShellDestination.BOOKS -> BooksFragment()
            ShellDestination.MORE -> MoreFragment()
            ShellDestination.SELL -> return
        }
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .replace(R.id.shell_content, fragment, dest.name)
            // Complete selection before another tap/back/save can observe it.
            .commitNow()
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

    private fun destinationFor(menuId: Int): ShellDestination? = when (menuId) {
        R.id.nav_home -> ShellDestination.HOME
        R.id.nav_sell -> ShellDestination.SELL
        R.id.nav_stock -> ShellDestination.STOCK
        R.id.nav_books -> ShellDestination.BOOKS
        R.id.nav_more -> ShellDestination.MORE
        else -> null
    }

    private fun menuIdFor(dest: ShellDestination): Int = when (dest) {
        ShellDestination.HOME -> R.id.nav_home
        ShellDestination.SELL -> R.id.nav_sell
        ShellDestination.STOCK -> R.id.nav_stock
        ShellDestination.BOOKS -> R.id.nav_books
        ShellDestination.MORE -> R.id.nav_more
    }

    private companion object {
        const val KEY_DEST = "shell_destination"
        const val KEY_ROOT_WARNING_SHOWN = "root_warning_shown"
    }
}
