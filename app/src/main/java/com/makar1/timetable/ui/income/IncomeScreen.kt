package com.makar1.timetable.ui.income

import android.view.View
import com.makar1.timetable.databinding.ScreenIncomeBinding

/**
 * Renders the Income tab placeholder shell using XML Views + ViewBinding.
 */
class IncomeScreen(
    private val binding: ScreenIncomeBinding
) {
    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }
}
