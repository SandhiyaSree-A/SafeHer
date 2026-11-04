package com.safeher.app.ui.admin

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.*
import com.safeher.app.data.model.SosAlert
import kotlinx.coroutines.launch

private val DEFAULT_CHENNAI_CENTER = LatLng(13.0827, 80.2707)

private data class PositionedAlert(
    val alert: SosAlert,
    val displayPosition: LatLng
)

@Composable
fun AdminMultiMapView(
    alerts: List<SosAlert>,
    onSelectAlert: (SosAlert) -> Unit
) {
    val coroutineScope = rememberCoroutineScope()

    // Filter out malformed alerts (lat == 0.0 && lng == 0.0)
    val validAlerts = remember(alerts) {
        alerts.filter { it.lat != 0.0 || it.lng != 0.0 }
    }

    // Offset alerts with identical coordinates deterministically so all pins are tappable
    val positionedAlerts = remember(validAlerts) {
        val groups = validAlerts.groupBy { Pair(it.lat, it.lng) }
        groups.flatMap { (_, group) ->
            if (group.size <= 1) {
                group.map { PositionedAlert(it, LatLng(it.lat, it.lng)) }
            } else {
                val count = group.size
                group.mapIndexed { index, alert ->
                    val angle = 2.0 * Math.PI * index / count
                    val radius = 0.00018 // approx 20 meters circular offset
                    val offsetLat = alert.lat + radius * Math.sin(angle)
                    val offsetLng = alert.lng + radius * Math.cos(angle)
                    PositionedAlert(alert, LatLng(offsetLat, offsetLng))
                }
            }
        }
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(DEFAULT_CHENNAI_CENTER, 12f)
    }

    fun fitCamera() {
        coroutineScope.launch {
            if (positionedAlerts.isEmpty()) {
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(DEFAULT_CHENNAI_CENTER, 12f)
                )
            } else if (positionedAlerts.size == 1) {
                cameraPositionState.animate(
                    CameraUpdateFactory.newLatLngZoom(positionedAlerts.first().displayPosition, 16f)
                )
            } else {
                val builder = LatLngBounds.builder()
                positionedAlerts.forEach { builder.include(it.displayPosition) }
                try {
                    cameraPositionState.animate(
                        CameraUpdateFactory.newLatLngBounds(builder.build(), 120)
                    )
                } catch (e: Exception) {
                    cameraPositionState.animate(
                        CameraUpdateFactory.newLatLngZoom(positionedAlerts.first().displayPosition, 14f)
                    )
                }
            }
        }
    }

    // Auto-fit camera when the set of visible alert IDs changes
    val alertIdsKey = remember(positionedAlerts) {
        positionedAlerts.joinToString(",") { it.alert.alertId }
    }
    LaunchedEffect(alertIdsKey) {
        fitCamera()
    }

    val activeCount = alerts.count { it.status == SosAlert.STATUS_ACTIVE }
    val ackCount = alerts.count { it.status == SosAlert.STATUS_ACKNOWLEDGED }

    Box(modifier = Modifier.fillMaxSize()) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            uiSettings = MapUiSettings(
                zoomControlsEnabled = false,
                myLocationButtonEnabled = false
            )
        ) {
            positionedAlerts.forEach { item ->
                key(item.alert.alertId) {
                    val alert = item.alert
                    val position = remember(alert.alertId, item.displayPosition.latitude, item.displayPosition.longitude) {
                        item.displayPosition
                    }
                    val markerState = rememberMarkerState(key = alert.alertId, position = position)
                    LaunchedEffect(position) {
                        markerState.position = position
                    }

                    val markerHue = remember(alert.status) {
                        when (alert.status) {
                            SosAlert.STATUS_ACTIVE -> BitmapDescriptorFactory.HUE_RED
                            SosAlert.STATUS_ACKNOWLEDGED -> BitmapDescriptorFactory.HUE_ORANGE
                            SosAlert.STATUS_RESOLVED -> BitmapDescriptorFactory.HUE_GREEN
                            else -> BitmapDescriptorFactory.HUE_RED
                        }
                    }
                    val markerIcon = remember(markerHue) {
                        BitmapDescriptorFactory.defaultMarker(markerHue)
                    }

                    Marker(
                        state = markerState,
                        title = "SOS: ${alert.userName}",
                        snippet = "Status: ${alert.status.uppercase()} | ${alert.userPhone}",
                        icon = markerIcon,
                        onClick = {
                            onSelectAlert(alert)
                            true
                        },
                        onInfoWindowClick = {
                            onSelectAlert(alert)
                        }
                    )
                }
            }
        }

        // Header Count Bar
        Surface(
            tonalElevation = 6.dp,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(16.dp)
        ) {
            Text(
                text = "Showing ${alerts.size} alerts ($activeCount active, $ackCount acknowledged)",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }

        // Recenter FAB
        FloatingActionButton(
            onClick = { fitCamera() },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ) {
            Icon(
                imageVector = Icons.Default.CenterFocusStrong,
                contentDescription = "Recenter Map"
            )
        }
    }
}
