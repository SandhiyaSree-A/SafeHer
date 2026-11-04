package com.safeher.app.ui.sheild

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.safeher.app.data.sheild.QuizQuestion
import com.safeher.app.data.sheild.SheildCategory
import com.safeher.app.data.sheild.SheildLesson
import com.safeher.app.data.sheild.SheildRepository
import com.safeher.app.data.sheild.SheildUserProgress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class SheildViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SheildRepository(application.applicationContext)

    val progress: StateFlow<SheildUserProgress> = repository.progressState
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = repository.progressState.value
        )

    private val _selectedCategory = MutableStateFlow<SheildCategory?>(null)
    val selectedCategory: StateFlow<SheildCategory?> = _selectedCategory.asStateFlow()

    private val _activeLesson = MutableStateFlow<SheildLesson?>(null)
    val activeLesson: StateFlow<SheildLesson?> = _activeLesson.asStateFlow()

    // Quiz state
    private val _currentQuizIndex = MutableStateFlow(0)
    val currentQuizIndex: StateFlow<Int> = _currentQuizIndex.asStateFlow()

    private val _selectedAnswerIndex = MutableStateFlow<Int?>(null)
    val selectedAnswerIndex: StateFlow<Int?> = _selectedAnswerIndex.asStateFlow()

    private val _isAnswerSubmitted = MutableStateFlow(false)
    val isAnswerSubmitted: StateFlow<Boolean> = _isAnswerSubmitted.asStateFlow()

    private val _quizScore = MutableStateFlow(0)
    val quizScore: StateFlow<Int> = _quizScore.asStateFlow()

    private val _quizCompleted = MutableStateFlow(false)
    val quizCompleted: StateFlow<Boolean> = _quizCompleted.asStateFlow()

    fun syncUser(uid: String) {
        repository.syncFromFirestore(uid)
    }

    fun selectCategory(category: SheildCategory?) {
        _selectedCategory.value = category
    }

    fun openLesson(lesson: SheildLesson) {
        _activeLesson.value = lesson
    }

    fun closeLesson() {
        _activeLesson.value = null
    }

    fun markCurrentLessonCompleted(uid: String) {
        val currentLesson = _activeLesson.value ?: return
        repository.markLessonCompleted(uid, currentLesson.id)
    }

    fun getLessonsForCategory(categoryId: String): List<SheildLesson> {
        return repository.getLessonsForCategory(categoryId)
    }

    fun getTotalLessonsCount(): Int = repository.getTotalLessonsCount()

    // Quiz logic
    val quizQuestions: List<QuizQuestion> = repository.quizQuestions

    fun selectQuizAnswer(index: Int) {
        if (!_isAnswerSubmitted.value) {
            _selectedAnswerIndex.value = index
        }
    }

    fun submitQuizAnswer() {
        if (_selectedAnswerIndex.value == null || _isAnswerSubmitted.value) return
        _isAnswerSubmitted.value = true
        val currentQ = quizQuestions.getOrNull(_currentQuizIndex.value) ?: return
        if (_selectedAnswerIndex.value == currentQ.correctIndex) {
            _quizScore.value = _quizScore.value + 1
        }
    }

    fun nextQuizQuestion(uid: String) {
        val nextIdx = _currentQuizIndex.value + 1
        if (nextIdx < quizQuestions.size) {
            _currentQuizIndex.value = nextIdx
            _selectedAnswerIndex.value = null
            _isAnswerSubmitted.value = false
        } else {
            _quizCompleted.value = true
            repository.recordQuizCompletion(uid, _quizScore.value)
        }
    }

    fun restartQuiz() {
        _currentQuizIndex.value = 0
        _selectedAnswerIndex.value = null
        _isAnswerSubmitted.value = false
        _quizScore.value = 0
        _quizCompleted.value = false
    }
}
