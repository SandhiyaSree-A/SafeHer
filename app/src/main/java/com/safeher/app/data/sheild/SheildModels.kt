package com.safeher.app.data.sheild

data class LessonStep(
    val stepNumber: Int,
    val title: String,
    val description: String,
    val tip: String? = null,
    val imageResId: Int? = null
)

data class SheildLesson(
    val id: String,
    val categoryId: String,
    val title: String,
    val subtitle: String,
    val estimatedMinutes: Int,
    val overview: String,
    val steps: List<LessonStep>,
    val safetyTips: List<String>,
    val videoUrl: String? = null
)

data class QuizQuestion(
    val id: String,
    val question: String,
    val scenario: String? = null,
    val options: List<String>,
    val correctIndex: Int,
    val explanation: String
)

enum class SheildCategory(
    val id: String,
    val title: String,
    val description: String
) {
    BASIC_SELF_DEFENCE(
        "basic_self_defence",
        "Basic Self-Defence",
        "Target vulnerable points, break common wrist/choke grabs and maintain stable defensive stance."
    ),
    SITUATIONAL_AWARENESS(
        "situational_awareness",
        "Situational Awareness",
        "The Cooper color code, scan public environments, spot tailing & set safety boundaries."
    ),
    EMERGENCY_RESPONSE(
        "emergency_response",
        "Emergency Response",
        "Decisive fight-or-flight action, vocal alarms, alerting witnesses & trigger SafeHer SOS."
    ),
    TRAVEL_SAFETY(
        "travel_safety",
        "Travel Safety",
        "Bus, metro and auto safety, night-time solo transit, cabs & anti-stalking verification."
    ),
    SAFETY_QUIZ(
        "safety_quiz",
        "Safety Quiz",
        "Interactive scenario-based safety check to test reflexes, score points and review answers."
    )
}

data class SheildUserProgress(
    val completedLessonIds: Set<String> = emptySet(),
    val quizHighScore: Int = 0,
    val quizCompletedCount: Int = 0
) {
    fun calculateOverallProgress(totalLessons: Int): Float {
        if (totalLessons == 0) return 0f
        val lessonFraction = (completedLessonIds.size.toFloat() / totalLessons.toFloat()) * 0.7f
        val quizFraction = if (quizCompletedCount > 0) 0.3f else 0.0f
        return (lessonFraction + quizFraction).coerceIn(0f, 1f)
    }
}
