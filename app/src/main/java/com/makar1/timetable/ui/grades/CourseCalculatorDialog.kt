package com.makar1.timetable.ui.grades

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.makar1.timetable.R
import com.makar1.timetable.data.CourseCalculationResult
import com.makar1.timetable.data.CourseGradeCalculator
import com.makar1.timetable.data.GradeComponentInput
import com.makar1.timetable.data.TargetGradeRequirement
import com.makar1.timetable.data.TargetStatus
import com.makar1.timetable.data.WeightPreset
import com.makar1.timetable.databinding.DialogCourseCalculatorBinding
import com.makar1.timetable.databinding.ItemCalculatorComponentBinding
import com.makar1.timetable.databinding.ItemCalculatorTargetBinding
import java.util.Locale

data class CourseCalculatorCallbacks(
    val onDismissed: () -> Unit,
    val onPresetSelected: (WeightPreset) -> Unit,
    val onWeightChanged: (Int, Int) -> Unit,
    val onUngradedChanged: (Int, Boolean) -> Unit,
    val onCustomTargetChanged: (String) -> Unit
)

/**
 * BottomSheetDialog controller for the per-course FIU target grade calculator (XML + ViewBinding).
 */
internal class CourseCalculatorDialog(
    private val context: Context,
    private val callbacks: CourseCalculatorCallbacks
) {

    private data class BoundCourseComponents(
        val courseKey: String,
        val componentNames: List<String>
    )

    private var dialog: BottomSheetDialog? = null
    private var binding: DialogCourseCalculatorBinding? = null
    private var componentRows: List<ItemCalculatorComponentBinding> = emptyList()
    private var boundComponents: BoundCourseComponents? = null
    private var isBinding = false
    private var dismissingProgrammatically = false

    fun render(state: CourseCalculatorUiState?) {
        if (state == null) {
            dismiss()
            return
        }

        ensureDialog()
        val b = binding ?: return

        isBinding = true
        try {
            b.calcCourseCodeBadge.text = state.courseCode
            b.calcCourseTitle.text = state.courseTitle

            val hasComponents = state.components.isNotEmpty()
            b.calcPresetsSection.visibility = if (hasComponents) View.VISIBLE else View.GONE
            b.calcNoComponents.visibility = if (hasComponents) View.GONE else View.VISIBLE
            b.calcComponentsContainer.visibility = if (hasComponents) View.VISIBLE else View.GONE

            if (!hasComponents) {
                b.calcStatusCard.visibility = View.GONE
                b.calcCustomTargetSection.visibility = View.GONE
                b.calcTargetsSection.visibility = View.GONE
                return
            }

            b.calcStatusCard.visibility = View.VISIBLE
            bindComponents(b, state)
            bindCustomTargetInput(b, state.customTargetInput)
            bindResult(b, state.result)
        } finally {
            isBinding = false
        }
    }

    fun dismiss() {
        val current = dialog ?: return
        dismissingProgrammatically = true
        runCatching { current.dismiss() }
        dismissingProgrammatically = false
        clearDialogRefs()
    }

    private fun ensureDialog() {
        if (dialog?.isShowing == true) return
        val inflater = LayoutInflater.from(context)
        val b = DialogCourseCalculatorBinding.inflate(inflater)
        val sheet = BottomSheetDialog(context)
        sheet.setContentView(b.root)
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true

        b.calcCloseButton.setOnClickListener { sheet.dismiss() }
        b.calcPreset4060.setOnClickListener { callbacks.onPresetSelected(WeightPreset.SPLIT_40_60) }
        b.calcPreset302050.setOnClickListener { callbacks.onPresetSelected(WeightPreset.SPLIT_30_20_50) }
        b.calcPreset303040.setOnClickListener { callbacks.onPresetSelected(WeightPreset.SPLIT_30_30_40) }
        b.calcPreset5050.setOnClickListener { callbacks.onPresetSelected(WeightPreset.SPLIT_50_50) }
        b.calcCustomTargetInput.doAfterTextChanged { editable ->
            if (!isBinding) {
                callbacks.onCustomTargetChanged(editable?.toString().orEmpty())
            }
        }

        sheet.setOnDismissListener {
            clearDialogRefs()
            if (!dismissingProgrammatically) {
                callbacks.onDismissed()
            }
        }

        dialog = sheet
        binding = b
        boundComponents = null
        componentRows = emptyList()
        sheet.show()
    }

    private fun clearDialogRefs() {
        dialog = null
        binding = null
        componentRows = emptyList()
        boundComponents = null
    }

    private fun bindComponents(b: DialogCourseCalculatorBinding, state: CourseCalculatorUiState) {
        val signature = BoundCourseComponents(
            courseKey = state.courseKey,
            componentNames = state.components.map { it.name }
        )
        if (boundComponents != signature) {
            b.calcComponentsContainer.removeAllViews()
            val inflater = LayoutInflater.from(context)
            componentRows = state.components.mapIndexed { index, _ ->
                val row = ItemCalculatorComponentBinding.inflate(inflater, b.calcComponentsContainer, false)
                row.calcCompWeightInput.doAfterTextChanged { editable ->
                    if (!isBinding) {
                        val parsed = editable?.toString()?.trim()?.toIntOrNull() ?: 0
                        callbacks.onWeightChanged(index, parsed)
                    }
                }
                row.calcCompUngradedCheck.setOnCheckedChangeListener { _, checked ->
                    if (!isBinding) {
                        callbacks.onUngradedChanged(index, checked)
                    }
                }
                b.calcComponentsContainer.addView(row.root)
                row
            }
            boundComponents = signature
        }

        state.components.forEachIndexed { index, component ->
            val row = componentRows.getOrNull(index) ?: return@forEachIndexed
            bindComponentRow(row, component)
        }
    }

    private fun bindComponentRow(row: ItemCalculatorComponentBinding, component: GradeComponentInput) {
        row.calcCompName.text = component.name
        row.calcCompScore.text = when {
            !component.hasRawNumericScore -> context.getString(R.string.calc_ungraded_sis_label)
            component.treatAsUngraded -> "СИС: ${component.rawScore} (считаем как не сдано)"
            else -> "СИС: ${component.rawScore}"
        }

        val currentWeightText = row.calcCompWeightInput.text?.toString().orEmpty()
        val currentParsed = currentWeightText.trim().toIntOrNull() ?: 0
        if (!row.calcCompWeightInput.hasFocus() || currentParsed != component.weightPercent) {
            val targetText = if (component.weightPercent == 0 && row.calcCompWeightInput.hasFocus() && currentWeightText.isEmpty()) {
                ""
            } else {
                component.weightPercent.toString()
            }
            if (currentWeightText != targetText) {
                row.calcCompWeightInput.setText(targetText)
                row.calcCompWeightInput.setSelection(targetText.length)
            }
        }

        if (component.hasRawNumericScore) {
            row.calcCompUngradedCheck.visibility = View.VISIBLE
            if (row.calcCompUngradedCheck.isChecked != component.treatAsUngraded) {
                row.calcCompUngradedCheck.isChecked = component.treatAsUngraded
            }
        } else {
            row.calcCompUngradedCheck.visibility = View.GONE
        }
    }

    private fun bindCustomTargetInput(b: DialogCourseCalculatorBinding, value: String) {
        val current = b.calcCustomTargetInput.text?.toString().orEmpty()
        if (current != value) {
            b.calcCustomTargetInput.setText(value)
            b.calcCustomTargetInput.setSelection(value.length)
        }
    }

    private fun bindResult(b: DialogCourseCalculatorBinding, result: CourseCalculationResult) {
        val textColor = ContextCompat.getColor(context, R.color.text)
        val mutedColor = ContextCompat.getColor(context, R.color.muted)
        val strokeColor = ContextCompat.getColor(context, R.color.stroke)
        val syncColor = ContextCompat.getColor(context, R.color.sync)
        val errorColor = ContextCompat.getColor(context, R.color.error)
        val primaryColor = ContextCompat.getColor(context, R.color.primary)

        when (result) {
            is CourseCalculationResult.InvalidWeights -> {
                b.calcStatusCard.strokeColor = errorColor
                b.calcStatusTitle.setTextColor(errorColor)
                b.calcStatusTitle.text = "Сумма активных весов: ${result.totalWeightPercent}% (нужно 100%)"
                b.calcStatusSubtitle.visibility = View.VISIBLE
                b.calcStatusSubtitle.text = "Выберите быстрый пресет или скорректируйте проценты компонентов."
                b.calcCustomTargetSection.visibility = View.GONE
                b.calcTargetsSection.visibility = View.GONE
            }

            is CourseCalculationResult.Completed -> {
                b.calcStatusCard.strokeColor = syncColor
                b.calcStatusTitle.setTextColor(textColor)
                b.calcStatusTitle.text =
                    "Итоговый балл: ${CourseGradeCalculator.formatScore(result.finalScore)} · Буква FIU: ${result.letterGrade.letter}"
                b.calcStatusSubtitle.visibility = View.VISIBLE
                b.calcStatusSubtitle.text = String.format(
                    Locale.US,
                    "Все 100%% компонентов сданы · Коэффициент %.2f",
                    result.letterGrade.gpa
                )
                b.calcCustomTargetSection.visibility = View.GONE
                b.calcTargetsSection.visibility = View.GONE
            }

            is CourseCalculationResult.InProgress -> {
                b.calcStatusCard.strokeColor = strokeColor
                b.calcStatusTitle.setTextColor(textColor)
                b.calcStatusTitle.text =
                    "Набрано: ${CourseGradeCalculator.formatScore(result.earnedPoints)} б. · Осталось: ${result.remainingWeightPercent}%"
                b.calcStatusSubtitle.visibility = View.VISIBLE
                b.calcStatusSubtitle.text =
                    "Максимум по курсу: ${CourseGradeCalculator.formatScore(result.maxPossibleScore)} (${result.maxPossibleGrade.letter})"

                b.calcCustomTargetSection.visibility = View.VISIBLE
                val custom = result.customTarget
                if (custom != null) {
                    b.calcCustomTargetResult.visibility = View.VISIBLE
                    bindRequirementText(b.calcCustomTargetResult, custom, syncColor, primaryColor, errorColor)
                } else {
                    b.calcCustomTargetResult.visibility = View.GONE
                }

                b.calcTargetsSection.visibility = View.VISIBLE
                val remainingLabel = if (result.remainingComponentNames.size == 1) {
                    "Нужно на «${result.remainingComponentNames.first()}» (${result.remainingWeightPercent}%)"
                } else {
                    "Средний балл по оставшимся (${result.remainingComponentNames.joinToString(" + ")}, ${result.remainingWeightPercent}%)"
                }
                b.calcTargetsTitle.text = remainingLabel

                b.calcTargetsContainer.removeAllViews()
                val inflater = LayoutInflater.from(context)
                for (target in result.targets) {
                    val row = ItemCalculatorTargetBinding.inflate(inflater, b.calcTargetsContainer, false)
                    row.calcTargetLetter.text = target.label
                    val gpaText = target.gpa?.let { String.format(Locale.US, " · %.2f", it) }.orEmpty()
                    row.calcTargetThreshold.text = "от ${CourseGradeCalculator.formatScore(target.targetScore)}$gpaText"
                    row.calcTargetThreshold.setTextColor(mutedColor)
                    bindRequirementText(row.calcTargetRequirement, target, syncColor, textColor, errorColor)
                    b.calcTargetsContainer.addView(row.root)
                }
            }
        }
    }

    private fun bindRequirementText(
        view: android.widget.TextView,
        req: TargetGradeRequirement,
        securedColor: Int,
        achievableColor: Int,
        unreachableColor: Int
    ) {
        when (req.status) {
            TargetStatus.ALREADY_SECURED -> {
                view.text = context.getString(R.string.calc_status_secured)
                view.setTextColor(securedColor)
            }
            TargetStatus.ACHIEVABLE -> {
                view.text = "${CourseGradeCalculator.formatScore(req.roundedRequiredAverage)} / 100"
                view.setTextColor(achievableColor)
            }
            TargetStatus.UNREACHABLE -> {
                view.text = context.getString(R.string.calc_status_unreachable)
                view.setTextColor(unreachableColor)
            }
        }
    }
}
