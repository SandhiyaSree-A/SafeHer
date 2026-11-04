package com.safeher.app.ui.sheild

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.safeher.app.data.sheild.QuizQuestion
import com.safeher.app.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheildQuizScreen(
    questions: List<QuizQuestion>,
    currentIndex: Int,
    selectedAnswerIndex: Int?,
    isSubmitted: Boolean,
    score: Int,
    isCompleted: Boolean,
    onSelectAnswer: (Int) -> Unit,
    onSubmitAnswer: () -> Unit,
    onNextQuestion: () -> Unit,
    onRestartQuiz: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Safety Quiz",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = DarkPinkBrownText
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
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
        if (isCompleted) {
            QuizSummaryView(
                score = score,
                total = questions.size,
                onRestart = onRestartQuiz,
                onBack = onBack,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp)
            )
        } else {
            val currentQ = questions.getOrNull(currentIndex)
            if (currentQ != null) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    // Progress Indicator
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Question ${currentIndex + 1} of ${questions.size}",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = DuskyPinkPrimary
                        )
                        Text(
                            text = "Score: $score",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = DarkPinkBrownText
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LinearProgressIndicator(
                        progress = { (currentIndex + 1).toFloat() / questions.size.toFloat() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = DuskyPinkPrimary,
                        trackColor = PalePinkPrimaryContainer
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Scenario & Question Card
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = PalePinkSurface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            if (!currentQ.scenario.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = PalePinkPrimaryContainer
                                ) {
                                    Text(
                                        text = "SCENARIO: ${currentQ.scenario}",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DuskyPinkPrimary,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(10.dp))
                            }

                            Text(
                                text = currentQ.question,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = DarkPinkBrownText,
                                lineHeight = 22.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // Options List
                    currentQ.options.forEachIndexed { index, optionText ->
                        val isSelected = selectedAnswerIndex == index
                        val isCorrect = isSubmitted && index == currentQ.correctIndex
                        val isWrongSelected = isSubmitted && isSelected && index != currentQ.correctIndex

                        val containerColor = when {
                            isCorrect -> Color(0xFFE8F5E9)
                            isWrongSelected -> Color(0xFFFFEBEE)
                            isSelected -> PalePinkPrimaryContainer
                            else -> PalePinkSurface
                        }

                        val borderColor = when {
                            isCorrect -> Color(0xFF2E7D32)
                            isWrongSelected -> Color(0xFFC62828)
                            isSelected -> DuskyPinkPrimary
                            else -> DarkPinkBrownOutline.copy(alpha = 0.4f)
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp)
                                .clickable(enabled = !isSubmitted) { onSelectAnswer(index) },
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = containerColor),
                            border = BorderStroke(1.dp, borderColor)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isCorrect -> Color(0xFF2E7D32)
                                                isWrongSelected -> Color(0xFFC62828)
                                                isSelected -> DuskyPinkPrimary
                                                else -> PalePinkBackground
                                            }
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isCorrect) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    } else if (isWrongSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    } else {
                                        Text(
                                            text = ('A'.code + index).toChar().toString(),
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) Color.White else DarkPinkBrownTextVariant
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Text(
                                    text = optionText,
                                    fontSize = 14.sp,
                                    color = DarkPinkBrownText,
                                    lineHeight = 18.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Explanation Box (shown after submit)
                    if (isSubmitted) {
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = PalePinkSurfaceVariant,
                            border = BorderStroke(1.dp, DarkPinkBrownOutline)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "Explanation",
                                        tint = DuskyPinkPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Why this works:",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = DarkPinkBrownText
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = currentQ.explanation,
                                    fontSize = 12.sp,
                                    color = DarkPinkBrownTextVariant,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    // Action Button (Submit or Next)
                    if (!isSubmitted) {
                        Button(
                            onClick = onSubmitAnswer,
                            enabled = selectedAnswerIndex != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DuskyPinkPrimary
                            )
                        ) {
                            Text(
                                text = "Submit Answer",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Button(
                            onClick = onNextQuestion,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = DuskyPinkPrimary
                            )
                        ) {
                            Text(
                                text = if (currentIndex < questions.size - 1) "Next Question →" else "See Results 🏆",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun QuizSummaryView(
    score: Int,
    total: Int,
    onRestart: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val percentage = if (total > 0) (score.toFloat() / total.toFloat()) * 100 else 0f
    val passed = percentage >= 70

    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(90.dp)
                .clip(CircleShape)
                .background(if (passed) Color(0xFFE8F5E9) else PalePinkPrimaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.EmojiEvents,
                contentDescription = "Quiz Complete",
                tint = if (passed) Color(0xFF2E7D32) else DuskyPinkPrimary,
                modifier = Modifier.size(48.dp)
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = if (passed) "Outstanding Readiness!" else "Good Effort! Keep Practicing",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = DarkPinkBrownText
        )

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = "You scored $score out of $total questions (${percentage.toInt()}%)",
            fontSize = 14.sp,
            color = DarkPinkBrownTextVariant
        )

        Spacer(modifier = Modifier.height(24.dp))

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = PalePinkSurface)
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Text(
                    text = "Instructor Recommendation",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = DarkPinkBrownText
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = if (passed) {
                        "You demonstrated solid personal safety knowledge across escapes, situational awareness and travel protocols. Review any questions you hesitated on to keep muscle reflexes sharp."
                    } else {
                        "Review the step-by-step technique guides in Basic Self-Defence and Travel Safety. Familiarize yourself with targeting the thumb gap and maintaining Condition Yellow outdoors."
                    },
                    fontSize = 13.sp,
                    color = DarkPinkBrownTextVariant,
                    lineHeight = 18.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(28.dp))

        Button(
            onClick = onRestart,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = PalePinkPrimaryContainer,
                contentColor = DuskyPinkPrimary
            )
        ) {
            Icon(
                imageVector = Icons.Default.Replay,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Retake Quiz",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Button(
            onClick = onBack,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = DuskyPinkPrimary)
        ) {
            Text(
                text = "Return to SHEild Hub",
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
