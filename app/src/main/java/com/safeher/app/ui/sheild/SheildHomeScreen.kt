package com.safeher.app.ui.sheild

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Emergency
import androidx.compose.material.icons.filled.Quiz
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safeher.app.data.model.User
import com.safeher.app.data.sheild.SheildCategory
import com.safeher.app.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheildHomeScreen(
    user: User,
    viewModel: SheildViewModel,
    onBack: () -> Unit
) {
    val progress by viewModel.progress.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val activeLesson by viewModel.activeLesson.collectAsState()

    // Quiz state
    val currentQuizIndex by viewModel.currentQuizIndex.collectAsState()
    val selectedAnswerIndex by viewModel.selectedAnswerIndex.collectAsState()
    val isAnswerSubmitted by viewModel.isAnswerSubmitted.collectAsState()
    val quizScore by viewModel.quizScore.collectAsState()
    val quizCompleted by viewModel.quizCompleted.collectAsState()

    LaunchedEffect(user.uid) {
        viewModel.syncUser(user.uid)
    }

    // Sub-screens: active lesson or quiz
    if (activeLesson != null) {
        val current = activeLesson!!
        val isCompleted = progress.completedLessonIds.contains(current.id)
        LessonDetailScreen(
            lesson = current,
            isCompleted = isCompleted,
            onBack = { viewModel.closeLesson() },
            onMarkCompleted = { viewModel.markCurrentLessonCompleted(user.uid) }
        )
        return
    }

    if (selectedCategory == SheildCategory.SAFETY_QUIZ) {
        SheildQuizScreen(
            questions = viewModel.quizQuestions,
            currentIndex = currentQuizIndex,
            selectedAnswerIndex = selectedAnswerIndex,
            isSubmitted = isAnswerSubmitted,
            score = quizScore,
            isCompleted = quizCompleted,
            onSelectAnswer = { viewModel.selectQuizAnswer(it) },
            onSubmitAnswer = { viewModel.submitQuizAnswer() },
            onNextQuestion = { viewModel.nextQuizQuestion(user.uid) },
            onRestartQuiz = { viewModel.restartQuiz() },
            onBack = {
                viewModel.restartQuiz()
                viewModel.selectCategory(null)
            }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (selectedCategory != null) selectedCategory!!.title else "SHEild – Self-Defence",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkPinkBrownText
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            if (selectedCategory != null) {
                                viewModel.selectCategory(null)
                            } else {
                                onBack()
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = DarkPinkBrownText
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = PalePinkBackground
                )
            )
        },
        containerColor = PalePinkBackground
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            if (selectedCategory == null) {
                // Main Hub Overview
                SheildProgressCard(
                    progressPercent = progress.calculateOverallProgress(viewModel.getTotalLessonsCount()),
                    completedLessons = progress.completedLessonIds.size,
                    totalLessons = viewModel.getTotalLessonsCount(),
                    quizHighScore = progress.quizHighScore,
                    totalQuestions = viewModel.quizQuestions.size
                )

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = "Learning Modules",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = DarkPinkBrownText
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 1. Basic Self-Defence
                val basicLessons = viewModel.getLessonsForCategory(SheildCategory.BASIC_SELF_DEFENCE.id)
                val basicCompleted = basicLessons.count { progress.completedLessonIds.contains(it.id) }
                SheildCategoryCard(
                    title = SheildCategory.BASIC_SELF_DEFENCE.title,
                    description = SheildCategory.BASIC_SELF_DEFENCE.description,
                    icon = Icons.Default.Security,
                    completedCount = basicCompleted,
                    totalCount = basicLessons.size,
                    onClick = { viewModel.selectCategory(SheildCategory.BASIC_SELF_DEFENCE) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 2. Situational Awareness
                val situationalLessons = viewModel.getLessonsForCategory(SheildCategory.SITUATIONAL_AWARENESS.id)
                val situationalCompleted = situationalLessons.count { progress.completedLessonIds.contains(it.id) }
                SheildCategoryCard(
                    title = SheildCategory.SITUATIONAL_AWARENESS.title,
                    description = SheildCategory.SITUATIONAL_AWARENESS.description,
                    icon = Icons.Default.Visibility,
                    completedCount = situationalCompleted,
                    totalCount = situationalLessons.size,
                    onClick = { viewModel.selectCategory(SheildCategory.SITUATIONAL_AWARENESS) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 3. Emergency Response
                val emergencyLessons = viewModel.getLessonsForCategory(SheildCategory.EMERGENCY_RESPONSE.id)
                val emergencyCompleted = emergencyLessons.count { progress.completedLessonIds.contains(it.id) }
                SheildCategoryCard(
                    title = SheildCategory.EMERGENCY_RESPONSE.title,
                    description = SheildCategory.EMERGENCY_RESPONSE.description,
                    icon = Icons.Default.Emergency,
                    completedCount = emergencyCompleted,
                    totalCount = emergencyLessons.size,
                    onClick = { viewModel.selectCategory(SheildCategory.EMERGENCY_RESPONSE) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 4. Travel Safety
                val travelLessons = viewModel.getLessonsForCategory(SheildCategory.TRAVEL_SAFETY.id)
                val travelCompleted = travelLessons.count { progress.completedLessonIds.contains(it.id) }
                SheildCategoryCard(
                    title = SheildCategory.TRAVEL_SAFETY.title,
                    description = SheildCategory.TRAVEL_SAFETY.description,
                    icon = Icons.Default.DirectionsBus,
                    completedCount = travelCompleted,
                    totalCount = travelLessons.size,
                    onClick = { viewModel.selectCategory(SheildCategory.TRAVEL_SAFETY) }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // 5. Safety Quiz
                SheildCategoryCard(
                    title = SheildCategory.SAFETY_QUIZ.title,
                    description = SheildCategory.SAFETY_QUIZ.description,
                    icon = Icons.Default.Quiz,
                    completedCount = progress.quizHighScore,
                    totalCount = viewModel.quizQuestions.size,
                    onClick = {
                        viewModel.restartQuiz()
                        viewModel.selectCategory(SheildCategory.SAFETY_QUIZ)
                    }
                )

                Spacer(modifier = Modifier.height(18.dp))

                SafetyDisclaimerBanner()
            } else {
                // Category Lessons List
                val category = selectedCategory!!
                val lessons = viewModel.getLessonsForCategory(category.id)

                Text(
                    text = category.description,
                    fontSize = 13.sp,
                    color = DarkPinkBrownTextVariant,
                    lineHeight = 18.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                lessons.forEach { lesson ->
                    val isCompleted = progress.completedLessonIds.contains(lesson.id)
                    SheildLessonItemCard(
                        title = lesson.title,
                        subtitle = lesson.subtitle,
                        estimatedMinutes = lesson.estimatedMinutes,
                        isCompleted = isCompleted,
                        onClick = { viewModel.openLesson(lesson) }
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                }

                Spacer(modifier = Modifier.height(16.dp))

                SafetyDisclaimerBanner()
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}
