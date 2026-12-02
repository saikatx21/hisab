package com.example.pos.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.content.ContextCompat
import com.example.pos.R
import com.google.android.material.button.MaterialButton
import kotlin.math.max

/**
 * Obscures a shared workspace after inactivity and unlocks it with the Android
 * device credential. It deliberately does not invent an app password or store
 * another secret before server-side sign-in exists.
 */
class InactivityLockController(
    private val activity: Activity,
    timeoutMs: Long = InactivityPolicy.DEFAULT_TIMEOUT_MS,
) {
    private val policy = InactivityPolicy(timeoutMs)
    private val handler = Handler(Looper.getMainLooper())
    private var root: ViewGroup? = null
    private var overlay: View? = null
    private var title: TextView? = null
    private var body: TextView? = null
    private var action: MaterialButton? = null
    private var locked = false
    private var awaitingCredential = false

    val isLocked: Boolean get() = locked

    private val lockRunnable = Runnable { lockIfNeeded() }

    fun install() {
        if (root != null) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
            ?: error("Activity content root is unavailable")
        root = content
        val lockOverlay = buildOverlay(activity)
        overlay = lockOverlay
        content.addView(
            lockOverlay,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        lockOverlay.visibility = View.GONE
        policy.start(System.currentTimeMillis())
    }

    fun onResume() {
        if (awaitingCredential) return
        if (policy.shouldLock(System.currentTimeMillis())) lock()
        else schedule()
    }

    fun onPause() {
        onPause(internalTransition = false)
    }

    /**
     * Pauses the timer while another in-app activity is in front of this one.
     * This is different from leaving Hisab: returning from the full-screen till
     * should not make the shell ask for the device credential again.
     */
    fun onPause(internalTransition: Boolean) {
        handler.removeCallbacks(lockRunnable)
        if (!awaitingCredential) policy.markBackgrounded(internalTransition)
    }

    fun prepareForDocumentPicker() {
        policy.markNextPauseInternalTransition()
    }

    fun cancelDocumentPickerTransition() {
        policy.cancelNextPauseInternalTransition()
    }

    fun onUserInteraction() {
        if (!locked) {
            policy.recordActivity(System.currentTimeMillis())
            schedule()
        }
    }

    fun requestUnlock(launcher: ActivityResultLauncher<Intent>) {
        val keyguard = keyguard() ?: return showDeviceSecuritySettings()
        if (!keyguard.isKeyguardSecure) return showDeviceSecuritySettings()

        val intent = keyguard.createConfirmDeviceCredentialIntent(
            activity.getString(R.string.inactivity_lock_title),
            activity.getString(R.string.inactivity_unlock_prompt),
        ) ?: return showDeviceSecuritySettings()

        awaitingCredential = true
        launcher.launch(intent)
    }

    fun onUnlockResult(resultCode: Int) {
        awaitingCredential = false
        if (resultCode == Activity.RESULT_OK) {
            locked = false
            overlay?.visibility = View.GONE
            policy.recordActivity(System.currentTimeMillis())
            schedule()
        } else {
            updateOverlayForDeviceSecurity()
        }
    }

    fun onDestroy() {
        handler.removeCallbacks(lockRunnable)
        root?.removeView(overlay)
        root = null
        overlay = null
    }

    private fun schedule() {
        if (locked || root == null) return
        val delay = max(1_000L, policy.remainingMs(System.currentTimeMillis()))
        handler.removeCallbacks(lockRunnable)
        handler.postDelayed(lockRunnable, delay)
    }

    private fun lockIfNeeded() {
        if (!locked && policy.shouldLock(System.currentTimeMillis())) lock()
        else if (!locked) schedule()
    }

    private fun lock() {
        if (locked) return
        locked = true
        updateOverlayForDeviceSecurity()
        overlay?.visibility = View.VISIBLE
        overlay?.requestFocus()
        // Show the system credential prompt as soon as the lock is visible.
        // The overlay button remains available when the operator cancels or
        // needs to retry the fingerprint/PIN prompt.
        overlay?.post {
            if (locked && !awaitingCredential && root != null) unlockAction?.invoke()
        }
    }

    private fun updateOverlayForDeviceSecurity() {
        val secure = keyguard()?.isKeyguardSecure == true
        title?.setText(R.string.inactivity_lock_title)
        body?.setText(
            if (secure) R.string.inactivity_lock_body
            else R.string.inactivity_lock_no_device_lock,
        )
        action?.setText(
            if (secure) R.string.inactivity_unlock
            else R.string.inactivity_open_device_security,
        )
    }

    private fun showDeviceSecuritySettings() {
        try {
            activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        } catch (_: Exception) {
            // On some devices/themes this explicit intent is not resolvable.
            // Failing here would otherwise crash the app while it is locked,
            // which is worse than simply not opening the settings screen.
        }
    }

    private fun keyguard(): KeyguardManager? =
        activity.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager

    private fun buildOverlay(context: Context): View {
        val container = FrameLayout(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.color_surface_base))
            isClickable = true
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(40, 40, 40, 40)
        }
        val lockTitle = AppCompatTextView(context).apply {
            textSize = 24f
            setTextColor(ContextCompat.getColor(context, R.color.color_text_primary))
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        val lockBody = AppCompatTextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.color_text_secondary))
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(0, 16, 0, 16)
        }
        val unlockButton = MaterialButton(context).apply {
            setOnClickListener { unlockAction?.invoke() }
        }
        title = lockTitle
        body = lockBody
        action = unlockButton
        content.addView(lockTitle, LinearLayout.LayoutParams(-1, -2))
        content.addView(lockBody, LinearLayout.LayoutParams(-1, -2))
        content.addView(unlockButton, LinearLayout.LayoutParams(-2, -2))
        container.addView(
            content,
            FrameLayout.LayoutParams(-1, -2, Gravity.CENTER),
        )
        return container
    }

    private var unlockAction: (() -> Unit)? = null

    fun setUnlockAction(action: () -> Unit) {
        unlockAction = action
    }
}
