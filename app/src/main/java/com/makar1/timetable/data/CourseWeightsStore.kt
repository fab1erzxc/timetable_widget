package com.makar1.timetable.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.Locale

@Serializable
data class ComponentWeightConfig(
    val name: String,
    val weightPercent: Int,
    val treatAsUngraded: Boolean = false
)

@Serializable
data class CourseWeightsConfig(
    val components: List<ComponentWeightConfig> = emptyList(),
    val customTargetScore: Double? = null
)

/**
 * Local persistence for per-course weight distributions (Развесовка) and ungraded placeholder flags.
 */
interface CourseWeightsStore {
    fun load(courseKey: String): CourseWeightsConfig?
    fun save(courseKey: String, config: CourseWeightsConfig)

    companion object {
        fun courseKey(course: CourseGrades): String =
            course.code.trim().uppercase(Locale.US).ifBlank { "id:${course.id}" }
    }
}

class InMemoryCourseWeightsStore(
    initial: Map<String, CourseWeightsConfig> = emptyMap()
) : CourseWeightsStore {
    private val map = LinkedHashMap<String, CourseWeightsConfig>(initial)

    override fun load(courseKey: String): CourseWeightsConfig? = map[courseKey]

    override fun save(courseKey: String, config: CourseWeightsConfig) {
        map[courseKey] = config
    }
}

internal object CourseWeightsJsonCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun decode(raw: String): Map<String, CourseWeightsConfig> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<Map<String, CourseWeightsConfig>>(raw)
        }.getOrDefault(emptyMap())
    }

    fun encode(map: Map<String, CourseWeightsConfig>): String = json.encodeToString(map)
}

class PrefsCourseWeightsStore(private val prefs: AppPrefs) : CourseWeightsStore {

    override fun load(courseKey: String): CourseWeightsConfig? =
        CourseWeightsJsonCodec.decode(prefs.courseWeightsJson)[courseKey]

    override fun save(courseKey: String, config: CourseWeightsConfig) {
        val current = CourseWeightsJsonCodec.decode(prefs.courseWeightsJson).toMutableMap()
        current[courseKey] = config
        prefs.courseWeightsJson = CourseWeightsJsonCodec.encode(current)
    }
}
