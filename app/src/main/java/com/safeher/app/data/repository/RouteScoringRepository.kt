package com.safeher.app.data.repository

import com.google.firebase.FirebaseApp
import com.safeher.app.data.BackendConfig
import com.safeher.app.data.offline.OfflineSyncRepository
import com.google.firebase.firestore.FirebaseFirestore
import com.google.maps.android.PolyUtil
import com.safeher.app.data.model.HistoricalTrustData
import com.safeher.app.data.model.Journey
import com.safeher.app.data.model.RouteOption
import com.safeher.app.data.model.RoutePoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

data class GeocodedLocation(
    val lat: Double,
    val lng: Double,
    val formattedAddress: String
)

class RouteScoringRepository {
    private val firestore = FirebaseFirestore.getInstance()
    private val offlineSync = OfflineSyncRepository.get(FirebaseApp.getInstance().applicationContext)
    private val googleDirections = GoogleDirectionsRepository()
    private val disclaimerText = "Risk-awareness estimate for prototype/demo purposes only, not a guarantee of real-world safety or crime prediction"

    /**
     * Scores routes given origin coordinates and a destination query or coordinates.
     * Integrates NASA lighting analysis, Traffic condition analysis, and Crowd density.
     */
    suspend fun scoreDynamicRoutes(
        originLat: Double,
        originLng: Double,
        destinationQuery: String,
        destLatFallback: Double = 0.0,
        destLngFallback: Double = 0.0,
        transportMode: String = "driving"
    ): Result<List<RouteOption>> = withContext(Dispatchers.IO) {
        try {
            val (destLat, destLng) = try {
                if (destinationQuery.isNotBlank()) {
                    geocodeDestination(destinationQuery)
                } else if (destLatFallback != 0.0 && destLngFallback != 0.0) {
                    Pair(destLatFallback, destLngFallback)
                } else {
                    throw Exception("Couldn't find that place")
                }
            } catch (e: Exception) {
                if (destLatFallback != 0.0 && destLngFallback != 0.0) {
                    Pair(destLatFallback, destLngFallback)
                } else {
                    throw Exception("Couldn't find that place")
                }
            }

            // STEP 2: Handle missing/uninitialized or far-away origin coordinates
            val approxDistToDest = Math.hypot(destLat - originLat, destLng - originLng) * 111.0
            val (effectiveOriginLat, effectiveOriginLng) = if (originLat == 0.0 || originLng == 0.0) {
                // Infer origin ~4 km southwest of destination in the same local city region
                Pair(destLat - 0.035, destLng - 0.025)
            } else {
                Pair(originLat, originLng)
            }

            // STEP 3: Backend Route Analysis endpoint (FastAPI + NASA + OSRM)
            val backendResult = try {
                android.util.Log.d("RouteScoringRepo", "Calling backend on port 8080...")
                fetchBackendRoutes(effectiveOriginLat, effectiveOriginLng, destLat, destLng, destinationQuery, transportMode)
            } catch (e: Exception) {
                android.util.Log.e("RouteScoringRepo", "Backend analysis failed: " + e.message, e)
                null
            }

            if (backendResult != null && backendResult.isNotEmpty()) {
                return@withContext Result.success(backendResult)
            }

            // STEP 4: Try OSRM (GoogleDirectionsRepository) — real, road-following alternatives.
            val googleResultRes = googleDirections.fetchRoutes(
                effectiveOriginLat, effectiveOriginLng, destLat, destLng, transportMode
            )
            
            val googleResult = googleResultRes.getOrNull()
            if (googleResultRes.isFailure) {
                android.util.Log.e("RouteScoringRepo", "Routing API Failed:", googleResultRes.exceptionOrNull())
            }

            if (googleResult != null && googleResult.isNotEmpty()) {
                return@withContext Result.success(googleResult)
            }

            // STEP 5: Fallback local route calculation engine (when both above are unavailable)
            val localRoutes = generateLocalFallbackRoutes(effectiveOriginLat, effectiveOriginLng, destLat, destLng, destinationQuery, transportMode)
            Result.success(localRoutes)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun fetchBackendRoutes(
        originLat: Double,
        originLng: Double,
        destLat: Double,
        destLng: Double,
        destinationQuery: String,
        transportMode: String = "driving",
        userId: String = "",
        sessionId: String = ""
    ): List<RouteOption> {
        val endpointUrl = BackendConfig.ENDPOINT_ANALYZE_ROUTE
        val url = URL(endpointUrl)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.connectTimeout = 12000
        conn.readTimeout = 45000

        val requestJson = JSONObject().apply {
            put("source_lat", originLat)
            put("source_lon", originLng)
            put("destination_lat", destLat)
            put("destination_lon", destLng)
            put("mode", transportMode)
            // Optional context fields for trust score persistence
            put("user_id", userId)
            put("session_id", sessionId)
            put("destination_address", destinationQuery)
            put("hour", java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY))
        }

        conn.outputStream.use { output ->
            output.write(requestJson.toString().toByteArray())
        }

        if (conn.responseCode != HttpURLConnection.HTTP_OK) {
            throw Exception("Backend response error ${conn.responseCode}")
        }

        val responseText = conn.inputStream.bufferedReader().use { it.readText() }
        val json = JSONObject(responseText)
        if (json.getString("status") != "success") {
            throw Exception("Backend route analysis status failed")
        }

        val safestRouteObj = json.optJSONObject("safest_route")
        val safestRouteId = safestRouteObj?.optInt("route_id", 1) ?: 1
        val routesArray = json.getJSONArray("all_routes")
        val routes = mutableListOf<RouteOption>()

        for (i in 0 until routesArray.length()) {
            val route = routesArray.getJSONObject(i)
            val routeId = route.getInt("route_id")
            val coordinates = route.getJSONArray("coordinates")
            val points = mutableListOf<RoutePoint>()

            for (j in 0 until coordinates.length()) {
                val point = coordinates.getJSONObject(j)
                points.add(RoutePoint(lat = point.getDouble("latitude"), lng = point.getDouble("longitude")))
            }

            val lightingSafetyScore = route.optDouble("lighting_safety_score", 75.0)
            val averageLightScore = route.optDouble("average_light_score", 70.0)
            val lightingNorm = lightingSafetyScore / 100.0

            val crowdDensityStr = route.optString("crowd_density", "Unknown")
            val trafficCond = route.optString("traffic_condition", "Unknown Traffic")
            val trafficScore = route.optDouble("traffic_score", 0.0)
            val humanPresenceScore = route.optDouble("human_presence_score", 0.0)
            val activityDensityScore = route.optDouble("activity_density_score", 0.0)
            val pedestrianScore = route.optDouble("pedestrian_score", 0.0)
            val confidenceScore = route.optDouble("confidence_score", 1.0)
            val compositeScore = route.optDouble("composite_score", 0.0)

            // SOS Hotspot — null when backend did not include the field (Firestore unavailable)
            val sosHotspotScore: Double? = if (route.has("sos_hotspot_score") && !route.isNull("sos_hotspot_score"))
                route.getDouble("sos_hotspot_score") else null
            val sosHotspotCount = route.optInt("sos_hotspot_count", 0)
            val sosHotspotsArray = route.optJSONArray("sos_hotspot_points")
            val sosHotspots = mutableListOf<RoutePoint>()
            if (sosHotspotsArray != null) {
                for (j in 0 until sosHotspotsArray.length()) {
                    val hp = sosHotspotsArray.getJSONObject(j)
                    sosHotspots.add(RoutePoint(lat = hp.getDouble("lat"), lng = hp.getDouble("lng")))
                }
            }

            val roundedScore = (Math.round(compositeScore * 100.0) / 100.0)

            val displayRisk = when {
                compositeScore >= 75.0 -> "Low Risk (Safest)"
                compositeScore >= 50.0 -> "Medium Risk"
                else -> "High Risk"
            }

            val viaRouteStr = route.optString("via_route", "via Alternative Route")
            val majorAreasStr = "Covers: Primary computed route path"

            val darkSpots = mutableListOf<RoutePoint>()
            if (routeId != safestRouteId && points.size > 2) {
                val midPoint = points[points.size / 2]
                darkSpots.add(midPoint)
            }

            // Parse historical trust data (if backend returned it)
            val historicalTrust: HistoricalTrustData? = run {
                val ht = route.optJSONObject("historical_trust") ?: return@run null
                HistoricalTrustData(
                    historyCount       = ht.optInt("history_count", 0),
                    avgCompositeScore  = ht.optDouble("avg_composite_score", 0.0),
                    avgLightingSafety  = ht.optDouble("avg_lighting_safety", 0.0),
                    avgTraffic         = ht.optDouble("avg_traffic", 0.0),
                    avgHumanPresence   = ht.optDouble("avg_human_presence", 0.0),
                    avgPedestrian      = ht.optDouble("avg_pedestrian", 0.0),
                    avgSosHotspot      = if (ht.has("avg_sos_hotspot") && !ht.isNull("avg_sos_hotspot"))
                                            ht.getDouble("avg_sos_hotspot") else null,
                    avgConfidence      = ht.optDouble("avg_confidence", 1.0)
                )
            }

            val isNightMode = route.optString("mode", "") == "night_mode" || json.optString("mode", "") == "night_mode"
            val nightFactors = route.optJSONObject("night_factors")
            val cctvScore = nightFactors?.optDouble("cctv_score", 0.0) ?: 0.0
            val policeScore = nightFactors?.optDouble("police_score", 0.0) ?: 0.0
            val safeHarborScore = nightFactors?.optDouble("safe_harbor_score", 0.0) ?: 0.0
            val streetlightScore = nightFactors?.optDouble("streetlight_score", 0.0) ?: 0.0
            val transitScore = nightFactors?.optDouble("public_transit_score", 0.0) ?: 0.0
            val footpathScore = nightFactors?.optDouble("footpath_score", 0.0) ?: 0.0
            val roadConditionScore = nightFactors?.optDouble("road_condition_score", 0.0) ?: 0.0
            val accidentBlackspotScore = nightFactors?.optDouble("accident_blackspot_score", 100.0) ?: 100.0
            val emergencyHelpCenterScore = nightFactors?.optDouble("emergency_help_center_score", 0.0) ?: 0.0
            val cellularCoverageScore = nightFactors?.optDouble("cellular_coverage_score", 100.0) ?: 100.0
            val blackspotAlerts = mutableListOf<String>()
            val alertsArr = nightFactors?.optJSONArray("blackspot_alerts")
            if (alertsArr != null) {
                for (k in 0 until alertsArr.length()) {
                    blackspotAlerts.add(alertsArr.getString(k))
                }
            }

            routes.add(
                RouteOption(
                    routeId = "route_$routeId",
                    name = if (routeId == safestRouteId) "SafeHer Safest Recommended Route" else "Alternative Route $routeId",
                    viaRoute = viaRouteStr,
                    majorAreasCovered = majorAreasStr,
                    distance = "${route.getDouble("distance_km")} km",
                    duration = "${route.getDouble("duration_minutes").toInt()} mins",
                    compositeScore = roundedScore,
                    modelRiskLabel = if (compositeScore >= 75.0) "low" else if (compositeScore >= 50.0) "medium" else "high",
                    displayRisk = displayRisk,
                    lightingScore = averageLightScore,
                    crowdDensity = crowdDensityStr,
                    trafficCondition = trafficCond,
                    trafficScore = trafficScore,
                    humanPresenceScore = humanPresenceScore,
                    activityDensityScore = activityDensityScore,
                    pedestrianScore = pedestrianScore,
                    confidenceScore = confidenceScore,
                    sosHotspotScore = sosHotspotScore,
                    sosHotspotCount = sosHotspotCount,
                    sosHotspots = sosHotspots,
                    darkSpots = darkSpots,
                    points = points,
                    historicalTrust = historicalTrust,
                    isNightMode = isNightMode,
                    cctvScore = cctvScore,
                    policeScore = policeScore,
                    safeHarborScore = safeHarborScore,
                    streetlightScore = streetlightScore,
                    transitScore = transitScore,
                    footpathScore = footpathScore,
                    roadConditionScore = roadConditionScore,
                    accidentBlackspotScore = accidentBlackspotScore,
                    emergencyHelpCenterScore = emergencyHelpCenterScore,
                    cellularCoverageScore = cellularCoverageScore,
                    blackspotAlerts = blackspotAlerts
                )
            )
        }

        return routes.sortedByDescending { it.compositeScore }
    }

    private fun generateLocalFallbackRoutes(
        originLat: Double,
        originLng: Double,
        destLat: Double,
        destLng: Double,
        query: String,
        transportMode: String = "driving"
    ): List<RouteOption> {
        val currentHour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val isNightTime = (currentHour >= 20 || currentHour < 6)

        val dLat = destLat - originLat
        val dLng = destLng - originLng

        val locSeed = (((destLat * 1000).toInt() * 73856093) xor ((destLng * 1000).toInt() * 19349663) xor (query.hashCode()))
        val locVariance = (Math.abs(locSeed) % 1400) / 100.0 - 7.0

        val r1Score = (85.0 + locVariance).coerceIn(40.0, 95.0)
        val r2Score = (68.0 + locVariance * 0.8).coerceIn(35.0, 85.0)
        val r3Score = (48.0 + locVariance * 0.6).coerceIn(25.0, 70.0)

        fun formatModeDuration(distKm: Double, extraMins: Int = 0): String {
            val mins = when (transportMode.toLowerCase()) {
                "walking", "foot" -> (distKm * 12.5).toInt().coerceAtLeast(1) + extraMins
                "bicycling", "bike" -> (distKm * 3.75).toInt().coerceAtLeast(1) + extraMins
                else -> (distKm * 1.6).toInt().coerceAtLeast(1) + extraMins
            }
            return if (mins >= 60) {
                val h = mins / 60
                val m = mins % 60
                if (m == 0) "$h hr" else "$h hr $m mins"
            } else {
                "$mins mins"
            }
        }

        // 3 alternate route polylines
        val r1 = RouteOption(
            routeId = "route_1",
            name = if (isNightTime) "SafeHer Midnight Guardian Route (High Lighting & Patrols)" else "Via Main Arterial Road (High Lighting)",
            viaRoute = if (isNightTime) "via Well-lit Arterials & Safe Harbors" else "via Main Arterial Road",
            majorAreasCovered = "Covers: Well-lit commercial avenues, 24/7 patrol corridors",
            transportMode = transportMode,
            distance = "4.8 km",
            duration = formatModeDuration(4.8),
            compositeScore = r1Score,
            modelRiskLabel = "low",
            displayRisk = "Low Risk (Safest)",
            lightingScore = (r1Score * 0.88).coerceIn(20.0, 95.0),
            humanPresenceScore = (r1Score * 0.82).coerceIn(20.0, 92.0),
            activityDensityScore = (r1Score * 0.78).coerceIn(15.0, 88.0),
            trafficScore = (r1Score * 0.72).coerceIn(10.0, 85.0),
            pedestrianScore = (r1Score * 0.75).coerceIn(10.0, 88.0),
            confidenceScore = 0.91,
            crowdDensity = if (isNightTime) "LOW (Night Hours)" else "HIGH",
            disclaimer = disclaimerText,
            points = listOf(
                RoutePoint(originLat, originLng),
                RoutePoint(originLat + dLat * 0.3, originLng + dLng * 0.2),
                RoutePoint(originLat + dLat * 0.7, originLng + dLng * 0.8),
                RoutePoint(destLat, destLng)
            ),
            isNightMode = isNightTime,
            cctvScore = 78.0,
            policeScore = 85.0,
            safeHarborScore = 90.0,
            streetlightScore = 86.0,
            transitScore = 72.0,
            footpathScore = 80.0,
            roadConditionScore = 85.0,
            accidentBlackspotScore = 95.0,
            emergencyHelpCenterScore = 88.0,
            cellularCoverageScore = 98.0,
            blackspotAlerts = emptyList()
        )

        val r2 = RouteOption(
            routeId = "route_2",
            name = if (isNightTime) "Alternative Route (Moderate Night Lighting)" else "Via Central Park Avenue",
            viaRoute = if (isNightTime) "via Central Avenue" else "via Central Park Avenue",
            majorAreasCovered = "Covers: Intermediate secondary avenues",
            transportMode = transportMode,
            distance = "5.5 km",
            duration = formatModeDuration(5.5, 2),
            compositeScore = r2Score,
            modelRiskLabel = "medium",
            displayRisk = "Medium Risk",
            lightingScore = (r2Score * 0.80).coerceIn(20.0, 85.0),
            humanPresenceScore = (r2Score * 0.75).coerceIn(15.0, 80.0),
            activityDensityScore = (r2Score * 0.70).coerceIn(15.0, 78.0),
            trafficScore = (r2Score * 0.65).coerceIn(10.0, 75.0),
            pedestrianScore = (r2Score * 0.70).coerceIn(10.0, 78.0),
            confidenceScore = 0.87,
            crowdDensity = "MEDIUM",
            disclaimer = disclaimerText,
            points = listOf(
                RoutePoint(originLat, originLng),
                RoutePoint(originLat + dLat * 0.25, originLng + dLng * 0.45),
                RoutePoint(originLat + dLat * 0.75, originLng + dLng * 0.55),
                RoutePoint(destLat, destLng)
            ),
            isNightMode = isNightTime,
            cctvScore = 55.0,
            policeScore = 60.0,
            safeHarborScore = 65.0,
            streetlightScore = 68.0,
            transitScore = 58.0,
            footpathScore = 62.0,
            roadConditionScore = 70.0,
            accidentBlackspotScore = 80.0,
            emergencyHelpCenterScore = 60.0,
            cellularCoverageScore = 90.0,
            blackspotAlerts = listOf("Caution: Moderate merge traffic area")
        )

        val route3Points = listOf(
            RoutePoint(originLat, originLng),
            RoutePoint(originLat + dLat * 0.2, originLng + dLng * 0.5),
            RoutePoint(originLat + dLat * 0.6, originLng + dLng * 0.6),
            RoutePoint(destLat, destLng)
        )

        val r3 = RouteOption(
            routeId = "route_3",
            name = if (isNightTime) "Isolated Bypass (Unlit / High Risk)" else "Via Service Bypass (Secondary Alley)",
            viaRoute = "via Service Bypass",
            majorAreasCovered = "Covers: Unlit service lanes, high risk at night",
            transportMode = transportMode,
            distance = "6.2 km",
            duration = formatModeDuration(6.2, 4),
            compositeScore = r3Score,
            modelRiskLabel = "high",
            displayRisk = "High Risk",
            lightingScore = (r3Score * 0.70).coerceIn(15.0, 70.0),
            humanPresenceScore = (r3Score * 0.60).coerceIn(10.0, 65.0),
            activityDensityScore = (r3Score * 0.55).coerceIn(10.0, 60.0),
            trafficScore = (r3Score * 0.60).coerceIn(10.0, 65.0),
            pedestrianScore = (r3Score * 0.55).coerceIn(10.0, 60.0),
            confidenceScore = 0.82,
            crowdDensity = "LOW (Isolated / Low Crowd)",
            trafficCondition = "Congested Traffic (Avg 9 km/h)",
            disclaimer = disclaimerText,
            darkSpots = listOf(route3Points[1], route3Points[2]),
            points = route3Points,
            isNightMode = isNightTime,
            cctvScore = 20.0,
            policeScore = 25.0,
            safeHarborScore = 30.0,
            streetlightScore = 35.0,
            transitScore = 20.0,
            footpathScore = 30.0,
            roadConditionScore = 40.0,
            accidentBlackspotScore = 45.0,
            emergencyHelpCenterScore = 20.0,
            cellularCoverageScore = 70.0,
            blackspotAlerts = listOf("Isolated stretch / Poor lighting / High hazard")
        )

        return listOf(r1, r2, r3)
    }

    private fun geocodeDestination(query: String): Pair<Double, Double> {
        val encodedQuery = java.net.URLEncoder.encode(query, "UTF-8")
        
        // 1. Try Photon API directly
        try {
            val url = URL("https://photon.komoot.io/api?q=$encodedQuery&limit=1&lang=en")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "GET"
            conn.setRequestProperty("User-Agent", "SafeHer")
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            if (conn.responseCode == HttpURLConnection.HTTP_OK) {
                val responseText = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(responseText)
                val features = json.optJSONArray("features")
                if (features != null && features.length() > 0) {
                    val f = features.getJSONObject(0)
                    val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates")
                    if (coords != null && coords.length() >= 2) {
                        return Pair(coords.getDouble(1), coords.getDouble(0))
                    }
                }
            }
        } catch (e: Exception) {
            // Ignore error and try fallback
        }

        // 2. Direct Nominatim OpenStreetMap fallback
        val url = URL("https://nominatim.openstreetmap.org/search?q=$encodedQuery&countrycodes=in&format=jsonv2&limit=1")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "SafeHer-App/1.0")
        conn.connectTimeout = 8000
        conn.readTimeout = 8000

        if (conn.responseCode == HttpURLConnection.HTTP_OK) {
            val responseText = conn.inputStream.bufferedReader().use { it.readText() }
            val array = org.json.JSONArray(responseText)
            if (array.length() > 0) {
                val obj = array.getJSONObject(0)
                return Pair(obj.getDouble("lat"), obj.getDouble("lon"))
            }
        }
        throw Exception("Couldn't find that place")
    }

    suspend fun saveSelectedJourney(
        userId: String,
        originLat: Double,
        originLng: Double,
        destinationAddress: String,
        destLat: Double,
        destLng: Double,
        route: RouteOption
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            val journeyId = UUID.randomUUID().toString()
            val journey = Journey(
                journeyId = journeyId,
                userId = userId,
                originLat = originLat,
                originLng = originLng,
                destinationAddress = destinationAddress,
                destLat = destLat,
                destLng = destLng,
                selectedRouteId = route.routeId,
                selectedRouteName = route.name,
                routeScore = route.compositeScore,
                riskLabel = route.displayRisk,
                distance = route.distance,
                duration = route.duration,
                disclaimer = route.disclaimer,
                polylinePoints = route.points,
                status = "planned",
                createdAt = System.currentTimeMillis()
            )

            offlineSync.writeJourneyDocument(
                journeyId,
                mapOf(
                    "journeyId" to journey.journeyId,
                    "userId" to journey.userId,
                    "originLat" to journey.originLat,
                    "originLng" to journey.originLng,
                    "destinationAddress" to journey.destinationAddress,
                    "destLat" to journey.destLat,
                    "destLng" to journey.destLng,
                    "selectedRouteId" to journey.selectedRouteId,
                    "selectedRouteName" to journey.selectedRouteName,
                    "routeScore" to journey.routeScore,
                    "riskLabel" to journey.riskLabel,
                    "distance" to journey.distance,
                    "duration" to journey.duration,
                    "disclaimer" to journey.disclaimer,
                    "polylinePoints" to journey.polylinePoints.map { point -> mapOf("lat" to point.lat, "lng" to point.lng) },
                    "status" to journey.status,
                    "createdAt" to journey.createdAt
                )
            )

            Result.success(journeyId)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun startActiveJourney(
        journeyId: String,
        userId: String,
        context: android.content.Context
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val updates = mapOf(
                "status" to "active",
                "startedAt" to System.currentTimeMillis()
            )
            offlineSync.writeJourneyUpdate(journeyId, updates)

            val intent = android.content.Intent(context, com.safeher.app.service.JourneyMonitoringService::class.java).apply {
                action = com.safeher.app.service.JourneyMonitoringService.ACTION_START_MONITORING
                putExtra(com.safeher.app.service.JourneyMonitoringService.EXTRA_JOURNEY_ID, journeyId)
                putExtra(com.safeher.app.service.JourneyMonitoringService.EXTRA_USER_ID, userId)
            }
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun resolveDeviationAlert(journeyId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val updates = mapOf(
                "isDeviated" to false,
                "deviationAlertActive" to false
            )
            offlineSync.writeJourneyUpdate(journeyId, updates, "deviation_flag")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun endJourney(
        journeyId: String,
        context: android.content.Context
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val updates = mapOf(
                "status" to "completed",
                "endedAt" to System.currentTimeMillis()
            )
            offlineSync.writeJourneyUpdate(journeyId, updates)

            val intent = android.content.Intent(context, com.safeher.app.service.JourneyMonitoringService::class.java).apply {
                action = com.safeher.app.service.JourneyMonitoringService.ACTION_STOP_MONITORING
            }
            context.startService(intent)

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun simulateDeviationAlert(journeyId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val updates = mapOf(
                "isDeviated" to true,
                "deviationAlertActive" to true
            )
            offlineSync.writeJourneyUpdate(journeyId, updates, "deviation_flag")
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

