package com.example.pos

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.pos.auth.SessionAuthPolicy
import com.example.pos.data.PosDb
import com.example.pos.data.ReportSnapshotEntity
import com.example.pos.net.PosApi
import com.example.pos.ui.shell.ShellActivity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HomeOfflineReportRobolectricTest {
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
    fun cachedSalesReportRemainsVisibleWhenApiIsUnconfigured() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        ensureWorkManager(app)
        val scope = "offline-home-${UUID.randomUUID()}"
        val session = SessionAuthPolicy.Session(
            token = "offline-home-test-token",
            userId = 1,
            username = "offline-home-test",
            role = "admin",
            displayName = "Offline Home Test",
            companyId = scope,
        )
        PosApi::class.java.getDeclaredMethod("setActiveSession", SessionAuthPolicy.Session::class.java)
            .apply { isAccessible = true }
            .invoke(PosApi, session)

        PosDb.switchCatalogScope(app, scope)
        val dao = PosDb.get(app).dao()
        dao.clearReportSnapshots(scope)
        val firstDay = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 1) }
        val today = Calendar.getInstance()
        val from = dateKey(firstDay)
        val to = dateKey(today)
        val cacheKey = "/reports/sales-register?from=$from&to=$to"
        dao.upsertReportSnapshot(
            ReportSnapshotEntity(
                scope = scope,
                cacheKey = cacheKey,
                payload = """{"documents":[{"document_type":"sale","document_no":"OFFLINE-INV-0042","document_date":"$to","payment_mode":"cash","total_paise":12345}]}""",
                cachedAtMillis = System.currentTimeMillis(),
            ),
        )

        try {
            check(!PosApi.configured) { "This regression test must use an unconfigured API base" }
            val controller = Robolectric.buildActivity(ShellActivity::class.java).setup()
            try {
                val activity = controller.get()
                waitUntil {
                    ShadowLooper.idleMainLooper()
                    findText(activity.window.decorView, "#OFFLINE-INV-0042")
                }
                assertTrue(findText(activity.window.decorView, "#OFFLINE-INV-0042"))
            } finally {
                controller.pause().stop().destroy()
            }
        } finally {
            dao.clearReportSnapshots(scope)
            PosDb.switchCatalogScope(app, null)
        }
    }

    private fun dateKey(calendar: Calendar): String = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("Asia/Kolkata")
    }.format(calendar.time)

    private fun waitUntil(condition: () -> Boolean) {
        repeat(150) {
            ShadowLooper.idleMainLooper()
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue("Timed out waiting for cached report transaction", condition())
    }

    private fun findText(view: View, expected: String): Boolean {
        if (view is TextView && view.text?.toString() == expected) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (findText(view.getChildAt(index), expected)) return true
            }
        }
        return false
    }

    private fun ensureWorkManager(context: android.content.Context) {
        runCatching { WorkManager.getInstance(context) }.getOrElse {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
    }
}
