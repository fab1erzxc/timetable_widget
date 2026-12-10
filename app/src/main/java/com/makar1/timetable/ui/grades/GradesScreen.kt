package com.makar1.timetable.ui.grades

import android.view.View
import com.makar1.timetable.databinding.ScreenGradesBinding

/**
 * Renders the Grades tab placeholder shell using XML Views + ViewBinding.
 */
class GradesScreen(
    private val binding: ScreenGradesBinding
) {
    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }
}
