package com.safeher.app.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.ServiceState
import android.telephony.SmsManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.*
import com.google.android.gms.maps.model.LatLng
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.maps.android.PolyUtil
import com.safeher.app.MainActivity
import com.safeher.app.data.BackendConfig
import com.safeher.app.data.model.EmergencyContact
import com.safeher.app.data.model.Journey
import com.safeher.app.data.model.SosAlert
import com.safeher.app.data.offline.ConnectivityRepository
import com.safeher.app.data.offline.OfflineSyncRepository
import com.safeher.app.util.RouteCache
import kotlinx.coroutines.*
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class JourneyMonitoringService : Service() {

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private val firestore = FirebaseFirestore.getInstance()
    private val offlineSync by lazy { OfflineSyncRepository.get(this) }

    private var currentJourneyId: String? = null
    private var currentUserId: String? = null
    private var routePoints: List<LatLng> = emptyList()

    @Volatile private var lastLocationPing: LatLng? = null
    private var lastMovementTimestamp: Long = System.currentTimeMillis()
    private var networkLossTimestamp: Long? = null

    private var offPathStartTimestamp: Long? = null
    private var isDeviationAlertTriggered: Boolean = false

    // Track each alert reason independently so low-battery / inactivity does not block shutdown alerts
    private val sentAlertReasons = ConcurrentHashMap.newKeySet<String>()

    // Pre-cached contacts & user metadata for instant offline/shutdown SMS dispatch
    @Volatile private var cachedContacts: List<EmergencyContact> = emptyList()
    @Volatile private var cachedUserName: String = "User"
    @Volatile private var cachedUserPhone: String = ""

    // Adaptive battery saving state
    @Volatile private var isPowerSavingMode: Boolean = false
    @Volatile private var isLocationUpdatesActive: Boolean = false
    @Volatile private var currentBatteryPct: Int = 100
    @Volatile private var isDeviceCharging: Boolean = false

    private lateinit var connectivityManager: ConnectivityManager
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var batteryShutdownReceiver: BroadcastReceiver? = null
    private var smsSentReceiver: BroadcastReceiver? = null
    private var telephonyManager: TelephonyManager? = null
    private var telephonyCallback: Any? = null
    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private val pendingSmsQueue = java.util.concurrent.ConcurrentLinkedQueue<Pair<String, String>>()

    companion object {
        const val ACTION_START_MONITORING = "com.safeher.app.action.START_JOURNEY_MONITORING"
        const val ACTION_STOP_MONITORING = "com.safeher.app.action.STOP_JOURNEY_MONITORING"
        const val EXTRA_JOURNEY_ID = "extra_journey_id"
        const val EXTRA_USER_ID = "extra_user_id"

        const val CHANNEL_ID = "journey_monitoring_channel"
        const val ALERT_CHANNEL_ID = "journey_deviation_alert_channel"
        const val NOTIFICATION_ID = 2001
        const val DEVIATION_NOTIFICATION_ID = 2002

        const val OFF_PATH_THRESHOLD_MS = 120_000L           // 2 minutes off-path
        const val INACTIVITY_THRESHOLD_MS = 300_000L         // 5 minutes movement inactivity
        const val NETWORK_LOSS_THRESHOLD_MS = 180_000L       // 3 minutes network loss
        const val POLLING_INTERVAL_MS = 15_000L              // 15 seconds location ping (normal)
        const val LOW_BATTERY_POLLING_INTERVAL_MS = 45_000L  // 45 seconds location ping (power saver)

        const val LOW_BATTERY_THRESHOLD_PCT = 15
        const val CRITICAL_BATTERY_THRESHOLD_PCT = 5
        const val BATTERY_RECOVERY_THRESHOLD_PCT = 20

        private const val REASON_INACTIVITY = "inactivity"
        private const val REASON_DEVIATION = "deviation"
        private const val REASON_NETWORK_LOSS = "network_loss"
        private const val REASON_LOW_BATTERY = "low_battery"
        private const val REASON_CRITICAL_BATTERY = "critical_battery"
        private const val REASON_SHUTDOWN = "shutdown"

        private const val PREFS_EMERGENCY_CACHE = "safeher_emergency_cache"
        private const val ACTION_SMS_SENT = "com.safeher.app.action.SMS_SENT_STATUS"
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        createNotificationChannels()
        registerNetworkWatchdog()
        registerBatteryAndShutdownWatchdog()
        registerSmsRetryWatchdog()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_MONITORING) {
            stopMonitoringService()
            return START_NOT_STICKY
        }

        val journeyId = intent?.getStringExtra(EXTRA_JOURNEY_ID)
        val userId = intent?.getStringExtra(EXTRA_USER_ID)

        if (journeyId.isNullOrEmpty() || userId.isNullOrEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        currentJourneyId = journeyId
        currentUserId = userId

        startForegroundServiceNotification()
        preloadEmergencyContext(userId)
        seedInitialLastKnownLocation()
        evaluateInitialBatteryState()
        loadJourneyRouteAndStartTracking(journeyId)

        return START_STICKY
    }

    private fun startForegroundServiceNotification() {
        val notification = buildMonitoringNotification(
            title = "SafeHer: Real-Time Journey Monitoring",
            text = "Watchdog active for Network Loss, Inactivity, Battery & Safety Deviations..."
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun buildMonitoringNotification(title: String, text: String): Notification {
        val notificationIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            notificationIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setOngoing(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun updateMonitoringNotification(title: String, text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIFICATION_ID, buildMonitoringNotification(title, text))
    }

    @SuppressLint("MissingPermission")
    private fun seedInitialLastKnownLocation() {
        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        try {
            fusedLocationClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && lastLocationPing == null) {
                    lastLocationPing = LatLng(loc.latitude, loc.longitude)
                }
            }
        } catch (_: SecurityException) {
        }
    }

    private fun preloadEmergencyContext(uid: String) {
        // 1. Load cached contacts/user synchronously from SharedPreferences first
        loadEmergencyCacheFromPrefs(uid)

        // 2. Refresh from Firestore (online or Firestore offline cache) and persist locally
        serviceScope.launch {
            try {
                val online = ConnectivityRepository.get(this@JourneyMonitoringService).currentlyOnline()
                val contactsQuery = firestore.collection("users").document(uid).collection("emergency_contacts")
                val snapshot = if (online) {
                    contactsQuery.get().await()
                } else {
                    contactsQuery.get(Source.CACHE).await()
                }
                val fetched = snapshot.toObjects(EmergencyContact::class.java).filter { it.phone.isNotBlank() }
                if (fetched.isNotEmpty()) {
                    cachedContacts = fetched
                    saveContactsToPrefs(uid, fetched)
                }
            } catch (e: Exception) {
                Log.w("JourneyService", "Preload contacts failed, using local cache: ${e.message}")
            }

            try {
                val online = ConnectivityRepository.get(this@JourneyMonitoringService).currentlyOnline()
                val userDocRef = firestore.collection("users").document(uid)
                val userDoc = if (online) userDocRef.get().await() else userDocRef.get(Source.CACHE).await()
                if (userDoc.exists()) {
                    val name = userDoc.getString("name")?.takeIf { it.isNotBlank() }
                    val phone = userDoc.getString("phone")?.takeIf { it.isNotBlank() }
                    if (name != null) cachedUserName = name
                    if (phone != null) cachedUserPhone = phone
                    saveUserMetaToPrefs(uid, cachedUserName, cachedUserPhone)
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun loadEmergencyCacheFromPrefs(uid: String) {
        try {
            val prefs = getSharedPreferences(PREFS_EMERGENCY_CACHE, Context.MODE_PRIVATE)
            val raw = prefs.getString("contacts_$uid", null)
            if (!raw.isNullOrBlank()) {
                val arr = JSONArray(raw)
                val list = mutableListOf<EmergencyContact>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val phone = obj.optString("phone", "")
                    if (phone.isNotBlank()) {
                        list.add(
                            EmergencyContact(
                                id = obj.optString("id", ""),
                                name = obj.optString("name", ""),
                                phone = phone,
                                relation = obj.optString("relation", "")
                            )
                        )
                    }
                }
                if (list.isNotEmpty()) {
                    cachedContacts = list
                }
            }
            cachedUserName = prefs.getString("user_name_$uid", cachedUserName) ?: cachedUserName
            cachedUserPhone = prefs.getString("user_phone_$uid", cachedUserPhone) ?: cachedUserPhone
        } catch (_: Exception) {
        }
    }

    private fun saveContactsToPrefs(uid: String, contacts: List<EmergencyContact>) {
        try {
            val arr = JSONArray()
            contacts.forEach { c ->
                arr.put(JSONObject().apply {
                    put("id", c.id)
                    put("name", c.name)
                    put("phone", c.phone)
                    put("relation", c.relation)
                })
            }
            getSharedPreferences(PREFS_EMERGENCY_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putString("contacts_$uid", arr.toString())
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun saveUserMetaToPrefs(uid: String, name: String, phone: String) {
        try {
            getSharedPreferences(PREFS_EMERGENCY_CACHE, Context.MODE_PRIVATE)
                .edit()
                .putString("user_name_$uid", name)
                .putString("user_phone_$uid", phone)
                .apply()
        } catch (_: Exception) {
        }
    }

    private fun loadJourneyRouteAndStartTracking(journeyId: String) {
        serviceScope.launch {
            val cached = RouteCache.load(this@JourneyMonitoringService, journeyId)
            if (cached.isNotEmpty()) {
                routePoints = cached.map { LatLng(it.lat, it.lng) }
                Log.d("JourneyService", "Loaded ${routePoints.size} route points from cache for $journeyId")
            } else {
                try {
                    val doc = firestore.collection("journeys").document(journeyId).get().await()
                    if (doc.exists()) {
                        val journey = doc.toObject(Journey::class.java)
                        if (journey != null) {
                            routePoints = journey.polylinePoints.map { LatLng(it.lat, it.lng) }
                            Log.d("JourneyService", "Loaded ${routePoints.size} polyline points for journey $journeyId")
                        }
                    }
                } catch (e: Exception) {
                    Log.e("JourneyService", "Error loading journey doc: ${e.message}")
                }
            }

            withContext(Dispatchers.Main) {
                startLocationUpdates()
            }
        }
    }

    private fun buildLocationRequest(powerSaving: Boolean): LocationRequest {
        return if (powerSaving) {
            LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, LOW_BATTERY_POLLING_INTERVAL_MS)
                .setMinUpdateIntervalMillis(30_000L)
                .build()
        } else {
            LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, POLLING_INTERVAL_MS)
                .setMinUpdateIntervalMillis(10_000L)
                .build()
        }
    }

    private fun startLocationUpdates() {
        val locationRequest = buildLocationRequest(isPowerSavingMode)

        if (!::locationCallback.isInitialized) {
            locationCallback = object : LocationCallback() {
                override fun onLocationResult(locationResult: LocationResult) {
                    val location = locationResult.lastLocation ?: return
                    processNewLocation(location.latitude, location.longitude)
                }
            }
        }

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest,
                locationCallback,
                Looper.getMainLooper()
            )
            isLocationUpdatesActive = true
        } catch (e: SecurityException) {
            Log.e("JourneyService", "Location permission missing: ${e.message}")
        }
    }

    private fun restartLocationUpdatesIfActive() {
        if (!isLocationUpdatesActive || !::locationCallback.isInitialized) return
        serviceScope.launch(Dispatchers.Main) {
            try {
                fusedLocationClient.removeLocationUpdates(locationCallback)
                fusedLocationClient.requestLocationUpdates(
                    buildLocationRequest(isPowerSavingMode),
                    locationCallback,
                    Looper.getMainLooper()
                )
                Log.i("JourneyService", "Updated GPS polling profile: powerSaving=$isPowerSavingMode")
            } catch (e: SecurityException) {
                Log.e("JourneyService", "Failed to restart location updates: ${e.message}")
            } catch (e: Exception) {
                Log.e("JourneyService", "Error switching location request: ${e.message}")
            }
        }
    }

    private fun processNewLocation(lat: Double, lng: Double) {
        val journeyId = currentJourneyId ?: return
        val currentLatLng = LatLng(lat, lng)
        val timestamp = System.currentTimeMillis()

        // 1. Inactivity Watchdog Check (track movement delta)
        val prevLoc = lastLocationPing
        if (prevLoc != null) {
            val deltaMeters = FloatArray(1)
            android.location.Location.distanceBetween(prevLoc.latitude, prevLoc.longitude, lat, lng, deltaMeters)
            if (deltaMeters[0] > 15.0) {
                lastMovementTimestamp = timestamp // User is moving
                sentAlertReasons.remove(REASON_INACTIVITY)
            }
        } else {
            lastMovementTimestamp = timestamp
        }
        lastLocationPing = currentLatLng

        val inactiveDuration = timestamp - lastMovementTimestamp
        if (inactiveDuration >= INACTIVITY_THRESHOLD_MS && !sentAlertReasons.contains(REASON_INACTIVITY)) {
            triggerEmergencySnapshotAlert(
                reasonKey = REASON_INACTIVITY,
                reason = "Inactivity Watchdog: User stopped moving for > 5 mins"
            )
        }

        // 2. Off-Path Deviation Check
        serviceScope.launch {
            try {
                currentUserId?.let { uid -> offlineSync.writeLocationPing(uid, journeyId, lat, lng, timestamp) }
                sendHeartbeatToBackend(journeyId, currentUserId ?: "", lat, lng, "active")

                if (routePoints.isNotEmpty()) {
                    // Check if destination is reached (within 60 meters of final route point)
                    val destinationPoint = routePoints.lastOrNull()
                    if (destinationPoint != null) {
                        val distToDest = FloatArray(1)
                        android.location.Location.distanceBetween(lat, lng, destinationPoint.latitude, destinationPoint.longitude, distToDest)
                        if (distToDest[0] <= 60.0f) {
                            Log.i("JourneyService", "Destination reached (${distToDest[0]}m). Completing journey navigation.")
                            offlineSync.writeJourneyUpdate(journeyId, mapOf("status" to "completed", "endedAt" to timestamp))
                            withContext(Dispatchers.Main) {
                                stopMonitoringService()
                            }
                            return@launch
                        }
                    }

                    val isOnPath = PolyUtil.isLocationOnPath(currentLatLng, routePoints, true, 150.0)

                    if (isOnPath) {
                        offPathStartTimestamp = null
                        sentAlertReasons.remove(REASON_DEVIATION)
                        if (isDeviationAlertTriggered) {
                            isDeviationAlertTriggered = false
                            offlineSync.writeJourneyUpdate(journeyId, mapOf("isDeviated" to false, "deviationAlertActive" to false), "deviation_flag")
                        }
                    } else {
                        if (offPathStartTimestamp == null) {
                            offPathStartTimestamp = timestamp
                        }
                        val durationOffPath = timestamp - (offPathStartTimestamp ?: timestamp)
                        offlineSync.writeJourneyUpdate(journeyId, mapOf("isDeviated" to true), "deviation_flag")

                        if (durationOffPath >= OFF_PATH_THRESHOLD_MS && !isDeviationAlertTriggered) {
                            isDeviationAlertTriggered = true
                            offlineSync.writeJourneyUpdate(journeyId, mapOf("deviationAlertActive" to true), "deviation_flag")
                            showDeviationNotification()
                            triggerEmergencySnapshotAlert(
                                reasonKey = REASON_DEVIATION,
                                reason = "Route Deviation Watchdog: Off-path for > 2 mins"
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("JourneyService", "Error processing location update: ${e.message}")
            }
        }
    }

    private fun registerNetworkWatchdog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    super.onLost(network)
                    networkLossTimestamp = System.currentTimeMillis()
                    Log.w("JourneyService", "Network connection lost during active journey")

                    serviceScope.launch {
                        delay(NETWORK_LOSS_THRESHOLD_MS)
                        if (networkLossTimestamp != null && !sentAlertReasons.contains(REASON_NETWORK_LOSS)) {
                            val lossDuration = System.currentTimeMillis() - (networkLossTimestamp ?: System.currentTimeMillis())
                            if (lossDuration >= NETWORK_LOSS_THRESHOLD_MS) {
                                triggerEmergencySnapshotAlert(
                                    reasonKey = REASON_NETWORK_LOSS,
                                    reason = "Network Loss Watchdog: Connection lost for > 3 mins"
                                )
                            }
                        }
                    }
                }

                override fun onAvailable(network: Network) {
                    super.onAvailable(network)
                    networkLossTimestamp = null
                    sentAlertReasons.remove(REASON_NETWORK_LOSS)
                    Log.i("JourneyService", "Network connection restored")
                }
            }
            try {
                connectivityManager.registerDefaultNetworkCallback(networkCallback!!)
            } catch (e: Exception) {
                Log.e("JourneyService", "Error registering network callback: ${e.message}")
            }
        }
    }

    private fun triggerEmergencySnapshotAlert(
        reasonKey: String,
        reason: String,
        createSosRecord: Boolean = false,
        batteryPct: Int? = null
    ) {
        if (sentAlertReasons.contains(reasonKey)) return

        serviceScope.launch {
            val uid = currentUserId ?: return@launch
            val loc = lastLocationPing
            val contacts = resolveEmergencyContacts(uid)

            val addressName = if (loc != null) {
                reverseGeocodeAddress(loc.latitude, loc.longitude)
            } else {
                "Location unavailable (no GPS fix yet)"
            }
            val smsMessage = buildSnapshotSmsMessage(reason, loc, addressName)

            var anySent = false
            for (contact in contacts) {
                if (contact.phone.isNotBlank()) {
                    if (sendMultipartSms(contact.phone, smsMessage)) {
                        anySent = true
                        Log.i("JourneyService", "Dispatched Emergency Snapshot SMS [$reasonKey] to ${contact.name} (${contact.phone})")
                    }
                }
            }

            if (anySent || createSosRecord) {
                sentAlertReasons.add(reasonKey)
            }

            if (createSosRecord) {
                persistCriticalBatteryOrShutdownAlert(uid, reasonKey, loc, batteryPct)
            }
        }
    }

    /**
     * Ultra-fast path for ACTION_SHUTDOWN:
     * 1. Skips Nominatim reverse geocoding (avoids 4-8s network timeout).
     * 2. Uses pre-cached contacts synchronously to dispatch multipart SMS immediately.
     * 3. Launches a short best-effort Firestore/Supabase record write inside goAsync() so it isn't cancelled by onDestroy().
     */
    private fun handleDeviceShutdownFastPath(pendingResult: BroadcastReceiver.PendingResult?) {
        if (sentAlertReasons.contains(REASON_SHUTDOWN)) {
            pendingResult?.finish()
            return
        }

        val uid = currentUserId
        val loc = lastLocationPing
        val batteryPct = currentBatteryPct
        val reason = "Shutdown Watchdog: Phone powering down during active journey (Battery: ${batteryPct}%)"
        val coordsFallback = if (loc != null) "Lat ${"%.5f".format(loc.latitude)}, Lng ${"%.5f".format(loc.longitude)}" else "Location unavailable (no GPS fix yet)"
        val smsMessage = buildSnapshotSmsMessage(reason, loc, coordsFallback)

        // Synchronously send SMS using in-memory / SharedPreferences contacts (<5ms, zero network dependency)
        val instantContacts = if (cachedContacts.isNotEmpty()) {
            cachedContacts
        } else if (!uid.isNullOrBlank()) {
            loadEmergencyCacheFromPrefs(uid)
            cachedContacts
        } else {
            emptyList()
        }

        var anySent = false
        for (contact in instantContacts) {
            if (contact.phone.isNotBlank() && sendMultipartSms(contact.phone, smsMessage)) {
                anySent = true
                Log.i("JourneyService", "Shutdown Fast-Path SMS sent to ${contact.name} (${contact.phone})")
            }
        }
        if (anySent) {
            sentAlertReasons.add(REASON_SHUTDOWN)
        }

        // Best-effort Firestore/Supabase + fallback cache write on independent IO scope
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(2_500L) {
                    if (!uid.isNullOrBlank()) {
                        if (!anySent) {
                            val fallbackContacts = resolveEmergencyContacts(uid)
                            for (contact in fallbackContacts) {
                                if (contact.phone.isNotBlank() && sendMultipartSms(contact.phone, smsMessage)) {
                                    anySent = true
                                }
                            }
                            if (anySent) sentAlertReasons.add(REASON_SHUTDOWN)
                        }
                        persistCriticalBatteryOrShutdownAlert(uid, REASON_SHUTDOWN, loc, batteryPct)
                    }
                }
            } catch (e: Exception) {
                Log.e("JourneyService", "Shutdown persistence error: ${e.message}")
            } finally {
                pendingResult?.finish()
            }
        }
    }

    private fun buildSnapshotSmsMessage(reason: String, loc: LatLng?, locationLabel: String): String {
        val timeStr = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date())
        val mapLine = if (loc != null) "\nMap: https://maps.google.com/?q=${loc.latitude},${loc.longitude}" else ""
        return "[SafeHer Emergency Snapshot]\nALERT: $reason\nLast Location: $locationLabel$mapLine\nTime: $timeStr"
    }

    private suspend fun resolveEmergencyContacts(uid: String): List<EmergencyContact> {
        if (cachedContacts.isNotEmpty()) return cachedContacts
        return try {
            val online = ConnectivityRepository.get(this).currentlyOnline()
            val query = firestore.collection("users").document(uid).collection("emergency_contacts")
            val snapshot = if (online) query.get().await() else query.get(Source.CACHE).await()
            val fetched = snapshot.toObjects(EmergencyContact::class.java).filter { it.phone.isNotBlank() }
            if (fetched.isNotEmpty()) {
                cachedContacts = fetched
                saveContactsToPrefs(uid, fetched)
                fetched
            } else {
                loadEmergencyCacheFromPrefs(uid)
                cachedContacts
            }
        } catch (e: Exception) {
            Log.w("JourneyService", "Firestore contacts fetch failed, trying offline cache: ${e.message}")
            try {
                val cachedSnapshot = firestore.collection("users").document(uid)
                    .collection("emergency_contacts").get(Source.CACHE).await()
                val fromFsCache = cachedSnapshot.toObjects(EmergencyContact::class.java).filter { it.phone.isNotBlank() }
                if (fromFsCache.isNotEmpty()) {
                    cachedContacts = fromFsCache
                    return fromFsCache
                }
            } catch (_: Exception) {
            }
            loadEmergencyCacheFromPrefs(uid)
            cachedContacts
        }
    }

    private suspend fun persistCriticalBatteryOrShutdownAlert(
        uid: String,
        reasonKey: String,
        loc: LatLng?,
        batteryPct: Int?
    ) {
        val timestamp = System.currentTimeMillis()
        val journeyId = currentJourneyId

        // 1. Update active journey metadata (keep status = "active" so UI flow stays consistent)
        if (!journeyId.isNullOrBlank()) {
            val updates = mutableMapOf<String, Any>(
                "lastBatteryEventAt" to timestamp
            )
            if (batteryPct != null) updates["batteryLevel"] = batteryPct
            when (reasonKey) {
                REASON_LOW_BATTERY -> {
                    updates["lowBatteryAlert"] = true
                    updates["powerSavingMode"] = true
                }
                REASON_CRITICAL_BATTERY -> {
                    updates["lowBatteryAlert"] = true
                    updates["criticalBatteryAlert"] = true
                    updates["powerSavingMode"] = true
                }
                REASON_SHUTDOWN -> {
                    updates["shutdownAlert"] = true
                }
            }
            try {
                offlineSync.writeJourneyUpdate(journeyId, updates)
            } catch (e: Exception) {
                Log.w("JourneyService", "Failed to write journey battery update: ${e.message}")
            }
        }

        // 2. For Critical Battery (<= 5%) or Shutdown, create an SOS alert visible to Security Room & Supabase
        if (reasonKey == REASON_CRITICAL_BATTERY || reasonKey == REASON_SHUTDOWN) {
            val tag = if (reasonKey == REASON_SHUTDOWN) {
                "Phone Shutting Down (${batteryPct ?: 0}%)"
            } else {
                "Critical Battery (${batteryPct ?: 5}%)"
            }
            val alertId = "bat_${UUID.randomUUID()}"
            val alertData = mapOf(
                "alertId" to alertId,
                "userId" to uid,
                "userName" to "$cachedUserName [$tag]",
                "userPhone" to cachedUserPhone,
                "location" to mapOf(
                    "lat" to (loc?.latitude ?: 0.0),
                    "lng" to (loc?.longitude ?: 0.0)
                ),
                "timestamp" to timestamp,
                "status" to SosAlert.STATUS_ACTIVE,
                "alertSource" to reasonKey
            )
            try {
                offlineSync.writeSosAlert(alertId, alertData)
            } catch (e: Exception) {
                Log.w("JourneyService", "Failed to write battery SOS alert: ${e.message}")
            }
        }
    }

    private fun sendMultipartSms(phoneNumber: String, message: String): Boolean {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            Log.w("JourneyService", "SEND_SMS permission not granted; skipping SMS to $phoneNumber")
            return false
        }
        return try {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                applicationContext.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val sentIntent = PendingIntent.getBroadcast(
                this,
                phoneNumber.hashCode(),
                Intent(ACTION_SMS_SENT).apply {
                    putExtra("phone", phoneNumber)
                    putExtra("message", message)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent>(parts.size).apply {
                    repeat(parts.size) { add(sentIntent) }
                }
                smsManager.sendMultipartTextMessage(phoneNumber, null, parts, sentIntents, null)
            } else {
                smsManager.sendTextMessage(phoneNumber, null, message, sentIntent, null)
            }
            true
        } catch (e: Exception) {
            Log.e("JourneyService", "Error sending emergency snapshot SMS to $phoneNumber: ${e.message}")
            false
        }
    }

    private fun reverseGeocodeAddress(lat: Double, lng: Double): String {
        return try {
            val url = URL("https://nominatim.openstreetmap.org/reverse?lat=$lat&lon=$lng&format=jsonv2")
            val conn = url.openConnection() as java.net.HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "SafeHer-App/1.0")
            conn.connectTimeout = 4000
            conn.readTimeout = 4000
            if (conn.responseCode == 200) {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                json.optString("display_name", "Lat $lat, Lng $lng")
            } else {
                "Lat $lat, Lng $lng"
            }
        } catch (e: Exception) {
            "Lat $lat, Lng $lng"
        }
    }

    private fun evaluateInitialBatteryState() {
        val stickyBattery = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (stickyBattery != null) {
            handleBatteryChangedIntent(stickyBattery)
        } else {
            val bm = getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val pct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (pct in 1..100) {
                currentBatteryPct = pct
                isDeviceCharging = bm?.isCharging ?: false
                evaluateBatteryThresholds(pct, isDeviceCharging)
            }
        }
    }

    private fun handleBatteryChangedIntent(intent: Intent) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return

        val pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        currentBatteryPct = pct
        isDeviceCharging = charging
        evaluateBatteryThresholds(pct, charging)
    }

    private fun evaluateBatteryThresholds(pct: Int, charging: Boolean) {
        if (charging || pct >= BATTERY_RECOVERY_THRESHOLD_PCT) {
            if (isPowerSavingMode) {
                setPowerSavingMode(enabled = false, batteryPct = pct)
            }
            if (pct >= BATTERY_RECOVERY_THRESHOLD_PCT) {
                sentAlertReasons.remove(REASON_LOW_BATTERY)
                sentAlertReasons.remove(REASON_CRITICAL_BATTERY)
            }
            return
        }

        // Low battery threshold (<= 15%, not charging)
        if (pct <= LOW_BATTERY_THRESHOLD_PCT) {
            if (!isPowerSavingMode) {
                setPowerSavingMode(enabled = true, batteryPct = pct)
            }
            if (!sentAlertReasons.contains(REASON_LOW_BATTERY)) {
                Log.w("JourneyService", "Battery at ${pct}% <= ${LOW_BATTERY_THRESHOLD_PCT}% during active journey")
                triggerEmergencySnapshotAlert(
                    reasonKey = REASON_LOW_BATTERY,
                    reason = "Low Battery Watchdog: Battery at ${pct}%, switched to Power-Saving GPS",
                    createSosRecord = false,
                    batteryPct = pct
                )
                // Also record low-battery flag on journey doc
                currentJourneyId?.let { jid ->
                    serviceScope.launch {
                        try {
                            offlineSync.writeJourneyUpdate(
                                jid,
                                mapOf("lowBatteryAlert" to true, "batteryLevel" to pct, "powerSavingMode" to true)
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }

        // Critical battery threshold (<= 5%, not charging)
        if (pct <= CRITICAL_BATTERY_THRESHOLD_PCT && !sentAlertReasons.contains(REASON_CRITICAL_BATTERY)) {
            Log.w("JourneyService", "Battery critical at ${pct}% <= ${CRITICAL_BATTERY_THRESHOLD_PCT}% during active journey")
            triggerEmergencySnapshotAlert(
                reasonKey = REASON_CRITICAL_BATTERY,
                reason = "Critical Battery Watchdog: Battery at ${pct}%, device may switch off any moment",
                createSosRecord = true,
                batteryPct = pct
            )
        }
    }

    private fun setPowerSavingMode(enabled: Boolean, batteryPct: Int) {
        if (isPowerSavingMode == enabled) return
        isPowerSavingMode = enabled
        restartLocationUpdatesIfActive()

        if (enabled) {
            updateMonitoringNotification(
                title = "SafeHer: Low-Battery Power Saver ($batteryPct%)",
                text = "GPS polling reduced to save battery. Shutdown & SMS watchdogs active."
            )
        } else {
            updateMonitoringNotification(
                title = "SafeHer: Real-Time Journey Monitoring",
                text = "Watchdog active for Network Loss, Inactivity, Battery & Safety Deviations..."
            )
        }
    }

    private fun registerBatteryAndShutdownWatchdog() {
        batteryShutdownReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_BATTERY_CHANGED -> {
                        handleBatteryChangedIntent(intent)
                    }
                    Intent.ACTION_BATTERY_LOW -> {
                        Log.w("JourneyService", "ACTION_BATTERY_LOW received during active journey (pct=$currentBatteryPct%)")
                        if (!isDeviceCharging) {
                            setPowerSavingMode(enabled = true, batteryPct = currentBatteryPct)
                            triggerEmergencySnapshotAlert(
                                reasonKey = REASON_LOW_BATTERY,
                                reason = "Low Battery Watchdog: Battery critical (${currentBatteryPct}%), device may switch off",
                                createSosRecord = false,
                                batteryPct = currentBatteryPct
                            )
                        }
                    }
                    Intent.ACTION_BATTERY_OKAY -> {
                        Log.i("JourneyService", "ACTION_BATTERY_OKAY received during active journey")
                        setPowerSavingMode(enabled = false, batteryPct = currentBatteryPct)
                        sentAlertReasons.remove(REASON_LOW_BATTERY)
                        sentAlertReasons.remove(REASON_CRITICAL_BATTERY)
                    }
                    Intent.ACTION_SHUTDOWN -> {
                        Log.w("JourneyService", "Device shutdown event received during active journey")
                        val pendingResult = goAsync()
                        handleDeviceShutdownFastPath(pendingResult)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_OKAY)
            addAction(Intent.ACTION_SHUTDOWN)
        }
        ContextCompat.registerReceiver(
            this,
            batteryShutdownReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        Log.i("JourneyService", "Registered Adaptive Battery & Shutdown Watchdog")
    }

    private fun registerSmsRetryWatchdog() {
        smsSentReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != ACTION_SMS_SENT) return
                if (resultCode != android.app.Activity.RESULT_OK) {
                    val phone = intent.getStringExtra("phone") ?: return
                    val msg = intent.getStringExtra("message") ?: return
                    val pair = phone to msg
                    if (!pendingSmsQueue.contains(pair)) {
                        pendingSmsQueue.add(pair)
                        Log.w("JourneyService", "SMS failed (code=$resultCode, likely zero-signal). Queued for retry to $phone")
                    }
                }
            }
        }
        ContextCompat.registerReceiver(
            this,
            smsSentReceiver,
            IntentFilter(ACTION_SMS_SENT),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.ServiceStateListener {
                    override fun onServiceStateChanged(serviceState: ServiceState) {
                        if (serviceState.state == ServiceState.STATE_IN_SERVICE && pendingSmsQueue.isNotEmpty()) {
                            Log.i("JourneyService", "Cellular signal restored; flushing ${pendingSmsQueue.size} queued SMS")
                            flushPendingSmsQueue()
                        }
                    }
                }
                telephonyCallback = cb
                telephonyManager?.registerTelephonyCallback(mainExecutor, cb)
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onServiceStateChanged(serviceState: ServiceState?) {
                        if (serviceState?.state == ServiceState.STATE_IN_SERVICE && pendingSmsQueue.isNotEmpty()) {
                            Log.i("JourneyService", "Cellular signal restored; flushing ${pendingSmsQueue.size} queued SMS")
                            flushPendingSmsQueue()
                        }
                    }
                }
                legacyPhoneStateListener = listener
                @Suppress("DEPRECATION")
                telephonyManager?.listen(listener, PhoneStateListener.LISTEN_SERVICE_STATE)
            }
        } catch (e: Exception) {
            Log.w("JourneyService", "Could not register cellular signal listener: ${e.message}")
        }
    }

    private fun flushPendingSmsQueue() {
        serviceScope.launch {
            while (pendingSmsQueue.isNotEmpty()) {
                val item = pendingSmsQueue.poll() ?: break
                sendMultipartSms(item.first, item.second)
                delay(500L)
            }
        }
    }

    private fun unregisterSignalRecoveryListener() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (telephonyCallback as? TelephonyCallback)?.let {
                    telephonyManager?.unregisterTelephonyCallback(it)
                }
                telephonyCallback = null
            } else {
                @Suppress("DEPRECATION")
                legacyPhoneStateListener?.let {
                    telephonyManager?.listen(it, PhoneStateListener.LISTEN_NONE)
                }
                legacyPhoneStateListener = null
            }
        } catch (_: Exception) {
        }
    }

    private fun sendHeartbeatToBackend(
        journeyId: String,
        userId: String,
        lat: Double,
        lng: Double,
        status: String
    ) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val conn = URL(BackendConfig.ENDPOINT_JOURNEY_HEARTBEAT).openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.connectTimeout = 3000
                conn.readTimeout = 3000
                conn.doOutput = true
                val body = JSONObject().apply {
                    put("journey_id", journeyId)
                    put("user_id", userId)
                    put("lat", lat)
                    put("lng", lng)
                    put("status", status)
                }
                conn.outputStream.bufferedWriter().use { it.write(body.toString()) }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // Best-effort heartbeat; do not disrupt local monitoring
            }
        }
    }

    private fun showDeviationNotification() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setContentTitle("⚠️ Route Deviation Alert")
            .setContentText("You've deviated from your planned route. Are you safe?")
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(DEVIATION_NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "Journey Monitoring Channel",
                NotificationManager.IMPORTANCE_LOW
            )
            val alertChannel = NotificationChannel(
                ALERT_CHANNEL_ID,
                "Route Deviation Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High priority notification channel for route deviation safety alerts"
                enableVibration(true)
            }

            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(serviceChannel)
            manager.createNotificationChannel(alertChannel)
        }
    }

    private fun stopMonitoringService() {
        networkCallback?.let {
            try {
                connectivityManager.unregisterNetworkCallback(it)
            } catch (e: Exception) {
                // Ignore
            }
        }
        batteryShutdownReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // Ignore
            }
            batteryShutdownReceiver = null
        }
        smsSentReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
            smsSentReceiver = null
        }
        unregisterSignalRecoveryListener()
        currentJourneyId?.let { jid ->
            sendHeartbeatToBackend(jid, currentUserId ?: "", 0.0, 0.0, "completed")
        }
        if (::fusedLocationClient.isInitialized && ::locationCallback.isInitialized) {
            fusedLocationClient.removeLocationUpdates(locationCallback)
        }
        isLocationUpdatesActive = false
        serviceScope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopMonitoringService()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
