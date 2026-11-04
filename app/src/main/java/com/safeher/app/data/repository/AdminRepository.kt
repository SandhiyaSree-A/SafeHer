package com.safeher.app.data.repository

import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.safeher.app.data.model.AlertStateMachine
import com.safeher.app.data.model.SosAlert
import com.safeher.app.data.model.SosHotspot
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

sealed interface AdminAlertsState {
    object Loading : AdminAlertsState
    data class Data(val alerts: List<SosAlert>, val fromCache: Boolean) : AdminAlertsState
    data class Error(val message: String) : AdminAlertsState
}

sealed interface AlertActionResult {
    data class Success(val alertId: String, val newStatus: String) : AlertActionResult
    data class AlreadyHandled(val alertId: String, val handledByName: String, val currentStatus: String) : AlertActionResult
    data class NotFound(val alertId: String) : AlertActionResult
    data class Error(val message: String) : AlertActionResult
}

class AlertAlreadyHandledException(val alertId: String, val handledByName: String, val currentStatus: String) :
    Exception("Alert $alertId already handled by $handledByName (status: $currentStatus)")

class AlertNotFoundException(val alertId: String) :
    Exception("Alert $alertId not found")

enum class AdminAlertFilter(val label: String) {
    ACTIVE_AND_ACKNOWLEDGED("Active & Ack"),
    ACTIVE("Active"),
    ACKNOWLEDGED("Acknowledged"),
    RESOLVED("Resolved"),
    ALL("All")
}

class AdminRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    fun getActiveSosAlertsFlow(
        filter: AdminAlertFilter = AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED,
        onNewActiveAlert: ((SosAlert) -> Unit)? = null
    ): Flow<AdminAlertsState> = callbackFlow {
        trySend(AdminAlertsState.Loading)

        val query: Query = when (filter) {
            AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED -> {
                firestore.collection("sos_alerts")
                    .whereIn("status", listOf(SosAlert.STATUS_ACTIVE, SosAlert.STATUS_ACKNOWLEDGED))
                    .orderBy("timestamp", Query.Direction.DESCENDING)
            }
            AdminAlertFilter.ACTIVE -> {
                firestore.collection("sos_alerts")
                    .whereEqualTo("status", SosAlert.STATUS_ACTIVE)
                    .orderBy("timestamp", Query.Direction.DESCENDING)
            }
            AdminAlertFilter.ACKNOWLEDGED -> {
                firestore.collection("sos_alerts")
                    .whereEqualTo("status", SosAlert.STATUS_ACKNOWLEDGED)
                    .orderBy("timestamp", Query.Direction.DESCENDING)
            }
            AdminAlertFilter.RESOLVED -> {
                firestore.collection("sos_alerts")
                    .whereEqualTo("status", SosAlert.STATUS_RESOLVED)
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .limit(50)
            }
            AdminAlertFilter.ALL -> {
                firestore.collection("sos_alerts")
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .limit(100)
            }
        }

        var isInitialSnapshot = true
        val seenAlertIds = mutableSetOf<String>()

        val listener = query.addSnapshotListener { snapshot, error ->
            if (error != null) {
                trySend(AdminAlertsState.Error(error.localizedMessage ?: "Failed to listen for alerts"))
                return@addSnapshotListener
            }

            if (snapshot == null) {
                trySend(AdminAlertsState.Data(emptyList(), fromCache = false))
                return@addSnapshotListener
            }

            val fromCache = snapshot.metadata.isFromCache

            val alerts = snapshot.documents.mapNotNull { doc ->
                parseSosAlert(doc)
            }

            // New-alert signal: detect docChanges of type ADDED with status "active" AFTER initial snapshot
            if (isInitialSnapshot) {
                snapshot.documents.forEach { doc -> seenAlertIds.add(doc.id) }
                isInitialSnapshot = false
            } else {
                for (change in snapshot.documentChanges) {
                    if (change.type == DocumentChange.Type.ADDED) {
                        val alert = parseSosAlert(change.document)
                        if (alert != null && alert.status == SosAlert.STATUS_ACTIVE && !seenAlertIds.contains(alert.alertId)) {
                            seenAlertIds.add(alert.alertId)
                            onNewActiveAlert?.invoke(alert)
                        }
                    }
                }
            }

            trySend(AdminAlertsState.Data(alerts, fromCache))
        }

        awaitClose { listener.remove() }
    }

    private fun parseSosAlert(doc: DocumentSnapshot): SosAlert? {
        if (!doc.exists()) return null
        val locationMap = doc.get("location") as? Map<*, *>
        val lat = (locationMap?.get("lat") as? Number)?.toDouble() ?: (doc.getDouble("lat") ?: 0.0)
        val lng = (locationMap?.get("lng") as? Number)?.toDouble() ?: (doc.getDouble("lng") ?: 0.0)

        return SosAlert(
            alertId = doc.id,
            userId = doc.getString("userId") ?: "",
            userName = doc.getString("userName") ?: "Unknown User",
            userPhone = doc.getString("userPhone") ?: "",
            lat = lat,
            lng = lng,
            timestamp = doc.getLong("timestamp") ?: System.currentTimeMillis(),
            status = doc.getString("status") ?: SosAlert.STATUS_ACTIVE,
            acknowledgedBy = doc.getString("acknowledgedBy"),
            acknowledgedByName = doc.getString("acknowledgedByName"),
            acknowledgedAt = doc.getLong("acknowledgedAt"),
            resolvedAt = doc.getLong("resolvedAt"),
            resolvedBy = doc.getString("resolvedBy"),
            resolution = doc.getString("resolution"),
            resolutionNote = doc.getString("resolutionNote")
        )
    }

    /**
     * Transactional acknowledge: proceeds ONLY if current status is "active".
     * Prevents race conditions when multiple admins view the incident.
     */
    fun acknowledgeAlertTransactional(
        alertId: String,
        adminUid: String,
        adminName: String,
        onResult: (AlertActionResult) -> Unit
    ) {
        if (alertId.isBlank()) {
            onResult(AlertActionResult.Error("Alert ID cannot be blank"))
            return
        }

        val docRef = firestore.collection("sos_alerts").document(alertId)
        firestore.runTransaction { transaction ->
            val snapshot = transaction.get(docRef)
            if (!snapshot.exists()) {
                throw AlertNotFoundException(alertId)
            }
            val currentStatus = snapshot.getString("status") ?: SosAlert.STATUS_ACTIVE
            if (!AlertStateMachine.canAcknowledge(currentStatus)) {
                val byName = snapshot.getString("acknowledgedByName")
                    ?: snapshot.getString("acknowledgedBy")
                    ?: "another admin"
                throw AlertAlreadyHandledException(alertId, byName, currentStatus)
            }

            val now = System.currentTimeMillis()
            val updates = mapOf(
                "status" to SosAlert.STATUS_ACKNOWLEDGED,
                "acknowledgedBy" to adminUid,
                "acknowledgedByName" to adminName,
                "acknowledgedAt" to now
            )
            transaction.update(docRef, updates)
            now
        }.addOnSuccessListener {
            onResult(AlertActionResult.Success(alertId, SosAlert.STATUS_ACKNOWLEDGED))
        }.addOnFailureListener { ex ->
            when (ex) {
                is AlertAlreadyHandledException -> {
                    onResult(AlertActionResult.AlreadyHandled(ex.alertId, ex.handledByName, ex.currentStatus))
                }
                is AlertNotFoundException -> {
                    onResult(AlertActionResult.NotFound(ex.alertId))
                }
                else -> {
                    onResult(AlertActionResult.Error(ex.localizedMessage ?: "Failed to acknowledge alert"))
                }
            }
        }
    }

    /**
     * Transactional resolve: proceeds ONLY if current status is "active" or "acknowledged".
     * Disallows backwards transitions (resolved -> anything).
     */
    fun resolveAlertTransactional(
        alertId: String,
        adminUid: String,
        resolution: String = SosAlert.RESOLUTION_RESOLVED,
        resolutionNote: String? = null,
        onResult: (AlertActionResult) -> Unit
    ) {
        if (alertId.isBlank()) {
            onResult(AlertActionResult.Error("Alert ID cannot be blank"))
            return
        }

        val docRef = firestore.collection("sos_alerts").document(alertId)
        firestore.runTransaction { transaction ->
            val snapshot = transaction.get(docRef)
            if (!snapshot.exists()) {
                throw AlertNotFoundException(alertId)
            }
            val currentStatus = snapshot.getString("status") ?: SosAlert.STATUS_ACTIVE
            if (!AlertStateMachine.canResolve(currentStatus)) {
                val byName = snapshot.getString("resolvedBy") ?: "another admin"
                throw AlertAlreadyHandledException(alertId, byName, currentStatus)
            }

            val now = System.currentTimeMillis()
            val updates = mutableMapOf<String, Any>(
                "status" to SosAlert.STATUS_RESOLVED,
                "resolvedAt" to now,
                "resolvedBy" to adminUid,
                "resolution" to resolution
            )
            if (!resolutionNote.isNullOrBlank()) {
                updates["resolutionNote"] = resolutionNote
            }
            transaction.update(docRef, updates)
            now
        }.addOnSuccessListener {
            onResult(AlertActionResult.Success(alertId, SosAlert.STATUS_RESOLVED))
        }.addOnFailureListener { ex ->
            when (ex) {
                is AlertAlreadyHandledException -> {
                    onResult(AlertActionResult.AlreadyHandled(ex.alertId, ex.handledByName, ex.currentStatus))
                }
                is AlertNotFoundException -> {
                    onResult(AlertActionResult.NotFound(ex.alertId))
                }
                else -> {
                    onResult(AlertActionResult.Error(ex.localizedMessage ?: "Failed to resolve alert"))
                }
            }
        }
    }

    /**
     * Stream safety hotspots from Firestore sos_hotspots collection.
     */
    fun getHotspotsFlow(): Flow<List<SosHotspot>> = callbackFlow {
        val listener = firestore.collection("sos_hotspots")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    trySend(emptyList())
                    return@addSnapshotListener
                }
                val hotspots = snapshot?.documents?.mapNotNull { doc ->
                    val centerLat = doc.getDouble("centerLat") ?: 0.0
                    val centerLng = doc.getDouble("centerLng") ?: 0.0
                    val alertCount = doc.getLong("alertCount")?.toInt() ?: 0
                    val uniqueUserCount = doc.getLong("uniqueUserCount")?.toInt() ?: 0
                    val nightCount = doc.getLong("nightCount")?.toInt() ?: 0
                    val recentCount90d = doc.getLong("recentCount_90d")?.toInt() ?: 0
                    val lastAlertAt = doc.getLong("lastAlertAt") ?: 0L
                    val isFalseAlarm = doc.getBoolean("isFalseAlarm") ?: false
                    SosHotspot(
                        cellId = doc.id,
                        centerLat = centerLat,
                        centerLng = centerLng,
                        alertCount = alertCount,
                        uniqueUserCount = uniqueUserCount,
                        nightCount = nightCount,
                        recentCount90d = recentCount90d,
                        lastAlertAt = lastAlertAt,
                        isFalseAlarm = isFalseAlarm
                    )
                }?.sortedByDescending { it.alertCount } ?: emptyList()

                trySend(hotspots)
            }
        awaitClose { listener.remove() }
    }

    /**
     * Toggles the isFalseAlarm flag on a hotspot cell.
     */
    fun setHotspotFalseAlarm(
        cellId: String,
        isFalseAlarm: Boolean,
        onSuccess: () -> Unit = {},
        onFailure: (Exception) -> Unit = {}
    ) {
        firestore.collection("sos_hotspots").document(cellId)
            .update("isFalseAlarm", isFalseAlarm)
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener(onFailure)
    }
}
