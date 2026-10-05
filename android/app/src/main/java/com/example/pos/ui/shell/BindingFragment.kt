package com.example.pos.ui.shell

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.viewbinding.ViewBinding

/** Fragment base that owns a ViewBinding only between onCreateView and onDestroyView. */
abstract class BindingFragment<B : ViewBinding>(
    private val inflater: (LayoutInflater, ViewGroup?, Boolean) -> B,
) : Fragment() {

    private var binding: B? = null
    protected val b: B get() = checkNotNull(binding) { "View accessed outside its lifecycle" }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = this.inflater(inflater, container, false).also { binding = it }.root

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    protected val shell: ShellActivity get() = requireActivity() as ShellActivity
}
