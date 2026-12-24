package com.makar1.timetable.ui.income

import android.content.res.ColorStateList
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.makar1.timetable.R
import com.makar1.timetable.data.IncomeCalculator
import com.makar1.timetable.data.IncomeEntry
import com.makar1.timetable.data.IncomePeriodDelta
import com.makar1.timetable.data.IncomePeriodMode
import com.makar1.timetable.data.IncomeSummary
import com.makar1.timetable.databinding.ItemIncomeDayBinding
import com.makar1.timetable.databinding.ItemIncomeEntryBinding
import com.makar1.timetable.databinding.ScreenIncomeBinding
import com.makar1.timetable.util.EventFormat
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Renders the Income tab (period switch, < / > navigation, Actual vs Forecast breakdown,
 * configurable share %, and paid visit cards) using XML Views + ViewBinding.
 */
class IncomeScreen(
    private val binding: ScreenIncomeBinding,
    private val onModeSelected: (IncomePeriodMode) -> Unit,
    private val onPrevClicked: () -> Unit,
    private val onNextClicked: () -> Unit,
    private val onRefreshClicked: () -> Unit,
    private val onSharePercentChanged: (String) -> Unit,
    private val onOpenSettings: () -> Unit
) {

    private var rendering = false
    private var currentSharePercent: Int = IncomeCalculator.DEFAULT_SHARE_PERCENT

    init {
        binding.incomeOpenSettingsButton.setOnClickListener { onOpenSettings() }

        binding.incomePeriodModeGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || rendering) return@addOnButtonCheckedListener
            val mode = MODE_BUTTONS.firstOrNull { it.first == checkedId }?.second
                ?: IncomePeriodMode.HALF_MONTH
            onModeSelected(mode)
        }

        binding.incomePrevBtn.setOnClickListener { onPrevClicked() }
        binding.incomeNextBtn.setOnClickListener { onNextClicked() }
        binding.incomeRefreshBtn.setOnClickListener { onRefreshClicked() }
        binding.incomeShareBtn.setOnClickListener { showShareDialog() }
    }

    fun setVisible(visible: Boolean) {
        binding.root.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun render(state: IncomeUiState) {
        rendering = true
        try {
            currentSharePercent = state.sharePercent
            if (!state.isLoggedIn) {
                binding.incomeConnectCard.visibility = View.VISIBLE
                binding.incomeContentGroup.visibility = View.GONE
                return
            }
            binding.incomeConnectCard.visibility = View.GONE
            binding.incomeContentGroup.visibility = View.VISIBLE

            val modeBtn = MODE_BUTTONS.first { it.second == state.mode }.first
            if (binding.incomePeriodModeGroup.checkedButtonId != modeBtn) {
                binding.incomePeriodModeGroup.check(modeBtn)
            }

            binding.incomePeriodLabel.text = state.period.formatLabel()
            binding.incomeShareBtn.text = "Доля: ${state.sharePercent}%"
            binding.incomeRefreshBtn.isEnabled = !state.isLoading
            binding.incomeRefreshBtn.text = binding.root.context.getString(
                if (state.isLoading) R.string.grades_refreshing else R.string.action_refresh
            )

            renderMeta(state)
            renderError(state.errorMessage, state.updatedAt > 0L)
            renderSummary(state.summary, state.delta, state.sharePercent)
            renderEntries(state.summary, state.isLoading)
        } finally {
            rendering = false
        }
    }

    private fun renderMeta(state: IncomeUiState) {
        val text = when {
            state.updatedAt > 0L && state.isFromCache ->
                "Кэш · обновлено ${EventFormat.formatTime(state.updatedAt)}"
            state.updatedAt > 0L ->
                "Обновлено ${EventFormat.formatTime(state.updatedAt)}"
            state.isLoading -> "Загрузка записей…"
            else -> ""
        }
        binding.incomeMetaText.text = text
        binding.incomeMetaText.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    private fun renderError(errorMessage: String?, hasCachedData: Boolean) {
        if (errorMessage.isNullOrBlank()) {
            binding.incomeErrorCard.visibility = View.GONE
        } else {
            binding.incomeErrorCard.visibility = View.VISIBLE
            binding.incomeErrorTitle.text = if (hasCachedData) {
                "Показаны сохранённые данные"
            } else {
                "Не удалось загрузить данные"
            }
            binding.incomeErrorBody.text = errorMessage
        }
    }

    private fun renderSummary(
        summary: IncomeSummary?,
        delta: IncomePeriodDelta?,
        sharePercent: Int
    ) {
        if (summary == null) {
            val zero = IncomeCalculator.formatMoney(0L, IncomeCalculator.DEFAULT_CURRENCY_SYMBOL)
            binding.incomeTotalValue.text = zero
            binding.incomeTotalMeta.text = "Нет данных"
            binding.incomeMetricsLine.visibility = View.GONE
            binding.incomeDeltaLine.visibility = View.GONE
            binding.incomeActualValue.text = zero
            binding.incomeActualMeta.text = "0 записей"
            binding.incomeForecastValue.text = zero
            binding.incomeForecastMeta.text = "0 записей"
            return
        }

        val currency = summary.currencySymbol
        binding.incomeTotalValue.text = IncomeCalculator.formatMoney(summary.totalCents, currency)
        val totalGross = IncomeCalculator.formatMoney(summary.totalGrossCents, currency)
        binding.incomeTotalMeta.text =
            "выручка $totalGross · доля $sharePercent%"

        val metricsLine = IncomeCalculator.formatMetricsLine(summary)
        if (metricsLine.isNullOrBlank()) {
            binding.incomeMetricsLine.visibility = View.GONE
        } else {
            binding.incomeMetricsLine.visibility = View.VISIBLE
            binding.incomeMetricsLine.text = metricsLine
        }

        if (delta == null) {
            binding.incomeDeltaLine.visibility = View.GONE
        } else {
            val colorRes = when {
                delta.percentChange > 0 -> R.color.sync
                delta.percentChange < 0 -> R.color.error
                else -> R.color.muted
            }
            binding.incomeDeltaLine.visibility = View.VISIBLE
            binding.incomeDeltaLine.text = IncomeCalculator.formatDelta(delta)
            binding.incomeDeltaLine.setTextColor(
                ContextCompat.getColor(binding.root.context, colorRes)
            )
        }

        binding.incomeActualValue.text = IncomeCalculator.formatMoney(summary.actualCents, currency)
        binding.incomeActualMeta.text = IncomeCalculator.formatVisitsCount(summary.actualCount)

        binding.incomeForecastValue.text = IncomeCalculator.formatMoney(summary.forecastCents, currency)
        binding.incomeForecastMeta.text = IncomeCalculator.formatVisitsCount(summary.forecastCount)
    }

    private fun renderEntries(summary: IncomeSummary?, isLoading: Boolean) {
        val container = binding.incomeEntriesContainer
        container.removeAllViews()

        val groups = summary?.dayGroups.orEmpty()
        binding.incomeEmptyText.visibility =
            if (groups.isEmpty() && !isLoading) View.VISIBLE else View.GONE

        if (groups.isEmpty() || summary == null) return

        val inflater = LayoutInflater.from(container.context)
        for (group in groups) {
            val header = ItemIncomeDayBinding.inflate(inflater, container, false)
            header.incomeDayDate.text = IncomeCalculator.formatDayGroupDate(group.date)
            header.incomeDaySubtotal.text =
                IncomeCalculator.formatDayGroupSubtotal(group, summary.currencySymbol)
            container.addView(header.root)

            for (entry in group.items) {
                val card = ItemIncomeEntryBinding.inflate(inflater, container, false)
                bindEntry(card, entry, summary.currencySymbol)
                container.addView(card.root)
            }
        }
    }

    private fun bindEntry(
        card: ItemIncomeEntryBinding,
        entry: IncomeEntry,
        currencySymbol: String
    ) {
        val context = card.root.context
        val event = entry.event
        val startDt = EventFormat.parse(event.start)

        card.entryDate.text = startDt?.format(SHORT_DATE_FORMAT) ?: event.start.take(10)
        card.entryTime.text = EventFormat.hhmm(event.start)

        val accentColor = ContextCompat.getColor(
            context,
            if (entry.isForecast) R.color.work else R.color.sync
        )
        val softColor = ContextCompat.getColor(
            context,
            if (entry.isForecast) R.color.work_soft else R.color.study_soft
        )
        card.entryAccentBar.backgroundTintList = ColorStateList.valueOf(accentColor)
        card.entryKicker.text = if (entry.isForecast) "Прогноз" else "Факт"
        card.entryKicker.setTextColor(accentColor)

        card.entryTitle.text = EventFormat.displayTitle(event)
        val client = event.client?.trim().orEmpty()
        if (client.isNotBlank()) {
            card.entryClient.visibility = View.VISIBLE
            card.entryClient.text = client
        } else {
            card.entryClient.visibility = View.GONE
        }

        card.entryMasterAmount.text =
            "+${IncomeCalculator.formatMoney(entry.masterShareCents, currencySymbol)}"
        card.entryMasterAmount.setTextColor(accentColor)
        card.entryMasterAmount.backgroundTintList = ColorStateList.valueOf(softColor)
        card.entryClientAmount.text =
            "от ${IncomeCalculator.formatMoney(entry.clientPriceCents, currencySymbol)}"
    }

    private fun showShareDialog() {
        val context = binding.root.context
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = context.getString(R.string.income_share_dialog_hint)
            setText(currentSharePercent.toString())
            setSelection(text.length)
        }
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(context).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.income_share_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.action_save_share) { _, _ ->
                onSharePercentChanged(input.text?.toString().orEmpty())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private companion object {
        val SHORT_DATE_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("d MMM", Locale("ru"))

        val MODE_BUTTONS = listOf(
            R.id.incomeModeHalfMonthBtn to IncomePeriodMode.HALF_MONTH,
            R.id.incomeModeMonthBtn to IncomePeriodMode.MONTH
        )
    }
}
