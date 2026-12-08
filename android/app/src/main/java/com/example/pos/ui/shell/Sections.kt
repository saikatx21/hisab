package com.example.pos.ui.shell

import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import com.example.pos.R
import com.example.pos.databinding.ItemListRowBinding
import com.example.pos.databinding.ViewEmptyStateBinding
import com.example.pos.ui.displayName
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar

/**
 * Small builders for the shared section / row / empty-state components, so
 * every tab composes the same pieces instead of re-declaring them in XML.
 */
object Sections {

    /** Short, in-app success feedback that stays visible long enough to read. */
    fun success(anchor: View, message: CharSequence) {
        val root = anchor.rootView
        val primaryAction = intArrayOf(R.id.home_fab, R.id.create_item, R.id.tab_primary_action, R.id.charge)
            .asSequence()
            .mapNotNull { root.findViewById<View>(it) }
            .firstOrNull { it.isShown }
        Snackbar.make(anchor, message, 2500).apply {
            val density = anchor.resources.displayMetrics.density
            val pill = view
            pill.backgroundTintList = null
            pill.background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(anchor.context, R.color.feedback_success_background))
                cornerRadius = 48f * density
            }
            pill.elevation = 8f * density
            (pill.layoutParams as? ViewGroup.MarginLayoutParams)?.let { margins ->
                margins.setMargins((16 * density).toInt(), margins.topMargin, (16 * density).toInt(), margins.bottomMargin)
                pill.layoutParams = margins
            }
            view.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)?.setTextColor(
                ContextCompat.getColor(anchor.context, R.color.feedback_success_text),
            )
            primaryAction?.let { setAnchorView(it) }
        }.show()
    }

    /** Adds a readable section heading and a quiet working surface. */
    fun section(parent: LinearLayout, heading: String): LinearLayout {
        val ctx = parent.context
        val inflater = LayoutInflater.from(ctx)
        val res = ctx.resources

        val label = TextView(ctx).apply {
            text = displayName(heading)
            setTextAppearance(R.style.TextAppearance_Hisab_SectionTitle)
            setPadding(0, 0, 0, 0)
        }
        ViewCompat.setAccessibilityHeading(label, true)

        val headingRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(res, 2), dp(res, 18), 0, dp(res, 8))
            addView(View(ctx).apply {
                setBackgroundResource(R.color.color_brand_navy)
                layoutParams = LinearLayout.LayoutParams(dp(res, 4), dp(res, 18))
            })
            addView(label, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(res, 10) })
        }
        parent.addView(headingRow)

        val card = inflater.inflate(R.layout.view_section_card, parent, false) as MaterialCardView
        (card.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.bottomMargin = dp(res, 8)
            card.layoutParams = it
        }
        parent.addView(card)
        return card.findViewById(R.id.section_rows)
    }

    fun row(
        container: LinearLayout,
        @DrawableRes icon: Int?,
        title: String,
        subtitle: String? = null,
        trailing: String? = null,
        initials: String? = null,
        onClick: (() -> Unit)? = null,
    ): ItemListRowBinding {
        if (container.childCount > 0) container.addView(divider(container))
        val row = ItemListRowBinding.inflate(LayoutInflater.from(container.context), container, false)
        if (icon != null) row.rowIcon.setImageResource(icon)
        row.rowIcon.isVisible = icon != null
        row.rowInitials.isVisible = icon == null && initials != null
        row.rowInitials.text = initials
        row.rowIconBubble.isVisible = icon != null || initials != null
        row.rowTitle.text = displayName(title)
        row.rowSubtitle.text = subtitle
        row.rowSubtitle.isVisible = !subtitle.isNullOrBlank()
        row.rowTrailing.text = trailing
        row.rowTrailing.isVisible = !trailing.isNullOrBlank()
        row.rowChevron.isVisible = onClick != null
        if (onClick != null) {
            row.root.setOnClickListener { onClick() }
        } else {
            row.root.isClickable = false
            row.root.isFocusable = false
            row.root.background = null
        }
        container.addView(row.root)
        return row
    }

    /** Adds a menu row that reveals its child actions in place. */
    fun expandableGroup(
        container: LinearLayout,
        @DrawableRes icon: Int?,
        title: String,
        subtitle: String? = null,
        expandedInitially: Boolean = false,
        content: (LinearLayout) -> Unit,
    ): LinearLayout {
        val children = LinearLayout(container.context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (expandedInitially) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(resources, 16) }
        }
        lateinit var header: ItemListRowBinding
        var expanded = expandedInitially
        header = row(container, icon, title, subtitle) {
            expanded = !expanded
            children.visibility = if (expanded) View.VISIBLE else View.GONE
            header.rowChevron.rotation = if (expanded) 90f else 0f
            header.root.contentDescription = container.context.getString(
                if (expanded) R.string.expandable_group_expanded else R.string.expandable_group_collapsed,
                title,
            )
            header.root.announceForAccessibility(header.root.contentDescription)
        }
        header.rowChevron.rotation = if (expanded) 90f else 0f
        header.root.contentDescription = container.context.getString(
            if (expanded) R.string.expandable_group_expanded else R.string.expandable_group_collapsed,
            title,
        )
        container.addView(children)
        content(children)
        return children
    }

    fun empty(container: LinearLayout, @DrawableRes icon: Int, title: String, body: String) {
        val state = ViewEmptyStateBinding.inflate(LayoutInflater.from(container.context), container, false)
        state.emptyProgress.isVisible = false
        state.emptyIconBubble.isVisible = true
        state.emptyIcon.setImageResource(icon)
        state.emptyTitle.text = displayName(title)
        state.emptyBody.text = body
        container.addView(state.root)
    }

    /** Loading state for list/report containers; visually distinct from an empty result. */
    fun loading(container: LinearLayout, title: String, body: String) {
        val state = ViewEmptyStateBinding.inflate(LayoutInflater.from(container.context), container, false)
        state.emptyIconBubble.isVisible = false
        state.emptyProgress.isVisible = true
        state.emptyTitle.text = displayName(title)
        state.emptyBody.text = body
        container.addView(state.root)
    }

    private fun divider(container: LinearLayout): View = View(container.context).apply {
        setBackgroundResource(R.color.color_border)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(resources, 1),
        ).apply { marginStart = dp(resources, 70) }
    }

    private fun dp(res: android.content.res.Resources, value: Int): Int =
        (value * res.displayMetrics.density).toInt()
}
