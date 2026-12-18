package com.makar1.timetable.data

/**
 * Immutable grading entry in the official Final International University (FIU) scale.
 */
data class FiuGrade(
    val letter: String,
    val minScore: Int,
    val maxScore: Int,
    val gpa: Double
)

/**
 * Official Final International University numeric-to-letter grading scale.
 * Non-numeric transcript codes (NG, I, W, S, U, CS, M, T, E) are excluded by design.
 */
object FiuGradeScale {
    val A = FiuGrade(letter = "A", minScore = 90, maxScore = 100, gpa = 4.00)
    val A_MINUS = FiuGrade(letter = "A-", minScore = 85, maxScore = 89, gpa = 3.70)
    val B_PLUS = FiuGrade(letter = "B+", minScore = 80, maxScore = 84, gpa = 3.30)
    val B = FiuGrade(letter = "B", minScore = 75, maxScore = 79, gpa = 3.00)
    val B_MINUS = FiuGrade(letter = "B-", minScore = 70, maxScore = 74, gpa = 2.70)
    val C_PLUS = FiuGrade(letter = "C+", minScore = 65, maxScore = 69, gpa = 2.30)
    val C = FiuGrade(letter = "C", minScore = 60, maxScore = 64, gpa = 2.00)
    val C_MINUS = FiuGrade(letter = "C-", minScore = 57, maxScore = 59, gpa = 1.70)
    val D_PLUS = FiuGrade(letter = "D+", minScore = 54, maxScore = 56, gpa = 1.30)
    val D = FiuGrade(letter = "D", minScore = 50, maxScore = 53, gpa = 1.00)
    val D_MINUS = FiuGrade(letter = "D-", minScore = 45, maxScore = 49, gpa = 0.70)
    val F = FiuGrade(letter = "F", minScore = 0, maxScore = 44, gpa = 0.00)

    val entries: List<FiuGrade> = listOf(
        A, A_MINUS, B_PLUS, B, B_MINUS, C_PLUS, C, C_MINUS, D_PLUS, D, D_MINUS, F
    )

    val KEY_TARGETS: List<FiuGrade> = listOf(A, A_MINUS, B_PLUS, B, C, D)

    private const val EPSILON = 1e-9

    /**
     * Resolves a numeric course total (0..100) to its official FIU letter grade.
     */
    fun gradeFor(score: Double): FiuGrade {
        if (!score.isFinite()) return F
        return entries.firstOrNull { score + EPSILON >= it.minScore } ?: F
    }
}
