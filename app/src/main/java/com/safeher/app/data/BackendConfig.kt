package com.safeher.app.data

/**
 * Central configuration for the SafeHer backend server URL.
 *
 * HOW TO SWITCH BETWEEN ENVIRONMENTS:
 * -------------------------------------------------------------------
 * EMULATOR (Android Studio emulator):
 *   Change BACKEND_BASE_URL to: "http://10.0.2.2:8080"
 *
 * REAL DEVICE (physical phone on the same WiFi as your laptop):
 *   Change BACKEND_BASE_URL to: "http://192.168.1.8:8080"
 *   (Use your actual laptop's local WiFi IP — run `ipconfig` on Windows to verify)
 *
 * PRODUCTION / PUBLIC INTERNET (ngrok or cloud deployment):
 *   Change BACKEND_BASE_URL to your ngrok/cloud URL, e.g.: "https://abc123.ngrok.io"
 * -------------------------------------------------------------------
 *
 * Your laptop's current local WiFi IP: 192.168.1.8
 * To verify, run on Windows: ipconfig | findstr "IPv4"
 */
object BackendConfig {

    /**
     * Set this to match your environment:
     *   "http://10.0.2.2:8080"       → Android Emulator (default)
     *   "http://192.168.1.8:8080"    → Real device on same WiFi (your current laptop IP)
     */
    const val BACKEND_BASE_URL = "http://192.168.1.8:8080"

    // Derived endpoints (do not change these)
    const val ENDPOINT_ANALYZE_ROUTE  = "$BACKEND_BASE_URL/analyze-route"
    const val ENDPOINT_SOS_EVENTS     = "$BACKEND_BASE_URL/sos-events"
    const val ENDPOINT_SAFEST_ROUTES  = "$BACKEND_BASE_URL/safest-routes"
    const val ENDPOINT_ROUTE_FEEDBACK = "$BACKEND_BASE_URL/route-feedback"
    const val ENDPOINT_JOURNEY_HEARTBEAT = "$BACKEND_BASE_URL/journey-heartbeat"
}
