package com.safeher.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.maps.android.compose.*
import com.safeher.app.data.model.SosHotspot
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun AdminHotspotsView(
    hotspots: List<SosHotspot>,
    onToggleFalseAlarm: (cellId: String, isFalseAlarm: Boolean) -> Unit
) {
    val chennai = remember { LatLng(13.0827, 80.2707) }
    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(chennai, 13f)
    }

    var selectedHotspot by remember { mutableStateOf<SosHotspot?>(null) }
    var pendingToggleHotspot by remember { mutableStateOf<SosHotspot?>(null) }
    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Visible Ethical Disclaimer Note (Mandatory Requirement)
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Based on SOS alerts only - not crime data.",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Threshold requires ≥ 3 alerts from ≥ 2 distinct users. Below-threshold cells shown muted.",
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                    )
                }
            }
        }

        // Map section with Circles per hotspot cell
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            GoogleMap(
                modifier = Modifier.fillMaxSize(),
                cameraPositionState = cameraPositionState,
                uiSettings = MapUiSettings(zoomControlsEnabled = true)
            ) {
                hotspots.forEach { hotspot ->
                    val center = LatLng(hotspot.centerLat, hotspot.centerLng)

                    // Color tiers by alertCount
                    val (fillColor, strokeColor) = when {
                        !hotspot.meetsThreshold -> Pair(Color.Gray.copy(alpha = 0.20f), Color.Gray.copy(alpha = 0.6f))
                        hotspot.alertCount >= 6 -> Pair(Color(0xFFE53935).copy(alpha = 0.35f), Color(0xFFD32F2F))
                        hotspot.alertCount >= 4 -> Pair(Color(0xFFFB8C00).copy(alpha = 0.35f), Color(0xFFF57C00))
                        else -> Pair(Color(0xFFFDD835).copy(alpha = 0.35f), Color(0xFFFBC02D))
                    }

                    Circle(
                        center = center,
                        radius = SosHotspot.CELL_RADIUS_METERS,
                        fillColor = fillColor,
                        strokeColor = strokeColor,
                        strokeWidth = 3f,
                        clickable = true,
                        onClick = { selectedHotspot = hotspot }
                    )

                    Marker(
                        state = MarkerState(position = center),
                        title = "Cell: ${hotspot.cellId}",
                        snippet = "${hotspot.alertCount} alerts (${hotspot.uniqueUserCount} users)",
                        icon = if (hotspot.meetsThreshold) BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED)
                               else BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_YELLOW),
                        onClick = {
                            selectedHotspot = hotspot
                            false
                        }
                    )
                }
            }
        }

        // Bottom List sorted by alertCount desc
        Surface(
            tonalElevation = 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            if (hotspots.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("No Active Safety Hotspots", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text("Aggregated cells will appear as SOS alerts are recorded.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(hotspots, key = { it.cellId }) { hotspot ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (selectedHotspot?.cellId == hotspot.cellId)
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                else if (!hotspot.meetsThreshold)
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                                else
                                    MaterialTheme.colorScheme.surface
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedHotspot = hotspot
                                    cameraPositionState.position = CameraPosition.fromLatLngZoom(
                                        LatLng(hotspot.centerLat, hotspot.centerLng), 15f
                                    )
                                }
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(
                                            text = "Cell: ${hotspot.cellId}",
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "Last alert: ${if (hotspot.lastAlertAt > 0) dateFormatter.format(Date(hotspot.lastAlertAt)) else "N/A"}",
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Surface(
                                        color = when {
                                            !hotspot.meetsThreshold -> MaterialTheme.colorScheme.surfaceVariant
                                            hotspot.alertCount >= 6 -> MaterialTheme.colorScheme.errorContainer
                                            else -> MaterialTheme.colorScheme.tertiaryContainer
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = if (!hotspot.meetsThreshold) "BELOW THRESHOLD" else "${hotspot.alertCount} ALERTS",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (!hotspot.meetsThreshold) MaterialTheme.colorScheme.onSurfaceVariant
                                                   else if (hotspot.alertCount >= 6) MaterialTheme.colorScheme.onErrorContainer
                                                   else MaterialTheme.colorScheme.onTertiaryContainer,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(6.dp))

                                // Detailed Metric Badges
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("Users: ${hotspot.uniqueUserCount}", fontSize = 10.sp) },
                                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(12.dp)) }
                                    )
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("Night: ${hotspot.nightCount}", fontSize = 10.sp) },
                                        leadingIcon = { Icon(Icons.Default.NightsStay, contentDescription = null, modifier = Modifier.size(12.dp)) }
                                    )
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("90d: ${hotspot.recentCount90d}", fontSize = 10.sp) },
                                        leadingIcon = { Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(12.dp)) }
                                    )
                                }

                                Spacer(modifier = Modifier.height(4.dp))

                                // Admin False Alarm toggle button
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    if (hotspot.isFalseAlarm) {
                                        TextButton(onClick = { pendingToggleHotspot = hotspot }) {
                                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Restore Hotspot", fontSize = 11.sp)
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = { pendingToggleHotspot = hotspot },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                        ) {
                                            Icon(Icons.Default.Flag, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Flag as false alarm", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Confirmation Dialog for Flagging / Restoring False Alarm
    if (pendingToggleHotspot != null) {
        val target = pendingToggleHotspot!!
        val isFlagging = !target.isFalseAlarm

        AlertDialog(
            onDismissRequest = { pendingToggleHotspot = null },
            title = {
                Text(if (isFlagging) "Flag as False Alarm?" else "Restore Hotspot?")
            },
            text = {
                Text(
                    if (isFlagging)
                        "Are you sure you want to flag cell ${target.cellId} as a false alarm? Route risk calculations will exclude this cell."
                    else
                        "Restore cell ${target.cellId} to active hotspot monitoring?",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cellId = target.cellId
                        pendingToggleHotspot = null
                        onToggleFalseAlarm(cellId, isFlagging)
                    }
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingToggleHotspot = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

