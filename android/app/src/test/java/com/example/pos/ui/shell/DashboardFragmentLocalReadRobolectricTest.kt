package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.PosDb
import com.example.pos.net.PosApi
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import kotlinx.coroutines.runBlocking
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DashboardFragmentLocalReadRobolectricTest {
    @After
    fun clearSession() {
        listOf("sessionToken", "session", "persistenceContext").forEach { name ->
            runCatching {
                PosApi::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(PosApi, null)
                }
            }
        }
    }

    @Test
    fun dashboardUsesLocalReportsWithoutConfiguredApiOrRefreshAction() {
        val app = RuntimeEnvironment.getApplication()
        val scope = "local-dashboard-${UUID.randomUUID()}"
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(
                PosApi,
                SessionAuthPolicy.Session(
                    "local-dashboard-token", 1, "local-dashboard", "admin", "Local Dashboard", companyId = scope,
                ),
            )
        assertFalse(PosApi.configured)
        runBlocking { PosDb.switchCatalogScope(app, scope) }
        val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
        try {
            controller.get().navigateTo(ShellDestination.DASHBOARD)
            val decor = controller.get().window.decorView
            repeat(150) {
                ShadowLooper.idleMainLooper()
                if (allText(decor).contains("Local Book")) return@repeat
                Thread.sleep(20)
            }
            val rendered = allText(decor)
            assertTrue("Dashboard did not render local data: $rendered", rendered.contains("Local Book"))
            assertTrue(rendered.contains("0.00"))
            assertFalse(rendered.contains("Retry"))
            assertFalse(rendered.contains("Refresh Dashboard"))
            assertTrue(rendered.contains(app.getString(com.example.pos.R.string.dashboard_local_unavailable)))
        } finally {
            controller.pause().stop().destroy()
            runBlocking { PosDb.switchCatalogScope(app, null) }
        }
    }

    private fun allText(view: View): String = buildString {
        fun collect(node: View) {
            if (node is TextView) append(node.text?.toString().orEmpty()).append('\n')
            if (node is ViewGroup) repeat(node.childCount) { collect(node.getChildAt(it)) }
        }
        collect(view)
    }
}
