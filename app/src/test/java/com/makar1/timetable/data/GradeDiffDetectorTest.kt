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

    @Test
    fun `migrating Turkish baseline to standardized English emits no spurious notifications`() {
        val turkishBaseline = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "SOWO351",
                    title = "CAREER PLANNING",
                    items = listOf(
                        GradeItem("Vize", "100"),
                        GradeItem("0", null),
                        GradeItem("0", null),
                        GradeItem("Final", null),
                        GradeItem("Bütünleme", null)
                    )
                ),
                CourseGrades(
                    id = 102L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Midterm", "58"),
                        GradeItem("Kısa Sınav 1", "0"),
                        GradeItem("Proje", "0"),
                        GradeItem("Devam", "0"),
                        GradeItem("Vize2", "0"),
                        GradeItem("Vize3", "0"),
                        GradeItem("Final", null),
                        GradeItem("Bütünleme", null)
                    )
                )
            )
        )
        val englishCurrent = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 101L,
                    code = "SOWO351",
                    title = "CAREER PLANNING",
                    items = listOf(
                        GradeItem("Midterm", "100"),
                        GradeItem("Final", null)
                    )
                ),
                CourseGrades(
                    id = 102L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Midterm", "58"),
                        GradeItem("Quiz 1", "0"),
                        GradeItem("Project", "0"),
                        GradeItem("Attendance", "0"),
                        GradeItem("Final", null)
                    )
                )
            )
        )

        assertEquals(emptyList<GradeChange>(), GradeDiffDetector.diff(turkishBaseline, englishCurrent))
    }

    @Test
    fun `notifies with English label when a renamed component updates or a previously hidden template slot receives a score greater than zero`() {
        val legacyTurkishBaseline = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 201L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Vize", "58"),
                        GradeItem("Vize2", "0"),
                        GradeItem("Final", null),
                        GradeItem("Bütünleme", null)
                    )
                )
            )
        )
        val updatedEnglishCurrent = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 201L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Midterm", "62"),
                        GradeItem("Midterm 2", "75"),
                        GradeItem("Final", null),
                        GradeItem("Resit", "80")
                    )
                )
            )
        )

        assertEquals(
            listOf(
                GradeChange(201L, "MATH225", "DIFFERENTIAL EQUATIONS", "Midterm", "62", "58"),
                GradeChange(201L, "MATH225", "DIFFERENTIAL EQUATIONS", "Midterm 2", "75", null),
                GradeChange(201L, "MATH225", "DIFFERENTIAL EQUATIONS", "Resit", "80", null)
            ),
            GradeDiffDetector.diff(legacyTurkishBaseline, updatedEnglishCurrent)
        )

        // Post-upgrade baseline (where Midterm 2 & Extra Exam were hidden) also detects newly posted scores
        val cleanBaseline = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 201L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Midterm", "62"),
                        GradeItem("Final", null)
                    )
                )
            )
        )
        val withExtraExam = FinalGradesSnapshot(
            courses = listOf(
                CourseGrades(
                    id = 201L,
                    code = "MATH225",
                    title = "DIFFERENTIAL EQUATIONS",
                    items = listOf(
                        GradeItem("Midterm", "62"),
                        GradeItem("Midterm 2", "70"),
                        GradeItem("Final", null),
                        GradeItem("Extra Exam", "90")
                    )
                )
            )
        )

        assertEquals(
            listOf(
                GradeChange(201L, "MATH225", "DIFFERENTIAL EQUATIONS", "Midterm 2", "70", null),
                GradeChange(201L, "MATH225", "DIFFERENTIAL EQUATIONS", "Extra Exam", "90", null)
            ),
            GradeDiffDetector.diff(cleanBaseline, withExtraExam)
        )
    }
}
