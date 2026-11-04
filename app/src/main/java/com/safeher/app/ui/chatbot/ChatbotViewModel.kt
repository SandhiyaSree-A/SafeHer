package com.safeher.app.ui.chatbot

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.safeher.app.BuildConfig
import com.safeher.app.data.model.ChatMessage
import com.safeher.app.data.offline.ConnectivityRepository
import com.safeher.app.data.repository.TrafficKnowledgeBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class ChatbotViewModel(application: Application) : AndroidViewModel(application) {

    private val connectivityRepository = ConnectivityRepository.get(application)
    val isOnline: StateFlow<Boolean> = connectivityRepository.isOnline

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _isTyping = MutableStateFlow(false)
    val isTyping: StateFlow<Boolean> = _isTyping.asStateFlow()

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())

    init {
        resetWelcomeMessage()
    }

    private fun resetWelcomeMessage() {
        val welcomeMessage = ChatMessage(
            id = "welcome",
            isUser = false,
            text = "Hi! I'm SHEVA 💗\nHow can I help you today? You can ask me anything about safety, self-defence, traffic rules, emergency assistance, or general queries!",
            timestamp = getCurrentTime(),
            quickReplies = listOf(
                "🛡️ Self-defence tips",
                "🚦 Traffic regulations",
                "🚨 Emergency helplines",
                "🌙 Night travel safety"
            )
        )
        _messages.value = listOf(welcomeMessage)
    }

    private fun getCurrentTime(): String = timeFormat.format(Date())

    fun sendMessage(inputText: String) {
        val trimmed = inputText.trim()
        if (trimmed.isEmpty() || _isTyping.value) return

        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            isUser = true,
            text = trimmed,
            timestamp = getCurrentTime()
        )

        _messages.value = _messages.value + userMessage
        _isTyping.value = true

        viewModelScope.launch {
            val onlineStatus = connectivityRepository.currentlyOnline()
            val (rule, helplines) = TrafficKnowledgeBase.findAnswer(trimmed)

            // If user asks for urgent emergency assistance or direct matching helpline
            if (helplines.isNotEmpty() && isUrgentEmergencyQuery(trimmed)) {
                val botResponse = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "Here are the verified emergency assistance numbers:",
                    timestamp = getCurrentTime(),
                    helplines = helplines,
                    quickReplies = listOf(
                        "🚨 Call 112",
                        "🛡️ Self-defence tips",
                        "🚑 Medical help"
                    ),
                    isEmergency = true
                )
                _isTyping.value = false
                _messages.value = _messages.value + botResponse
                return@launch
            }

            // If online, try Gemini API to make the chatbot generic to answer ANY question
            var geminiReply: String? = null
            if (onlineStatus && BuildConfig.GEMINI_API_KEY.isNotBlank()) {
                geminiReply = withContext(Dispatchers.IO) {
                    callGeminiApi(trimmed)
                }
            }

            val botResponse = if (!geminiReply.isNullOrBlank()) {
                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = geminiReply,
                    timestamp = getCurrentTime(),
                    trafficRule = rule,
                    helplines = helplines,
                    quickReplies = listOf(
                        "🛡️ Self-defence tips",
                        "🚦 Traffic rules",
                        "🚨 Emergency help"
                    )
                )
            } else if (rule != null) {
                // Offline fallback or direct traffic rule
                val headerPrefix = if (onlineStatus) {
                    "Here is the verified traffic regulation according to the Motor Vehicles Act:"
                } else {
                    "[Offline Knowledge Base] Verified Indian Traffic Regulation:"
                }

                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = headerPrefix,
                    timestamp = getCurrentTime(),
                    trafficRule = rule,
                    helplines = helplines,
                    quickReplies = listOf(
                        "🚦 Explain Traffic Signs",
                        "⛑️ Helmet Regulations",
                        "🚑 Road Accident Help"
                    )
                )
            } else if (helplines.isNotEmpty()) {
                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = "Here are the verified emergency assistance numbers:",
                    timestamp = getCurrentTime(),
                    helplines = helplines,
                    quickReplies = listOf(
                        "🚦 Explain Traffic Signs",
                        "⛑️ Helmet Regulations",
                        "🚑 Road Accident Help"
                    ),
                    isEmergency = true
                )
            } else {
                val fallbackText = if (onlineStatus) {
                    "I am here to help you with safety, navigation, self-defence, and general queries. Please dial 112 if you are in an emergency."
                } else {
                    "[Offline Mode] You are currently offline. For immediate safety emergencies, please dial 112 or contact trusted authorities."
                }

                ChatMessage(
                    id = UUID.randomUUID().toString(),
                    isUser = false,
                    text = fallbackText,
                    timestamp = getCurrentTime(),
                    quickReplies = listOf(
                        "🚦 Explain Traffic Signs",
                        "⛑️ Helmet Regulations",
                        "🚑 Road Accident Help"
                    )
                )
            }

            _isTyping.value = false
            _messages.value = _messages.value + botResponse
        }
    }

    private fun isUrgentEmergencyQuery(text: String): Boolean {
        val lower = text.lowercase()
        return lower.contains("help") || lower.contains("sos") || lower.contains("danger") ||
                lower.contains("police") || lower.contains("ambulance") || lower.contains("accident") ||
                lower.contains("emergency") || lower.contains("attack")
    }

    private fun callGeminiApi(prompt: String): String? {
        val apiKey = BuildConfig.GEMINI_API_KEY
        if (apiKey.isBlank()) return null

        val systemInstruction = "You are SHEVA (SafeHer Emergency & Virtual Assistant), a friendly, empathetic, and knowledgeable AI assistant for the SafeHer women safety app. You can answer ANY question the user asks—whether about personal safety, self-defence, traffic rules, health, daily advice, general knowledge, or casual conversation. Keep responses clear, warm, supportive, and concise (within 2-4 short paragraphs or bullet points). If the user seems to be in immediate physical danger, always advise calling 112 (National Emergency Helpline) immediately."

        // Endpoints supported by Gemini API
        val models = listOf("gemini-3.5-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-flash-latest")
        for (model in models) {
            try {
                val urlString = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val url = URL(urlString)
                val conn = url.openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 8000
                conn.readTimeout = 12000
                conn.doOutput = true

                val payload = JSONObject().apply {
                    val contentsArr = JSONArray().apply {
                        val userPart = JSONObject().apply {
                            put("role", "user")
                            put("parts", JSONArray().apply {
                                put(JSONObject().apply {
                                    put("text", "$systemInstruction\n\nUser Question: $prompt")
                                })
                            })
                        }
                        put(userPart)
                    }
                    put("contents", contentsArr)
                }

                OutputStreamWriter(conn.outputStream).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }

                val responseCode = conn.responseCode
                if (responseCode in 200..299) {
                    val responseStr = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val json = JSONObject(responseStr)
                    val candidates = json.optJSONArray("candidates")
                    if (candidates != null && candidates.length() > 0) {
                        val firstCandidate = candidates.getJSONObject(0)
                        val content = firstCandidate.optJSONObject("content")
                        val parts = content?.optJSONArray("parts")
                        if (parts != null && parts.length() > 0) {
                            val text = parts.getJSONObject(0).optString("text")
                            if (!text.isNullOrBlank()) {
                                return text.trim()
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // Try next model or fallback
            }
        }
        return null
    }
}
