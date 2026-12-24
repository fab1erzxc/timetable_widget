package com.makar1.timetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseGradeCalculatorTest {

    @Test
    fun `rejects active weight sum not equal to 100 and ignores zero-weight inactive components`() {
        val under = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "77", weightPercent = 40),
                GradeComponentInput("Final", null, weightPercent = 50)
            )
        )
        assertEquals(CourseCalculationResult.InvalidWeights(totalWeightPercent = 90), under)

        val over = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "77", weightPercent = 50),
                GradeComponentInput("Final", null, weightPercent = 60)
            )
        )
        assertEquals(CourseCalculationResult.InvalidWeights(totalWeightPercent = 110), over)

        val negative = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "77", weightPercent = -10),
                GradeComponentInput("Final", null, weightPercent = 100)
            )
        )
        assertEquals(
            CourseCalculationResult.InvalidWeights(totalWeightPercent = 100, hasNegativeWeight = true),
            negative
        )

        // Zero-weight Bütünleme does not invalidate a 40/60 active split
        val withZeroInactive = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "80", weightPercent = 40),
                GradeComponentInput("Final", null, weightPercent = 60),
                GradeComponentInput("Bütünleme", null, weightPercent = 0)
            )
        )
        assertTrue(withZeroInactive is CourseCalculationResult.InProgress)
        val inProgress = withZeroInactive as CourseCalculationResult.InProgress
        assertEquals(listOf("Final"), inProgress.remainingComponentNames)
        assertEquals(60, inProgress.remainingWeightPercent)
    }

    @Test
    fun `calculates required Final score with ALREADY_SECURED, ACHIEVABLE, and UNREACHABLE classifications`() {
        // Midterm 60 * 0.4 = 24.0 earned; Final = 60% remaining; maxPossible = 84.0 (B+)
        val result = CourseGradeCalculator.calculate(
            components = listOf(
                GradeComponentInput("Midterm", "60", weightPercent = 40),
                GradeComponentInput("Final", null, weightPercent = 60)
            ),
            customTargetScore = 72.0
        ) as CourseCalculationResult.InProgress

        assertEquals(24.0, result.earnedPoints, 0.001)
        assertEquals(40, result.gradedWeightPercent)
        assertEquals(60, result.remainingWeightPercent)
        assertEquals(84.0, result.maxPossibleScore, 0.001)
        assertEquals("B+", result.maxPossibleGrade.letter)

        val byLetter = result.targets.associateBy { it.label }

        // A (90): (90 - 24) / 0.6 = 110.0 -> UNREACHABLE
        assertEquals(TargetStatus.UNREACHABLE, byLetter.getValue("A").status)
        assertEquals(110.0, byLetter.getValue("A").requiredAverage, 0.001)

        // A- (85): (85 - 24) / 0.6 = 101.666 -> UNREACHABLE
        assertEquals(TargetStatus.UNREACHABLE, byLetter.getValue("A-").status)

        // B+ (80): (80 - 24) / 0.6 = 93.333 -> ACHIEVABLE, rounded up to 93.4
        assertEquals(TargetStatus.ACHIEVABLE, byLetter.getValue("B+").status)
        assertEquals(93.4, byLetter.getValue("B+").roundedRequiredAverage, 0.001)

        // B (75): (75 - 24) / 0.6 = 85.0 -> ACHIEVABLE, exact 85.0
        assertEquals(TargetStatus.ACHIEVABLE, byLetter.getValue("B").status)
        assertEquals(85.0, byLetter.getValue("B").roundedRequiredAverage, 0.001)

        // C (60): (60 - 24) / 0.6 = 60.0 -> ACHIEVABLE
        assertEquals(TargetStatus.ACHIEVABLE, byLetter.getValue("C").status)
        assertEquals(60.0, byLetter.getValue("C").roundedRequiredAverage, 0.001)

        // D (50): (50 - 24) / 0.6 = 43.333 -> ACHIEVABLE, rounded up to 43.4
        assertEquals(TargetStatus.ACHIEVABLE, byLetter.getValue("D").status)
        assertEquals(43.4, byLetter.getValue("D").roundedRequiredAverage, 0.001)

        // Custom target 72 (B-): (72 - 24) / 0.6 = 80.0
        val custom = result.customTarget
        assertNotNull(custom)
        assertEquals("B-", custom!!.label)
        assertEquals(TargetStatus.ACHIEVABLE, custom.status)
        assertEquals(80.0, custom.roundedRequiredAverage, 0.001)
    }

    @Test
    fun `marks targets as ALREADY_SECURED when earned points already meet or exceed threshold`() {
        // Midterm 90 * 0.4 + Quiz 90 * 0.2 = 54.0 earned -> D (50) is already secured!
        val result = CourseGradeCalculator.calculate(
            components = listOf(
                GradeComponentInput("Midterm", "90", weightPercent = 40),
                GradeComponentInput("Quiz", "90", weightPercent = 20),
                GradeComponentInput("Final", null, weightPercent = 40)
            )
        ) as CourseCalculationResult.InProgress

        val byLetter = result.targets.associateBy { it.label }
        assertEquals(TargetStatus.ALREADY_SECURED, byLetter.getValue("D").status)
        assertEquals(0.0, byLetter.getValue("D").roundedRequiredAverage, 0.001)

        // A (90): (90 - 54) / 0.4 = 90.0 -> ACHIEVABLE
        assertEquals(TargetStatus.ACHIEVABLE, byLetter.getValue("A").status)
        assertEquals(90.0, byLetter.getValue("A").roundedRequiredAverage, 0.001)
    }

    @Test
    fun `treatAsUngraded excludes SIS placeholder zero from earned points and adds its weight to remaining`() {
        // Without flag: Midterm 80 (30%) = 24, Activity 0 (20%) = 0, Final null (50%) -> earned 24, remaining 50%, max 74
        val withZeroCounted = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "80", weightPercent = 30),
                GradeComponentInput("Activity", "0", weightPercent = 20, treatAsUngraded = false),
                GradeComponentInput("Final", null, weightPercent = 50)
            )
        ) as CourseCalculationResult.InProgress

        assertEquals(50, withZeroCounted.remainingWeightPercent)
        assertEquals(74.0, withZeroCounted.maxPossibleScore, 0.001)
        assertEquals(
            TargetStatus.UNREACHABLE,
            withZeroCounted.targets.first { it.label == "B" }.status
        )

        // With treatAsUngraded=true: Activity 0 is treated as remaining -> remaining 70%, max 94 (A)
        val withZeroUngraded = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "80", weightPercent = 30),
                GradeComponentInput("Activity", "0", weightPercent = 20, treatAsUngraded = true),
                GradeComponentInput("Final", null, weightPercent = 50)
            )
        ) as CourseCalculationResult.InProgress

        assertEquals(70, withZeroUngraded.remainingWeightPercent)
        assertEquals(listOf("Activity", "Final"), withZeroUngraded.remainingComponentNames)
        assertEquals(94.0, withZeroUngraded.maxPossibleScore, 0.001)
        assertEquals("A", withZeroUngraded.maxPossibleGrade.letter)

        // For A (90): (90 - 24) / 0.7 = 94.285 -> 94.3 average across Activity & Final
        val targetA = withZeroUngraded.targets.first { it.label == "A" }
        assertEquals(TargetStatus.ACHIEVABLE, targetA.status)
        assertEquals(94.3, targetA.roundedRequiredAverage, 0.001)
    }

    @Test
    fun `returns Completed with final score and FIU letter when 100 percent of active components are graded`() {
        val result = CourseGradeCalculator.calculate(
            listOf(
                GradeComponentInput("Midterm", "80", weightPercent = 40),
                GradeComponentInput("Final", "90", weightPercent = 60)
            )
        )

        assertTrue(result is CourseCalculationResult.Completed)
        val completed = result as CourseCalculationResult.Completed
        assertEquals(86.0, completed.finalScore, 0.001)
        assertEquals("A-", completed.letterGrade.letter)
        assertEquals(3.70, completed.letterGrade.gpa, 0.001)
    }

    @Test
    fun `buildInputs defaults two regular components to 40-60 and restores saved weights across SIS updates`() {
        val course = CourseGrades(
            id = 101L,
            code = "AINE301",
            title = "BASIC SEARCH METHODS",
            items = listOf(
                GradeItem("Midterm", "77"),
                GradeItem("Final", null),
                GradeItem("Bütünleme", null)
            )
        )

        val defaultInputs = CourseGradeCalculator.buildInputs(course, savedWeights = null)
        assertEquals(listOf(40, 60, 0), defaultInputs.map { it.weightPercent })

        // Presets assign Final to last weight and keep Bütünleme at 0
        val threeCompCourse = CourseGrades(
            id = 102L,
            code = "PHYS122",
            title = "PHYSICS-II",
            items = listOf(
                GradeItem("Midterm", "70"),
                GradeItem("Activity", "0"),
                GradeItem("Final", null),
                GradeItem("Bütünleme", null)
            )
        )
        val rawThree = CourseGradeCalculator.buildInputs(threeCompCourse, savedWeights = null)
        val preset302050 = CourseGradeCalculator.applyPreset(rawThree, WeightPreset.SPLIT_30_20_50)
        assertEquals(listOf(30, 20, 50, 0), preset302050.map { it.weightPercent })

        val preset303040 = CourseGradeCalculator.applyPreset(rawThree, WeightPreset.SPLIT_30_30_40)
        assertEquals(listOf(30, 30, 40, 0), preset303040.map { it.weightPercent })

        val preset5050 = CourseGradeCalculator.applyPreset(defaultInputs, WeightPreset.SPLIT_50_50)
        assertEquals(listOf(50, 50, 0), preset5050.map { it.weightPercent })

        // Restoring saved config preserves weights & treatAsUngraded even when SIS updates scores
        val saved = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 30, treatAsUngraded = false),
                ComponentWeightConfig("Activity", 20, treatAsUngraded = true),
                ComponentWeightConfig("Final", 50, treatAsUngraded = false)
            ),
            customTargetScore = 82.0
        )
        val updatedCourse = threeCompCourse.copy(
            items = listOf(
                GradeItem("Midterm", "75"),
                GradeItem("Activity", "0"),
                GradeItem("Final", "88"),
                GradeItem("Bütünleme", null)
            )
        )
        val restored = CourseGradeCalculator.buildInputs(updatedCourse, saved)
        assertEquals(listOf(30, 20, 50, 0), restored.map { it.weightPercent })
        assertEquals(listOf(false, true, false, false), restored.map { it.treatAsUngraded })
        assertEquals("75", restored[0].rawScore)
        assertEquals("88", restored[2].rawScore)
    }

    @Test
    fun `courseKey normalizes code, falls back to id, and JSON codec round-trips saved weights`() {
        val withCode = CourseGrades(id = 10L, code = "  aine301 ", title = "AI")
        val withoutCode = CourseGrades(id = 42L, code = "   ", title = "Elective")
        assertEquals("AINE301", CourseWeightsStore.courseKey(withCode))
        assertEquals("id:42", CourseWeightsStore.courseKey(withoutCode))

        val store = InMemoryCourseWeightsStore()
        assertNull(store.load("AINE301"))
        val config = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 30, treatAsUngraded = false),
                ComponentWeightConfig("Activity", 20, treatAsUngraded = true),
                ComponentWeightConfig("Final", 50, treatAsUngraded = false)
            ),
            customTargetScore = 82.5
        )
        store.save("AINE301", config)
        assertEquals(config, store.load("AINE301"))
        assertFalse(store.load("AINE301")!!.components.isEmpty())

        val encoded = CourseWeightsJsonCodec.encode(mapOf("AINE301" to config))
        val decoded = CourseWeightsJsonCodec.decode(encoded)
        assertEquals(config, decoded["AINE301"])
        assertTrue(CourseWeightsJsonCodec.decode("not valid json").isEmpty())

        // formatScore never rounds 89.96 up to "90" across the A/A- boundary
        assertEquals("89.9", CourseGradeCalculator.formatScore(89.96))
        assertEquals("90", CourseGradeCalculator.formatScore(90.0))
    }

    @Test
    fun `buildInputs clears persisted treatAsUngraded once SIS posts a non-zero score and handles Turkish locale`() {
        val saved = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("MIDTERM", 30, treatAsUngraded = false),
                ComponentWeightConfig("ACTIVITY", 20, treatAsUngraded = true),
                ComponentWeightConfig("FINAL", 50, treatAsUngraded = false)
            )
        )
        val previousLocale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale("tr", "TR"))
            val gradedCourse = CourseGrades(
                id = 99L,
                code = "MATH225",
                title = "Diff Eq",
                items = listOf(
                    GradeItem("MIDTERM", "80"),
                    GradeItem("ACTIVITY", "90"),
                    GradeItem("FINAL", null)
                )
            )
            val inputs = CourseGradeCalculator.buildInputs(gradedCourse, saved)
            assertEquals(listOf(30, 20, 50), inputs.map { it.weightPercent })
            // Real non-zero score automatically stops being treated as ungraded placeholder.
            assertEquals(listOf(false, false, false), inputs.map { it.treatAsUngraded })

            // Turkish locale does not break FINAL detection when applying presets.
            val twoItemUpper = CourseGrades(
                id = 100L,
                code = "CS101",
                title = "Intro",
                items = listOf(GradeItem("FINAL", null), GradeItem("MIDTERM", "70"))
            )
            val presetInputs = CourseGradeCalculator.buildInputs(twoItemUpper)
            assertEquals(listOf(60, 40), presetInputs.map { it.weightPercent })
        } finally {
            java.util.Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `matches previously saved Turkish weights to standardized English components, excludes Extra Exam from presets, and auto-presets cleaned SOWO351 to 40-60`() {
        val savedTurkish = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Vize", 30, treatAsUngraded = false),
                ComponentWeightConfig("Kısa Sınav 1", 10, treatAsUngraded = false),
                ComponentWeightConfig("Proje", 10, treatAsUngraded = true),
                ComponentWeightConfig("Devam", 10, treatAsUngraded = false),
                ComponentWeightConfig("Final", 40, treatAsUngraded = false)
            ),
            customTargetScore = 80.0
        )
        val standardizedCourse = CourseGrades(
            id = 102L,
            code = "MATH225",
            title = "DIFFERENTIAL EQUATIONS",
            items = listOf(
                GradeItem("Midterm", "58"),
                GradeItem("Quiz 1", "80"),
                GradeItem("Project", "0"),
                GradeItem("Attendance", "100"),
                GradeItem("Final", null)
            )
        )

        val restored = CourseGradeCalculator.buildInputs(standardizedCourse, savedTurkish)
        assertEquals(listOf(30, 10, 10, 10, 40), restored.map { it.weightPercent })
        assertEquals(listOf(false, false, true, false, false), restored.map { it.treatAsUngraded })

        // Extra Exam (normalized from Ek Sınav) is excluded from regular preset weight distribution
        val withActiveExtraExam = CourseGrades(
            id = 103L,
            code = "PHYS122",
            title = "PHYSICS-II",
            items = listOf(
                GradeItem("Midterm", "50"),
                GradeItem("Final", "40"),
                GradeItem("Extra Exam", "85")
            )
        )
        val extraExamInputs = CourseGradeCalculator.buildInputs(withActiveExtraExam, savedWeights = null)
        assertEquals(listOf(40, 60, 0), extraExamInputs.map { it.weightPercent })

        // Parsing raw SOWO351 with 9 broken "0" slots & empty Bütünleme triggers auto 40/60 preset
        val studentJson = """{"success":true,"data":{"AdiSoyadi":"ALI VELI","OgrenciGano":3.77}}"""
        val sowoJson = """
            {
              "success": true,
              "data": [
                {
                  "Id": 1011143150,
                  "OgretimYiliAdi": "2026-2027",
                  "OgretimDonemiAdi": "Güz",
                  "DersKodu": "SOWO351",
                  "DersAdi": "CAREER PLANNING",
                  "Vize1Adi": "Vize <br/> 100",
                  "Vize2Adi": "0",
                  "Vize3Adi": "0",
                  "Vize4Adi": "0",
                  "Vize5Adi": "0",
                  "Vize6Adi": "0",
                  "Vize7Adi": "0",
                  "Vize8Adi": "0",
                  "Vize9Adi": "0",
                  "Vize10Adi": "0",
                  "FinalAdi": "Final <br/> ",
                  "ButunlemeAdi": "Bütünleme <br/> "
                }
              ]
            }
        """.trimIndent()
        val parsedSowo = FinalGradesParser.parseSnapshot(studentJson, sowoJson).courses.single()
        val autoPresetInputs = CourseGradeCalculator.buildInputs(parsedSowo, savedWeights = null)
        assertEquals(listOf("Midterm", "Final"), autoPresetInputs.map { it.name })
        assertEquals(listOf(40, 60), autoPresetInputs.map { it.weightPercent })
    }

    @Test
    fun `cardGoalSummary returns null without explicitly saved weights or when weights are invalid`() {
        val twoComponentCourse = CourseGrades(
            id = 1L,
            code = "AINE301",
            title = "AI",
            items = listOf(GradeItem("Midterm", "80"), GradeItem("Final", null))
        )

        // Never leaks unconfirmed 40/60 auto-preset onto the course card
        assertNull(CourseGradeCalculator.cardGoalSummary(twoComponentCourse, savedWeights = null))
        assertNull(
            CourseGradeCalculator.cardGoalSummary(
                twoComponentCourse,
                savedWeights = CourseWeightsConfig(components = emptyList(), customTargetScore = 85.0)
            )
        )

        // Invalid saved weights (sum != 100) do not render a misleading card goal
        val invalidSaved = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 40),
                ComponentWeightConfig("Final", 50)
            )
        )
        assertNull(CourseGradeCalculator.cardGoalSummary(twoComponentCourse, invalidSaved))
    }

    @Test
    fun `cardGoalSummary formats achievable, secured, unreachable, custom target, and completed summaries`() {
        val weights4060 = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 40),
                ComponentWeightConfig("Final", 60)
            )
        )

        // Achievable highest letter (A): Midterm 99 * 0.4 = 39.6 -> (90 - 39.6) / 0.6 = 84.0 on Final
        val courseForA = CourseGrades(
            id = 10L,
            code = "CS101",
            title = "Intro",
            items = listOf(GradeItem("Midterm", "99"), GradeItem("Final", null))
        )
        assertEquals(
            CourseCardGoalSummary("Для A нужно 84 на Final", CourseCardGoalTone.ACHIEVABLE),
            CourseGradeCalculator.cardGoalSummary(courseForA, weights4060)
        )

        // Highest achievable letter when A and A- are unreachable: Midterm 60 -> B+ needs 93.4 on Final
        val courseForBPlus = CourseGrades(
            id = 11L,
            code = "CS102",
            title = "Algorithms",
            items = listOf(GradeItem("Midterm", "60"), GradeItem("Final", null))
        )
        assertEquals(
            CourseCardGoalSummary("Для B+ нужно 93.4 на Final", CourseCardGoalTone.ACHIEVABLE),
            CourseGradeCalculator.cardGoalSummary(courseForBPlus, weights4060)
        )

        // Custom target takes priority over default letter targets (achievable, secured, unreachable)
        assertEquals(
            CourseCardGoalSummary("Для цели 72 нужно 80 на Final", CourseCardGoalTone.ACHIEVABLE),
            CourseGradeCalculator.cardGoalSummary(courseForBPlus, weights4060.copy(customTargetScore = 72.0))
        )
        assertEquals(
            CourseCardGoalSummary("Цель 95 недостижима", CourseCardGoalTone.UNREACHABLE),
            CourseGradeCalculator.cardGoalSummary(courseForBPlus, weights4060.copy(customTargetScore = 95.0))
        )

        // Secured target: Midterm 100 (50%) + Quiz 100 (40%) = 90 earned -> A is already guaranteed
        val securedCourse = CourseGrades(
            id = 12L,
            code = "CS103",
            title = "Logic",
            items = listOf(
                GradeItem("Midterm", "100"),
                GradeItem("Quiz", "100"),
                GradeItem("Final", null)
            )
        )
        val securedWeights = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 50),
                ComponentWeightConfig("Quiz", 40),
                ComponentWeightConfig("Final", 10)
            )
        )
        assertEquals(
            CourseCardGoalSummary("A гарантирована", CourseCardGoalTone.SECURED),
            CourseGradeCalculator.cardGoalSummary(securedCourse, securedWeights)
        )
        assertEquals(
            CourseCardGoalSummary("Цель 85 (A-) гарантирована", CourseCardGoalTone.SECURED),
            CourseGradeCalculator.cardGoalSummary(securedCourse, securedWeights.copy(customTargetScore = 85.0))
        )

        // Multiple remaining components use average phrasing
        val multiRemainingCourse = CourseGrades(
            id = 13L,
            code = "PHYS122",
            title = "Physics",
            items = listOf(
                GradeItem("Midterm", "80"),
                GradeItem("Activity", "0"),
                GradeItem("Final", null)
            )
        )
        val multiWeights = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 30),
                ComponentWeightConfig("Activity", 20, treatAsUngraded = true),
                ComponentWeightConfig("Final", 50)
            )
        )
        assertEquals(
            CourseCardGoalSummary("Для A нужно 94.3 в среднем по оставшимся", CourseCardGoalTone.ACHIEVABLE),
            CourseGradeCalculator.cardGoalSummary(multiRemainingCourse, multiWeights)
        )

        // All targets unreachable (even D): Midterm 0 (60%) -> max possible 40 < 50 (D)
        val hopelessCourse = CourseGrades(
            id = 14L,
            code = "MATH201",
            title = "Calculus",
            items = listOf(GradeItem("Midterm", "0"), GradeItem("Final", null))
        )
        val weights6040 = CourseWeightsConfig(
            components = listOf(
                ComponentWeightConfig("Midterm", 60),
                ComponentWeightConfig("Final", 40)
            )
        )
        assertEquals(
            CourseCardGoalSummary("Цель D недостижима", CourseCardGoalTone.UNREACHABLE),
            CourseGradeCalculator.cardGoalSummary(hopelessCourse, weights6040)
        )

        // Completed course shows final score and FIU letter
        val completedCourse = CourseGrades(
            id = 15L,
            code = "ENG101",
            title = "English",
            items = listOf(GradeItem("Midterm", "80"), GradeItem("Final", "90"))
        )
        assertEquals(
            CourseCardGoalSummary("Итог: 86 (A-)", CourseCardGoalTone.COMPLETED),
            CourseGradeCalculator.cardGoalSummary(completedCourse, weights4060)
        )
    }
}
