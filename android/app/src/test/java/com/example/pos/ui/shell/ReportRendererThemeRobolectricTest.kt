package com.example.pos.ui.shell

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.view.ContextThemeWrapper
import com.example.pos.R
import com.google.android.material.color.MaterialColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "night")
class ReportRendererThemeRobolectricTest {
    @Test
    fun reportLabelsAndValuesUseDarkThemeColors() {
        val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_Hisab)
        val report = BookReportPresentation(
            kind = BookReportKind.TRIAL_BALANCE,
            period = null,
            notice = null,
            metrics = emptyList(),
            sections = listOf(
                ReportSection(
                    R.string.report_accounts,
                    listOf(
                        ReportRow(
                            ReportValue.Text("Cash in Hand"),
                            fields = listOf(ReportField(R.string.report_amount, ReportValue.Text("₹ 10.00"))),
                        ),
                    ),
                ),
            ),
            validationIssues = emptyList(),
            isEmpty = false,
        )

        val textViews = mutableListOf<TextView>()
        fun collect(view: View) {
            if (view is TextView) textViews += view
            if (view is ViewGroup) repeat(view.childCount) { collect(view.getChildAt(it)) }
        }
        collect(ReportRenderer.buildView(context, report))
        val title = textViews.firstOrNull { it.text == "Cash in Hand" }
        val amount = textViews.firstOrNull { it.text == "₹ 10.00" }
        val primary = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, android.graphics.Color.BLACK)
        assertNotNull(title)
        assertNotNull(amount)
        assertEquals(primary, title!!.currentTextColor)
        assertEquals(primary, amount!!.currentTextColor)
        assertNotEquals(android.graphics.Color.BLACK, primary)
    }
}
