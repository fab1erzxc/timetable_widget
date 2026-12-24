package com.makar1.timetable.data

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

enum class WeightPreset(val weights: List<Int>) {
    SPLIT_40_60(listOf(40, 60)),
    SPLIT_30_20_50(listOf(30, 20, 50)),
    SPLIT_30_30_40(listOf(30, 30, 40)),
    SPLIT_50_50(listOf(50, 50))
}

data class GradeComponentInput(
    val name: String,
    val rawScore: String?,
    val weightPercent: Int,
    val treatAsUngraded: Boolean = false
) {
    val numericScore: Double?
        get() = CourseGradeCalculator.parseScore(rawScore)

    val hasRawNumericScore: Boolean
        get() = numericScore != null

    val isGraded: Boolean
        get() = numericScore != null && !treatAsUngraded
}

enum class TargetStatus {
    ALREADY_SECURED,
    ACHIEVABLE,
    UNREACHABLE
}

data class TargetGradeRequirement(
    val label: String,
    val targetScore: Double,
    val gpa: Double?,
    val requiredAverage: Double,
    val roundedRequiredAverage: Double,
    val status: TargetStatus
)

sealed interface CourseCalculationResult {
    data class InvalidWeights(
        val totalWeightPercent: Int,
        val hasNegativeWeight: Boolean = false
    ) : CourseCalculationResult

    data class Completed(
        val finalScore: Double,
        val letterGrade: FiuGrade
    ) : CourseCalculationResult

    data class InProgress(
        val earnedPoints: Double,
        val gradedWeightPercent: Int,
        val remainingWeightPercent: Int,
        val remainingComponentNames: List<String>,
        val maxPossibleScore: Double,
        val maxPossibleGrade: FiuGrade,
        val targets: List<TargetGradeRequirement>,
        val customTarget: TargetGradeRequirement? = null
    ) : CourseCalculationResult
}

enum class CourseCardGoalTone {
    SECURED,
    ACHIEVABLE,
    UNREACHABLE,
    COMPLETED
}

data class CourseCardGoalSummary(
    val text: String,
    val tone: CourseCardGoalTone
)

/**
 * Pure domain calculator for per-course target scores on the official FIU grading scale.
 */
object CourseGradeCalculator {

    private const val EPSILON = 1e-9

    fun parseScore(raw: String?): Double? =
        raw?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it.isFinite() }

    /**
     * Formats a score to at most one decimal place without rounding up across a grade boundary.
     */
    fun formatScore(value: Double): String {
        if (!value.isFinite()) return "0"
        val truncated = floor(value * 10.0 + EPSILON) / 10.0
        val asInt = truncated.toInt()
        return if (abs(truncated - asInt) < EPSILON) {
            asInt.toString()
        } else {
            String.format(Locale.US, "%.1f", truncated)
        }
    }

    fun buildInputs(
        course: CourseGrades,
        savedWeights: CourseWeightsConfig? = null
    ): List<GradeComponentInput> {
        val items = course.items
        if (items.isEmpty()) return emptyList()

        if (savedWeights != null && savedWeights.components.isNotEmpty()) {
            val savedByName = savedWeights.components
                .groupBy { normalizeName(it.name) }
                .mapValues { it.value.toMutableList() }
            return items.map { item ->
                val matched = savedByName[normalizeName(item.name)]?.removeFirstOrNull()
                val parsedScore = parseScore(item.score)
                val keepUngraded = (matched?.treatAsUngraded ?: false) &&
                    (parsedScore == null || parsedScore == 0.0)
                GradeComponentInput(
                    name = item.name,
                    rawScore = item.score,
                    weightPercent = matched?.weightPercent?.coerceAtLeast(0) ?: 0,
                    treatAsUngraded = keepUngraded
                )
            }
        }

        val initial = items.map { item ->
            GradeComponentInput(
                name = item.name,
                rawScore = item.score,
                weightPercent = 0,
                treatAsUngraded = false
            )
        }

        val regularIndices = regularComponentIndices(initial)
        return if (regularIndices.size == 2) {
            applyPreset(initial, WeightPreset.SPLIT_40_60)
        } else {
            initial
        }
    }

    fun applyPreset(
        components: List<GradeComponentInput>,
        preset: WeightPreset
    ): List<GradeComponentInput> {
        if (components.isEmpty()) return emptyList()

        val regularIndices = regularComponentIndices(components)
        val candidateIndices = if (regularIndices.isNotEmpty()) regularIndices else components.indices.toList()
        val finalIndex = candidateIndices.lastOrNull { isFinalComponent(components[it].name) }

        val assigned = IntArray(components.size) { 0 }
        if (finalIndex != null) {
            assigned[finalIndex] = preset.weights.last()
            val nonFinalWeights = preset.weights.dropLast(1)
            val nonFinalIndices = candidateIndices.filter { it != finalIndex }
            nonFinalIndices.zip(nonFinalWeights).forEach { (idx, weight) ->
                assigned[idx] = weight
            }
        } else {
            candidateIndices.zip(preset.weights).forEach { (idx, weight) ->
                assigned[idx] = weight
            }
        }

        return components.mapIndexed { index, component ->
            component.copy(weightPercent = assigned[index])
        }
    }

    fun calculate(
        components: List<GradeComponentInput>,
        customTargetScore: Double? = null,
        targets: List<FiuGrade> = FiuGradeScale.KEY_TARGETS
    ): CourseCalculationResult {
        if (components.any { it.weightPercent < 0 }) {
            val total = components.filter { it.weightPercent > 0 }.sumOf { it.weightPercent }
            return CourseCalculationResult.InvalidWeights(
                totalWeightPercent = total,
                hasNegativeWeight = true
            )
        }

        val active = components.filter { it.weightPercent > 0 }
        val totalWeight = active.sumOf { it.weightPercent }
        if (totalWeight != 100) {
            return CourseCalculationResult.InvalidWeights(totalWeightPercent = totalWeight)
        }

        val graded = active.filter { it.isGraded }
        val remaining = active.filter { !it.isGraded }

        val earnedPoints = graded.sumOf { (it.numericScore ?: 0.0) * it.weightPercent / 100.0 }
        val gradedWeight = graded.sumOf { it.weightPercent }
        val remainingWeight = remaining.sumOf { it.weightPercent }

        if (remainingWeight == 0) {
            return CourseCalculationResult.Completed(
                finalScore = earnedPoints,
                letterGrade = FiuGradeScale.gradeFor(earnedPoints)
            )
        }

        val maxPossible = earnedPoints + remainingWeight.toDouble()
        val letterTargets = targets.map { grade ->
            evaluateTarget(
                label = grade.letter,
                targetScore = grade.minScore.toDouble(),
                gpa = grade.gpa,
                earnedPoints = earnedPoints,
                remainingWeightPercent = remainingWeight
            )
        }

        val customRequirement = customTargetScore
            ?.takeIf { it.isFinite() && it in 0.0..100.0 }
            ?.let { score ->
                evaluateTarget(
                    label = FiuGradeScale.gradeFor(score).letter,
                    targetScore = score,
                    gpa = FiuGradeScale.gradeFor(score).gpa,
                    earnedPoints = earnedPoints,
                    remainingWeightPercent = remainingWeight
                )
            }

        return CourseCalculationResult.InProgress(
            earnedPoints = earnedPoints,
            gradedWeightPercent = gradedWeight,
            remainingWeightPercent = remainingWeight,
            remainingComponentNames = remaining.map { it.name },
            maxPossibleScore = maxPossible,
            maxPossibleGrade = FiuGradeScale.gradeFor(maxPossible),
            targets = letterTargets,
            customTarget = customRequirement
        )
    }

    /**
     * Produces a compact one-line goal summary for a course card strictly from explicitly saved
     * weights (Развесовка). Returns null if the user has not saved weights or they do not sum to 100%.
     */
    fun cardGoalSummary(
        course: CourseGrades,
        savedWeights: CourseWeightsConfig?
    ): CourseCardGoalSummary? {
        if (savedWeights == null || savedWeights.components.isEmpty() || course.items.isEmpty()) {
            return null
        }
        val inputs = buildInputs(course, savedWeights)
        return when (val result = calculate(inputs, savedWeights.customTargetScore)) {
            is CourseCalculationResult.InvalidWeights -> null
            is CourseCalculationResult.Completed -> CourseCardGoalSummary(
                text = "Итог: ${formatScore(result.finalScore)} (${result.letterGrade.letter})",
                tone = CourseCardGoalTone.COMPLETED
            )
            is CourseCalculationResult.InProgress -> formatInProgressGoalSummary(result)
        }
    }

    private fun formatInProgressGoalSummary(
        result: CourseCalculationResult.InProgress
    ): CourseCardGoalSummary {
        val remainingSuffix = if (result.remainingComponentNames.size == 1) {
            "на ${result.remainingComponentNames.first()}"
        } else {
            "в среднем по оставшимся"
        }

        val custom = result.customTarget
        if (custom != null) {
            val targetText = formatScore(custom.targetScore)
            return when (custom.status) {
                TargetStatus.ALREADY_SECURED -> CourseCardGoalSummary(
                    text = "Цель $targetText (${custom.label}) гарантирована",
                    tone = CourseCardGoalTone.SECURED
                )
                TargetStatus.ACHIEVABLE -> CourseCardGoalSummary(
                    text = "Для цели $targetText нужно ${formatScore(custom.roundedRequiredAverage)} $remainingSuffix",
                    tone = CourseCardGoalTone.ACHIEVABLE
                )
                TargetStatus.UNREACHABLE -> CourseCardGoalSummary(
                    text = "Цель $targetText недостижима",
                    tone = CourseCardGoalTone.UNREACHABLE
                )
            }
        }

        val bestTarget = result.targets.firstOrNull {
            it.status == TargetStatus.ALREADY_SECURED || it.status == TargetStatus.ACHIEVABLE
        }
        return when (bestTarget?.status) {
            TargetStatus.ALREADY_SECURED -> CourseCardGoalSummary(
                text = "${bestTarget.label} гарантирована",
                tone = CourseCardGoalTone.SECURED
            )
            TargetStatus.ACHIEVABLE -> CourseCardGoalSummary(
                text = "Для ${bestTarget.label} нужно ${formatScore(bestTarget.roundedRequiredAverage)} $remainingSuffix",
                tone = CourseCardGoalTone.ACHIEVABLE
            )
            TargetStatus.UNREACHABLE, null -> {
                val lowestLetter = result.targets.lastOrNull()?.label ?: FiuGradeScale.D.letter
                CourseCardGoalSummary(
                    text = "Цель $lowestLetter недостижима",
                    tone = CourseCardGoalTone.UNREACHABLE
                )
            }
        }
    }

    private fun evaluateTarget(
        label: String,
        targetScore: Double,
        gpa: Double?,
        earnedPoints: Double,
        remainingWeightPercent: Int
    ): TargetGradeRequirement {
        val rawRequired = (targetScore - earnedPoints) * 100.0 / remainingWeightPercent
        return when {
            rawRequired <= EPSILON -> TargetGradeRequirement(
                label = label,
                targetScore = targetScore,
                gpa = gpa,
                requiredAverage = 0.0,
                roundedRequiredAverage = 0.0,
                status = TargetStatus.ALREADY_SECURED
            )
            rawRequired > 100.0 + EPSILON -> TargetGradeRequirement(
                label = label,
                targetScore = targetScore,
                gpa = gpa,
                requiredAverage = rawRequired,
                roundedRequiredAverage = ceil(rawRequired * 10.0 - EPSILON) / 10.0,
                status = TargetStatus.UNREACHABLE
            )
            else -> {
                val clamped = rawRequired.coerceIn(0.0, 100.0)
                val rounded = (ceil(clamped * 10.0 - EPSILON) / 10.0).coerceAtMost(100.0)
                TargetGradeRequirement(
                    label = label,
                    targetScore = targetScore,
                    gpa = gpa,
                    requiredAverage = clamped,
                    roundedRequiredAverage = rounded,
                    status = TargetStatus.ACHIEVABLE
                )
            }
        }
    }

    private fun regularComponentIndices(components: List<GradeComponentInput>): List<Int> =
        components.indices.filter { !isResitOrExtraComponent(components[it].name) }

    private fun isFinalComponent(name: String): Boolean =
        normalizeName(name).contains("final")

    private fun isResitOrExtraComponent(name: String): Boolean {
        val normalized = normalizeName(name)
        return normalized.contains("resit") ||
            normalized.contains("extra exam") ||
            normalized.contains("make-up") ||
            normalized.contains("makeup")
    }

    private fun normalizeName(name: String): String =
        GradeTermNormalizer.canonicalComponentKey(name)
}
