package com.safeher.app.data.sheild

import android.content.Context
import android.content.SharedPreferences
import com.safeher.app.R
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SheildRepository(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("safeher_sheild_prefs", Context.MODE_PRIVATE)
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()

    private val _progressState = MutableStateFlow(loadLocalProgress())
    val progressState: StateFlow<SheildUserProgress> = _progressState.asStateFlow()

    private fun loadLocalProgress(): SheildUserProgress {
        val completedLessons = prefs.getStringSet("completed_lessons", emptySet()) ?: emptySet()
        val quizScore = prefs.getInt("quiz_high_score", 0)
        val quizCount = prefs.getInt("quiz_completed_count", 0)
        return SheildUserProgress(
            completedLessonIds = completedLessons,
            quizHighScore = quizScore,
            quizCompletedCount = quizCount
        )
    }

    private fun saveLocalProgress(progress: SheildUserProgress) {
        prefs.edit()
            .putStringSet("completed_lessons", progress.completedLessonIds)
            .putInt("quiz_high_score", progress.quizHighScore)
            .putInt("quiz_completed_count", progress.quizCompletedCount)
            .apply()
        _progressState.value = progress
    }

    fun syncFromFirestore(uid: String) {
        if (uid.isBlank()) return
        firestore.collection("users")
            .document(uid)
            .collection("sheild")
            .document("progress")
            .get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    @Suppress("UNCHECKED_CAST")
                    val remoteLessons = (doc.get("completedLessons") as? List<String>)?.toSet() ?: emptySet()
                    val remoteScore = doc.getLong("quizHighScore")?.toInt() ?: 0
                    val remoteCount = doc.getLong("quizCompletedCount")?.toInt() ?: 0

                    val current = _progressState.value
                    val mergedLessons = current.completedLessonIds + remoteLessons
                    val mergedScore = maxOf(current.quizHighScore, remoteScore)
                    val mergedCount = maxOf(current.quizCompletedCount, remoteCount)

                    val updated = SheildUserProgress(
                        completedLessonIds = mergedLessons,
                        quizHighScore = mergedScore,
                        quizCompletedCount = mergedCount
                    )
                    saveLocalProgress(updated)
                }
            }
            .addOnFailureListener {
                // If offline, local preferences continue seamlessly
            }
    }

    fun markLessonCompleted(uid: String, lessonId: String) {
        val current = _progressState.value
        val updatedLessons = current.completedLessonIds + lessonId
        val updated = current.copy(completedLessonIds = updatedLessons)
        saveLocalProgress(updated)

        if (uid.isNotBlank()) {
            firestore.collection("users")
                .document(uid)
                .collection("sheild")
                .document("progress")
                .set(
                    mapOf(
                        "completedLessons" to updatedLessons.toList(),
                        "quizHighScore" to updated.quizHighScore,
                        "quizCompletedCount" to updated.quizCompletedCount,
                        "lastUpdated" to System.currentTimeMillis()
                    )
                )
        }
    }

    fun recordQuizCompletion(uid: String, score: Int) {
        val current = _progressState.value
        val newHighScore = maxOf(current.quizHighScore, score)
        val newCount = current.quizCompletedCount + 1
        val updated = current.copy(
            quizHighScore = newHighScore,
            quizCompletedCount = newCount
        )
        saveLocalProgress(updated)

        if (uid.isNotBlank()) {
            firestore.collection("users")
                .document(uid)
                .collection("sheild")
                .document("progress")
                .set(
                    mapOf(
                        "completedLessons" to updated.completedLessonIds.toList(),
                        "quizHighScore" to newHighScore,
                        "quizCompletedCount" to newCount,
                        "lastUpdated" to System.currentTimeMillis()
                    )
                )
        }
    }

    fun getLessonsForCategory(categoryId: String): List<SheildLesson> {
        return allLessons.filter { it.categoryId == categoryId }
    }

    fun getLessonById(lessonId: String): SheildLesson? {
        return allLessons.find { it.id == lessonId }
    }

    fun getTotalLessonsCount(): Int = allLessons.size

    val allLessons: List<SheildLesson> = listOf(
        // Category 1: Basic Self-Defence
        SheildLesson(
            id = "lesson_wrist_release",
            categoryId = SheildCategory.BASIC_SELF_DEFENCE.id,
            title = "Wrist Grab Escape",
            subtitle = "Leverage thumb weakness to instantly break one-hand or two-hand wrist holds",
            estimatedMinutes = 4,
            overview = "An assailant grabbing your wrist is relying on grip strength. The human thumb has only one opposing tendon, creating the weakest structural gap in any grip. Never pull straight back—rotate directly against their thumb.",
            steps = listOf(
                LessonStep(
                    1,
                    "Recognise The Grip",
                    "Attacker holds one of your wrists. Stay calm and spot where the grip sits.",
                    tip = "Stay calm and keep your balance.",
                    imageResId = R.drawable.img_wrist_step1
                ),
                LessonStep(
                    2,
                    "Understand The Thumb Gap",
                    "Fingers wrap round, but the thumb never fully closes. That opening is your way out.",
                    tip = "Thumb gap is always the weakest structural point.",
                    imageResId = R.drawable.img_wrist_step2
                ),
                LessonStep(
                    3,
                    "Position Your Hand",
                    "Relax and open your hand, fingers spread. Aim it towards the thumb gap.",
                    tip = "Spreading fingers engages forearm muscles and thickens the wrist.",
                    imageResId = R.drawable.img_wrist_step3
                ),
                LessonStep(
                    4,
                    "Rotate And Release",
                    "Turn your wrist towards the thumb. Pull sharply through the gap to break free.",
                    tip = "Rotate directly towards the thumb and pull sharply in one motion.",
                    imageResId = R.drawable.img_wrist_step4
                ),
                LessonStep(
                    5,
                    "Create Distance",
                    "Step back, hands up, eyes on them. Keep your balance and a clear path.",
                    tip = "Keep defensive guard up and maintain eyes on the attacker.",
                    imageResId = R.drawable.img_wrist_step5
                ),
                LessonStep(
                    6,
                    "Escape To Safety",
                    "Run towards people and bright lights. Shout for help, then call someone you trust.",
                    tip = "Shout for help, trigger SafeHer SOS and seek populated areas.",
                    imageResId = R.drawable.img_wrist_step6
                )
            ),
            safetyTips = listOf(
                "Never yank straight backwards against 4 fingers; leverage the thumb opening.",
                "Shout loudly simultaneously to shock the attacker and summon witnesses.",
                "Always run toward illuminated, populated areas once separated."
            )
        ),
        SheildLesson(
            id = "lesson_palm_heel_strike",
            categoryId = SheildCategory.BASIC_SELF_DEFENCE.id,
            title = "Palm-Heel Strike",
            subtitle = "Maximum stopping power with minimal risk of breaking your own hand",
            estimatedMinutes = 5,
            overview = "Punching with a closed fist without wraps often fractures delicate finger bones. The palm-heel strike uses the solid base of your palm, transferring direct core power into the attacker's chin, nose, or solar plexus to create an opening and escape.",
            steps = listOf(
                LessonStep(
                    1,
                    "Recognise The Threat",
                    "Notice someone approaching with hostile intent. Stay alert and prepare to protect yourself.",
                    tip = "Stay alert, scan exits and prepare to protect your space.",
                    imageResId = R.drawable.img_palm_step1
                ),
                LessonStep(
                    2,
                    "Establish A Defensive Stance",
                    "Feet apart, knees soft, hands raised. Keep your personal space protected.",
                    tip = "Hands up with palms open signals de-escalation while keeping you ready.",
                    imageResId = R.drawable.img_palm_step2
                ),
                LessonStep(
                    3,
                    "Understand Hand Position",
                    "Open hand, fingers relaxed, wrist straight. The heel of the palm is the striking surface.",
                    tip = "The dense heel of the palm delivers force without fracturing your fingers.",
                    imageResId = R.drawable.img_palm_step3
                ),
                LessonStep(
                    4,
                    "Create A Defensive Opening",
                    "Last resort only: one controlled strike to create a gap so you can disengage.",
                    tip = "One firm, quick strike to vulnerable points to create an immediate escape window.",
                    imageResId = R.drawable.img_palm_step4
                ),
                LessonStep(
                    5,
                    "Move Away",
                    "Step back at once; don't fight on. Create distance and keep your eyes on them.",
                    tip = "Never stay to fight. Step back, maintain balance, and disengage immediately.",
                    imageResId = R.drawable.img_palm_step5
                ),
                LessonStep(
                    6,
                    "Escape And Seek Help",
                    "Run to a busy, well-lit place. Call emergency services or someone you trust.",
                    tip = "Run towards lit public places and activate SafeHer SOS or emergency helplines.",
                    imageResId = R.drawable.img_palm_step6
                )
            ),
            safetyTips = listOf(
                "Keep fingers relaxed and wrist straight to avoid jamming joints upon impact.",
                "Strike is for emergency escape only to buy crucial seconds.",
                "Always train physically with a certified, qualified self-defence instructor."
            )
        ),
        SheildLesson(
            id = "lesson_bear_hug_escape",
            categoryId = SheildCategory.BASIC_SELF_DEFENCE.id,
            title = "Rear Bear-Hug Escape",
            subtitle = "Break free when seized from behind around the torso or under arms",
            estimatedMinutes = 6,
            overview = "When someone grabs you from behind with arms wrapped around your upper body, staying balanced and lowering your center of gravity prevents being lifted or dragged, allowing you to slip out and escape.",
            steps = listOf(
                LessonStep(
                    1,
                    "Identify The Restraint",
                    "Someone grabs you from behind, arms wrapped around your upper body.",
                    tip = "Recognize the hold immediately without panicking.",
                    imageResId = R.drawable.img_bear_step1
                ),
                LessonStep(
                    2,
                    "Stay Balanced",
                    "Plant your feet wide and keep weight centred. Avoid sudden jerks that could make you fall.",
                    tip = "Feet wide, knees soft, weight centred to stop yourself from being hoisted.",
                    imageResId = R.drawable.img_bear_step2
                ),
                LessonStep(
                    3,
                    "Protect Yourself",
                    "Tuck your chin and keep your footing steady. Don't thrash. Save your energy.",
                    tip = "Chin tucked protects neck and airway while saving energy.",
                    imageResId = R.drawable.img_bear_step3
                ),
                LessonStep(
                    4,
                    "Recognise The Opening",
                    "Watch for the grip to loosen or shift. Then drop, turn and slip out to make space.",
                    tip = "As their grip shifts or loosens, drop your weight, turn, and slip free.",
                    imageResId = R.drawable.img_bear_step4
                ),
                LessonStep(
                    5,
                    "Break Free And Move Away",
                    "Once free, move away straight away. Do not stay to fight. Create distance.",
                    tip = "Create immediate separation with hands raised and eyes on the attacker.",
                    imageResId = R.drawable.img_bear_step5
                ),
                LessonStep(
                    6,
                    "Run Towards Safety",
                    "Run to a crowded, well-lit place and shout. Call emergency services or someone you trust.",
                    tip = "Shout for help, run to crowded areas, and dispatch SafeHer SOS immediately.",
                    imageResId = R.drawable.img_bear_step6
                )
            ),
            safetyTips = listOf(
                "Lowering your center of gravity prevents attackers from hoisting you.",
                "Do not waste stamina thrashing; wait for the shift and slip free decisively.",
                "Escape and safety first. Always practice with a qualified instructor."
            )
        ),

        // Category 2: Situational Awareness
        SheildLesson(
            id = "lesson_cooper_color_codes",
            categoryId = SheildCategory.SITUATIONAL_AWARENESS.id,
            title = "The Cooper Awareness Color System",
            subtitle = "Stay in Condition Yellow to prevent 90% of ambush vulnerabilities",
            estimatedMinutes = 4,
            overview = "Created by Col. Jeff Cooper, this awareness model divides human alertness into four colors: White (distracted/oblivious), Yellow (relaxed alert), Orange (specific threat spotted), and Red (action mode).",
            steps = listOf(
                LessonStep(
                    1,
                    "Avoid Condition White in Public",
                    "Condition White means head down in a phone, dual earbuds blasting music, unaware of surroundings.",
                    "Never enter transit, ATMs, parking lots, or empty streets in Condition White."
                ),
                LessonStep(
                    2,
                    "Live in Condition Yellow Outdoors",
                    "Relaxed, 360-degree environmental awareness. Scan faces, note building exits, pay attention to who matches your pace.",
                    "You are calm and pleasant, but impossible to surprise."
                ),
                LessonStep(
                    3,
                    "Shift to Condition Orange Upon Anomaly",
                    "You spot someone lingering near your path, trailing you, or pacing erratically. Form an immediate escape plan.",
                    "Identify your nearest safe haven: store, guard booth, crowd, or vehicle."
                ),
                LessonStep(
                    4,
                    "Condition Red: Execution",
                    "If the threat closes within 10 feet or confronts you, commit 100% to vocal alarms, evasion, or defensive strikes.",
                    "No hesitation; your mental trigger was already tripped in Orange."
                )
            ),
            safetyTips = listOf(
                "Keep one ear open without headphones whenever walking outdoors.",
                "Look people in the eye for 1 second. Predators seek oblivious targets.",
                "Check glass reflections to see behind you without turning your head."
            )
        ),
        SheildLesson(
            id = "lesson_personal_boundaries",
            categoryId = SheildCategory.SITUATIONAL_AWARENESS.id,
            title = "The 21-Foot & Reactionary Gap",
            subtitle = "Establish non-negotiable physical and psychological personal boundaries",
            estimatedMinutes = 4,
            overview = "The Reactionary Gap is the physical distance you need to recognize a threat and react before an attacker reaches you. In self-defence, anything inside 6 feet is immediate contact danger.",
            steps = listOf(
                LessonStep(
                    1,
                    "Maintain the 6-Foot Buffer",
                    "Never allow unknown individuals to step within arm's reach under pretexts of asking for the time or directions.",
                    "Step back one stride and hold up a conversational hand palm-out."
                ),
                LessonStep(
                    2,
                    "Use the Confident Voice",
                    "Speak from your diaphragm. Firmly say: 'STOP THERE. I can hear you from that distance.'",
                    "Do not apologize for maintaining your safety boundaries."
                ),
                LessonStep(
                    3,
                    "Scan Hands First",
                    "The hands carry weapons. When someone approaches, check their hands before looking at their face.",
                    "Are their hands concealed in pockets or behind their back? Step away immediately."
                )
            ),
            safetyTips = listOf(
                "Politeness is secondary to safety. Never feel guilty about crossing the street.",
                "A fence line, vehicle, or bench between you and a stranger buys critical reaction time.",
                "If they continue encroaching after verbal warning, treat it as an active assault threat."
            )
        ),

        // Category 3: Emergency Response
        SheildLesson(
            id = "lesson_vocal_alarms_witnesses",
            categoryId = SheildCategory.EMERGENCY_RESPONSE.id,
            title = "Vocal Command & Bystander Enlistment",
            subtitle = "Cut through bystander paralysis and recruit immediate assistance",
            estimatedMinutes = 3,
            overview = "In panic, victims often freeze or scream incoherently. Bystander effect prevents crowds from reacting unless specific direct commands are issued. Learn the vocal alarm protocol.",
            steps = listOf(
                LessonStep(
                    1,
                    "Yell 'FIRE' or Specific Actions",
                    "Research shows crowds react significantly faster to 'FIRE!' or 'CALL POLICE!' than to generic screams.",
                    "Screaming words forces your lungs to breathe and breaks the freeze response."
                ),
                LessonStep(
                    2,
                    "Target Specific Bystanders",
                    "Do not yell to the crowd. Point directly at one individual: 'YOU in the blue shirt, CALL 112 NOW!'",
                    "Single-person accountability breaks the diffusion of responsibility."
                ),
                LessonStep(
                    3,
                    "State the Situation Clearly",
                    "Shout: 'I DO NOT KNOW THIS PERSON! HE IS ATTACKING ME!'",
                    "This prevents onlookers from assuming it is a private domestic argument."
                )
            ),
            safetyTips = listOf(
                "Breathe deeply to lower vocal pitch; lower pitched shouts carry further and sound authoritative.",
                "Point with an open hand or stiff finger directly at a chosen helper.",
                "Simultaneously trigger the SafeHer SOS button (3-second hold or power button shortcut)."
            )
        ),
        SheildLesson(
            id = "lesson_safeher_sos_deployment",
            categoryId = SheildCategory.EMERGENCY_RESPONSE.id,
            title = "SafeHer SOS & Emergency Escalation",
            subtitle = "How to deploy SafeHer's live tracking, siren and emergency dispatch",
            estimatedMinutes = 3,
            overview = "SafeHer provides continuous background location sharing, SMS alerts to trusted contacts, and automated directory dials. Knowing how to trigger it without alerting the aggressor is vital.",
            steps = listOf(
                LessonStep(
                    1,
                    "The 3-Second Floating SOS Button",
                    "Long-press the red SOS button floating across the bottom-right of your screen.",
                    "Haptic feedback confirms dispatch without needing to look at your phone."
                ),
                LessonStep(
                    2,
                    "Emergency Helpline Quick Dial",
                    "Use SafeHer's Emergency Helpline Directory for 112 (National Emergency), 1091 (Women Helpline), or 181 (Domestic Abuse).",
                    "Keep your pre-configured emergency contacts updated with at least 3 trusted people."
                ),
                LessonStep(
                    3,
                    "Discreet Journey Check-In",
                    "When entering an unfamiliar cab or dark street, start 'Journey Check-In'. If you don't check in by your timer, alerts fire automatically.",
                    "Your live GPS trail is shared even if your battery drains."
                )
            ),
            safetyTips = listOf(
                "Ensure Location permission is set to 'Allow all the time' for continuous SOS dispatch.",
                "Add contacts who live in your same city for the fastest physical response.",
                "Rehearse the SOS trigger once a month so muscle memory takes over under stress."
            )
        ),

        // Category 4: Travel Safety
        SheildLesson(
            id = "lesson_cab_auto_safety",
            categoryId = SheildCategory.TRAVEL_SAFETY.id,
            title = "Cab, Rideshare & Auto-Rickshaw Protocols",
            subtitle = "Verification routines, child-lock checks and anti-route deviation drills",
            estimatedMinutes = 5,
            overview = "Rideshare and cabs present enclosed spaces with unfamiliar drivers. Following a systematic 4-point verification eliminates the most common rideshare kidnapping & deviation risks.",
            steps = listOf(
                LessonStep(
                    1,
                    "Check Number Plate & Driver Identity Before Entering",
                    "Never ask 'Who are you here for?'. Ask: 'Who are you picking up?' Let them speak your name.",
                    "Match license plate number and vehicle make against the app."
                ),
                LessonStep(
                    2,
                    "Inspect the Rear Door Child Lock",
                    "Before pulling the door completely closed, test opening it from the inside handle.",
                    "If the handle is disconnected or child-lock is activated, exit immediately."
                ),
                LessonStep(
                    3,
                    "Sit Directly Behind the Driver",
                    "Sitting behind the driver prevents them from reaching you while driving and makes you invisible in their rearview mirror.",
                    "Avoid sitting in the front passenger seat during night rides."
                ),
                LessonStep(
                    4,
                    "Fake or Real Phone Call Alert",
                    "Speak on the phone clearly: 'Hey, I just boarded cab KA-05-XXXX with driver Ramesh. Live GPS link sent to you now.'",
                    "Even if simulated, this immediately deters any opportunistic misconduct."
                )
            ),
            safetyTips = listOf(
                "Keep windows rolled down 2 inches so shouts can escape if door mechanisms jam.",
                "Monitor route on SafeHer Safest Route navigation. If driver deviates > 500m without consent, demand immediate stop at a lit shop.",
                "Never share your personal phone number or social media handles with drivers."
            )
        ),
        SheildLesson(
            id = "lesson_night_walking_public_transit",
            categoryId = SheildCategory.TRAVEL_SAFETY.id,
            title = "Solo Night Walking & Public Transit",
            subtitle = "Navigating metro carriages, bus stops and unlit pedestrian streets",
            estimatedMinutes = 4,
            overview = "Predators look for isolation and darkness. By applying tactical positioning on buses and walking facing vehicular traffic, you cut exposure to zero.",
            steps = listOf(
                LessonStep(
                    1,
                    "Walk Against Traffic Flow",
                    "Always walk on the side of the road facing oncoming vehicles. A car pulling up alongside cannot surprise you from behind.",
                    "If a vehicle stops and reverses towards you, immediately sprint in the opposite direction."
                ),
                LessonStep(
                    2,
                    "Positioning in Buses and Metro Trains",
                    "Sit near the driver, conductor, or in dedicated women's carriages.",
                    "Avoid sitting on the window seat if someone sketchy occupies the aisle; choose aisle seats with a clear exit path."
                ),
                LessonStep(
                    3,
                    "Avoid Unlit Shortcuts",
                    "Stick to main arterial roads with active shops, street food vendors, or CCTV cameras.",
                    "A 5-minute longer walk along a brightly lit road is 100x safer than a deserted alley."
                ),
                LessonStep(
                    4,
                    "Keys As Improvised Tools",
                    "Do NOT lace keys like Wolverine (this fractures fingers). Hold the largest metal key firmly like a punch with the tip protruding beneath your palm.",
                    "Your key acts as a firm striking implement if forced to defend."
                )
            ),
            safetyTips = listOf(
                "Carry a mini high-lumen tactical flashlight. Bright light disorients night-adapted eyes for 4-5 seconds.",
                "If you suspect you are being followed, make four consecutive right turns. If they are still there, they are tailing you.",
                "Enter the nearest hotel lobby, pharmacy, or restaurant immediately and notify staff."
            )
        )
    )

    val quizQuestions: List<QuizQuestion> = listOf(
        QuizQuestion(
            id = "q1",
            question = "When someone grabs your wrist tightly with one hand, which direction should you rotate and pull your arm?",
            scenario = "You are walking through a parking lot and a stranger grabs your right wrist.",
            options = listOf(
                "Pull straight back using your entire body weight",
                "Rotate inward toward their thumb gap and yank up toward your shoulder",
                "Try to pry their 4 fingers off one by one",
                "Wait for them to let go while asking politely"
            ),
            correctIndex = 1,
            explanation = "The thumb is the single weakest structural point in any grip. Rotating directly against the thumb gap breaks holds easily without requiring superior muscle strength."
        ),
        QuizQuestion(
            id = "q2",
            question = "According to the Cooper Color Code of awareness, which condition should you maintain during daily public commute?",
            scenario = "Commuting on public buses and walking across metro stations.",
            options = listOf(
                "Condition White (Totally relaxed, listening to music on max volume)",
                "Condition Yellow (Relaxed alertness, scanning surroundings, 360-degree aware)",
                "Condition Orange (Adrenaline spike, immediate fight response)",
                "Condition Black (Complete panic and mental blackout)"
            ),
            correctIndex = 1,
            explanation = "Condition Yellow is relaxed, proactive alertness. You are aware of exits, people matching your pace, and potential blind spots while remaining calm."
        ),
        QuizQuestion(
            id = "q3",
            question = "Why is a Palm-Heel Strike recommended over a closed fist punch for self-defence?",
            scenario = "An attacker closes in within arm's reach and grabs your jacket.",
            options = listOf(
                "It hurts less for the attacker",
                "It looks more elegant",
                "The dense palm base transmits massive kinetic shock without fracturing your own fingers",
                "Fist punches are illegal in all self-defence situations"
            ),
            correctIndex = 2,
            explanation = "Unconditioned fists easily suffer 'boxer's fractures'. The palm heel uses the dense carpals supported by your forearm bones to target the attacker's chin, nose, or solar plexus safely."
        ),
        QuizQuestion(
            id = "q4",
            question = "When entering an app-based cab or auto at night, what is the safest seating position?",
            scenario = "You booked a cab alone at 10:30 PM outside an office campus.",
            options = listOf(
                "Front passenger seat next to the driver",
                "Directly behind the driver in the rear seat",
                "Middle of the rear seat",
                "Rear seat diagonal to the driver"
            ),
            correctIndex = 1,
            explanation = "Sitting directly behind the driver creates a severe blind spot for them in the rearview mirror, makes it impossible for them to grab you while driving, and allows you to monitor their navigation screen."
        ),
        QuizQuestion(
            id = "q5",
            question = "If you are seized in a rear bear hug from behind, what is your FIRST reflexive action?",
            scenario = "Someone grabs you from behind around your torso and attempts to lift you.",
            options = listOf(
                "Try to pry their locked fingers apart with your hands",
                "Drop your hips instantly into a low squat to lower your center of gravity",
                "Jump as high as possible",
                "Stand straight on your tiptoes"
            ),
            correctIndex = 1,
            explanation = "Dropping your center of gravity makes you dead weight and prevents you from being easily hoisted or dragged. From this stable base, stomp their instep or strike their groin."
        ),
        QuizQuestion(
            id = "q6",
            question = "How should you effectively scream to recruit help and break bystander apathy?",
            scenario = "A suspicious individual corners you at a quiet bus stop with bystanders across the street.",
            options = listOf(
                "Scream in high-pitch without saying words",
                "Yell 'HELP' quietly so as not to provoke them",
                "Point directly at a specific bystander and shout: 'YOU in the red jacket, call 112! I don't know this man!'",
                "Whisper to your phone"
            ),
            correctIndex = 2,
            explanation = "Assigning responsibility to a specific individual ('You in the red jacket') breaks the psychological bystander effect. Stating 'I do not know this man' prevents onlookers from dismissing it as a domestic spat."
        ),
        QuizQuestion(
            id = "q7",
            question = "When walking alone down a street at night, which side of the roadway should you walk on?",
            scenario = "Walking 600 meters from a metro station to your residence.",
            options = listOf(
                "Facing oncoming traffic so approaching cars cannot surprise you from behind",
                "With traffic at your back so headlights shine forward",
                "In dark alleys to avoid being spotted by anyone on the road",
                "Right against tall hedges with headphones on"
            ),
            correctIndex = 0,
            explanation = "Walking facing oncoming traffic ensures no vehicle or person in a vehicle can slowly stalk or pull up beside you from behind unnoticed. If a car stops, you can sprint the opposite way."
        )
    )
}
