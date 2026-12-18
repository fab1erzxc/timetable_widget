package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FiuGradeScaleTest {

    @Test
    fun `official FIU scale defines exact 12 grades with thresholds and GPA points`() {
        val expected = listOf(
            Triple("A", 90, 4.00),
            Triple("A-", 85, 3.70),
            Triple("B+", 80, 3.30),
            Triple("B", 75, 3.00),
            Triple("B-", 70, 2.70),
            Triple("C+", 65, 2.30),
            Triple("C", 60, 2.00),
            Triple("C-", 57, 1.70),
            Triple("D+", 54, 1.30),
            Triple("D", 50, 1.00),
            Triple("D-", 45, 0.70),
            Triple("F", 0, 0.00)
        )

        assertEquals(expected.size, FiuGradeScale.entries.size)
        expected.forEachIndexed { index, (letter, minScore, gpa) ->
            val actual = FiuGradeScale.entries[index]
            assertEquals(letter, actual.letter)
            assertEquals(minScore, actual.minScore)
            assertEquals(gpa, actual.gpa, 0.001)
        }
    }

    @Test
    fun `gradeFor resolves all FIU boundary thresholds accurately`() {
        assertEquals("F", FiuGradeScale.gradeFor(-5.0).letter)
        assertEquals("F", FiuGradeScale.gradeFor(0.0).letter)
        assertEquals("F", FiuGradeScale.gradeFor(44.0).letter)
        assertEquals("F", FiuGradeScale.gradeFor(44.99).letter)
        assertEquals("D-", FiuGradeScale.gradeFor(45.0).letter)
        assertEquals("D-", FiuGradeScale.gradeFor(49.0).letter)
        assertEquals("D", FiuGradeScale.gradeFor(50.0).letter)
        assertEquals("D", FiuGradeScale.gradeFor(53.9).letter)
        assertEquals("D+", FiuGradeScale.gradeFor(54.0).letter)
        assertEquals("D+", FiuGradeScale.gradeFor(56.0).letter)
        assertEquals("C-", FiuGradeScale.gradeFor(57.0).letter)
        assertEquals("C-", FiuGradeScale.gradeFor(59.0).letter)
        assertEquals("C", FiuGradeScale.gradeFor(60.0).letter)
        assertEquals("C", FiuGradeScale.gradeFor(64.0).letter)
        assertEquals("C+", FiuGradeScale.gradeFor(65.0).letter)
        assertEquals("C+", FiuGradeScale.gradeFor(69.0).letter)
        assertEquals("B-", FiuGradeScale.gradeFor(70.0).letter)
        assertEquals("B-", FiuGradeScale.gradeFor(74.0).letter)
        assertEquals("B", FiuGradeScale.gradeFor(75.0).letter)
        assertEquals("B", FiuGradeScale.gradeFor(79.0).letter)
        assertEquals("B+", FiuGradeScale.gradeFor(80.0).letter)
        assertEquals("B+", FiuGradeScale.gradeFor(84.0).letter)
        assertEquals("A-", FiuGradeScale.gradeFor(85.0).letter)
        assertEquals("A-", FiuGradeScale.gradeFor(89.0).letter)
        assertEquals("A-", FiuGradeScale.gradeFor(89.99).letter)
        assertEquals("A", FiuGradeScale.gradeFor(90.0).letter)
        assertEquals("A", FiuGradeScale.gradeFor(100.0).letter)
        assertEquals("A", FiuGradeScale.gradeFor(105.0).letter)
    }

    @Test
    fun `key targets contain A, A-, B+, B, C, and D in descending order`() {
        assertEquals(
            listOf("A", "A-", "B+", "B", "C", "D"),
            FiuGradeScale.KEY_TARGETS.map { it.letter }
        )
    }
}
