package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GradeDiffDetectorTest {

    @Test
    fun `detects new non-empty scores including zero and ignores ungraded items`() {
        val previous = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(
                        GradeItem("Midterm", "77"),
                        GradeItem("Activity", null),
                        GradeItem("Final", null)
                    )
                )
            )
        )
        val current = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(
                        GradeItem("Midterm", "77"),
                        GradeItem("Activity", "0"),
                        GradeItem("Final", null)
                    )
                )
            )
        )

        val changes = GradeDiffDetector.diff(previous, current)

        assertEquals(
            listOf(
                GradeChange(
                    courseId = 101L,
                    courseCode = "AINE301",
                    courseTitle = "BASIC SEARCH METHODS",
                    label = "Activity",
                    newScore = "0",
                    previousScore = null
                )
            ),
            changes
        )
    }

    @Test
    fun `detects updated scores, letter grade changes, new courses, and ignores cleared scores`() {
        val previous = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(
                        GradeItem("Midterm", "77"),
                        GradeItem("Lab", "90")
                    ),
                    letterGrade = "CB"
                )
            )
        )
        val current = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "AINE301",
                    title = "BASIC SEARCH METHODS",
                    items = listOf(
                        GradeItem("Midterm", "82"),
                        GradeItem("Lab", null)
                    ),
                    letterGrade = "BA"
                ),
                CourseGrades(
                    id = 102L,
                    code = "PHYS122",
                    title = "PHYSICS-II",
                    items = listOf(
                        GradeItem("Final", "85"),
                        GradeItem("Bütünleme", null)
                    ),
                    letterGrade = "AA"
                )
            )
        )

        val changes = GradeDiffDetector.diff(previous, current)

        assertEquals(
            listOf(
                GradeChange(101L, "AINE301", "BASIC SEARCH METHODS", "Midterm", "82", "77"),
                GradeChange(101L, "AINE301", "BASIC SEARCH METHODS", GradeDiffDetector.LETTER_GRADE_LABEL, "BA", "CB"),
                GradeChange(102L, "PHYS122", "PHYSICS-II", "Final", "85", null),
                GradeChange(102L, "PHYS122", "PHYSICS-II", GradeDiffDetector.LETTER_GRADE_LABEL, "AA", null)
            ),
            changes
        )
        assertEquals(emptyList<GradeChange>(), GradeDiffDetector.diff(current, current))
    }
}
