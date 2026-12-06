package com.example.pos.ui.shell

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import androidx.fragment.app.Fragment
import androidx.viewbinding.ViewBinding
import com.example.pos.R
import com.google.android.material.color.MaterialColors
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout

/** Fragment base that owns a ViewBinding only between onCreateView and onDestroyView. */
abstract class BindingFragment<B : ViewBinding>(
    private val inflater: (LayoutInflater, ViewGroup?, Boolean) -> B,
) : Fragment() {

    private var binding: B? = null
    private var pullToRefresh: SwipeRefreshLayout? = null
    protected val b: B get() = checkNotNull(binding) { "View accessed outside its lifecycle" }

    protected fun configurePullToRefresh(layout: SwipeRefreshLayout, onRefresh: () -> Unit) {
        pullToRefresh = layout
        layout.setColorSchemeColors(MaterialColors.getColor(layout, com.google.android.material.R.attr.colorPrimary))
        layout.setOnRefreshListener(onRefresh)
    }

    protected fun finishPullToRefresh() {
        pullToRefresh?.isRefreshing = false
    }

    protected fun configureThinVerticalScrollbar(view: View) {
        view.isVerticalScrollBarEnabled = true
        view.scrollBarStyle = View.SCROLLBARS_INSIDE_OVERLAY
        view.isScrollbarFadingEnabled = true
        view.setVerticalScrollbarWidth((2f * resources.displayMetrics.density + 0.5f).toInt())
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = this.inflater(inflater, container, false).also { binding = it }.root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        view.findViewById<ImageButton>(R.id.header_back)?.let { back ->
            back.visibility = if (shell.hasPushedScreen) View.VISIBLE else View.GONE
            back.setOnClickListener { shell.onBackPressedDispatcher.onBackPressed() }
            back.post { back.visibility = if (shell.hasPushedScreen) View.VISIBLE else View.GONE }
        }
    }

    override fun onDestroyView() {
        pullToRefresh?.setOnRefreshListener(null)
        pullToRefresh = null
        binding = null
        super.onDestroyView()
    }

    protected val shell: ShellActivity get() = requireActivity() as ShellActivity
}
