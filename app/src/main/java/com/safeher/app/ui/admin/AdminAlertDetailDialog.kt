package com.safeher.app.ui.admin

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.firebase.firestore.FirebaseFirestore
import com.google.maps.android.compose.*
import com.safeher.app.data.model.EmergencyContact
import com.safeher.app.data.model.SosAlert
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun AdminAlertDetailDialog(
    alert: SosAlert,
    adminUid: String,
    adminName: String,
    isActionInProgress: Boolean = false,
    onDismiss: () -> Unit,
    onAcknowledge: () -> Unit,
    onResolve: (resolution: String, note: String?) -> Unit
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val hasValidCoords = alert.lat != 0.0 || alert.lng != 0.0
    val alertLatLng = if (hasValidCoords) LatLng(alert.lat, alert.lng) else LatLng(13.0827, 80.2707)

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(alertLatLng, 16f)
    }

    val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy, hh:mm:ss a", Locale.getDefault()) }
    val formattedTime = dateFormatter.format(Date(alert.timestamp))

    // Calculate relative time
    val diffSecNow = Math.max(0L, (System.currentTimeMillis() - alert.timestamp) / 1000)
    val relativeTimeStr = when {
        diffSecNow < 60 -> "Just now"
        diffSecNow < 3600 -> "${diffSecNow / 60} min ago"
        diffSecNow < 86400 -> "${diffSecNow / 3600} hr ago"
        else -> "${diffSecNow / 86400} d ago"
    }

    // Response time: acknowledgedAt - timestamp
    val responseTimeStr = if (alert.acknowledgedAt != null && alert.acknowledgedAt > alert.timestamp) {
        val rSec = (alert.acknowledgedAt - alert.timestamp) / 1000
        val m = rSec / 60
        val s = rSec % 60
        if (m > 0) "${m}m ${s}s" else "${s}s"
    } else null

    // Resolve acknowledged-by name from Firestore if missing
    var resolvedAckByName by remember(alert.alertId) { mutableStateOf(alert.acknowledgedByName ?: alert.acknowledgedBy) }
    LaunchedEffect(alert.acknowledgedBy) {
        if (!alert.acknowledgedBy.isNullOrBlank() && alert.acknowledgedByName.isNullOrBlank()) {
            FirebaseFirestore.getInstance().collection("users").document(alert.acknowledgedBy)
                .get()
                .addOnSuccessListener { doc ->
                    val name = doc.getString("name")
                    if (!name.isNullOrBlank()) {
                        resolvedAckByName = name
                    }
                }
        }
    }

    // Load user's emergency contacts
    var emergencyContacts by remember(alert.userId) { mutableStateOf<List<EmergencyContact>>(emptyList()) }
    var isLoadingContacts by remember(alert.userId) { mutableStateOf(true) }

    LaunchedEffect(alert.userId) {
        if (alert.userId.isNotBlank()) {
            FirebaseFirestore.getInstance()
                .collection("users")
                .document(alert.userId)
                .collection("emergency_contacts")
                .get()
                .addOnSuccessListener { snapshot ->
                    emergencyContacts = snapshot.documents.mapNotNull { doc ->
                        val id = doc.id
                        val name = doc.getString("name") ?: ""
                        val phone = doc.getString("phone") ?: ""
                        val relation = doc.getString("relation") ?: ""
                        EmergencyContact(id = id, name = name, phone = phone, relation = relation)
                    }
                    isLoadingContacts = false
                }
                .addOnFailureListener {
                    isLoadingContacts = false
                }
        } else {
            isLoadingContacts = false
        }
    }

    var showResolveDialog by remember { mutableStateOf(false) }
    var selectedResolutionType by remember { mutableStateOf(SosAlert.RESOLUTION_RESOLVED) }
    var resolutionNoteText by remember { mutableStateOf("") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 8.dp,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .fillMaxHeight(0.90f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header: Title & Status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Incident Details",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "ID: ${alert.alertId}",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Surface(
                        color = when (alert.status) {
                            SosAlert.STATUS_ACKNOWLEDGED -> MaterialTheme.colorScheme.tertiaryContainer
                            SosAlert.STATUS_RESOLVED -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.errorContainer
                        },
                        shape = MaterialTheme.shapes.small
                    ) {
                        Text(
                            text = alert.status.uppercase(Locale.getDefault()),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = when (alert.status) {
                                SosAlert.STATUS_ACKNOWLEDGED -> MaterialTheme.colorScheme.onTertiaryContainer
                                SosAlert.STATUS_RESOLVED -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onErrorContainer
                            },
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Scrollable Content
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // User info card
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(text = alert.userName, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                        Text(text = alert.userPhone.ifBlank { "No phone registered" }, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                                    }
                                    if (alert.userPhone.isNotBlank()) {
                                        FilledTonalIconButton(
                                            onClick = {
                                                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${alert.userPhone}"))
                                                context.startActivity(intent)
                                            }
                                        ) {
                                            Icon(Icons.Default.Call, contentDescription = "Call user")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Times & Metrics
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Triggered: $formattedTime ($relativeTimeStr)",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )

                                if (responseTimeStr != null) {
                                    Text(
                                        text = "Response Time: $responseTimeStr",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }

                                if (!resolvedAckByName.isNullOrBlank()) {
                                    val ackTime = alert.acknowledgedAt?.let { dateFormatter.format(Date(it)) } ?: "N/A"
                                    Text(
                                        text = "Acknowledged by: $resolvedAckByName at $ackTime",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                if (alert.status == SosAlert.STATUS_RESOLVED) {
                                    val resTime = alert.resolvedAt?.let { dateFormatter.format(Date(it)) } ?: "N/A"
                                    Text(
                                        text = "Resolved at: $resTime",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    if (!alert.resolution.isNullOrBlank()) {
                                        Text(
                                            text = "Resolution: ${alert.resolution}" + if (!alert.resolutionNote.isNullOrBlank()) " (${alert.resolutionNote})" else "",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Location & Actions
                    item {
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (hasValidCoords) "Lat: ${String.format(Locale.US, "%.5f", alert.lat)}, Lng: ${String.format(Locale.US, "%.5f", alert.lng)}" else "Location unavailable",
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (hasValidCoords) {
                                        IconButton(
                                            onClick = {
                                                clipboardManager.setText(AnnotatedString("${alert.lat},${alert.lng}"))
                                                Toast.makeText(context, "Coordinates copied to clipboard", Toast.LENGTH_SHORT).show()
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy coordinates", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }

                                if (hasValidCoords) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                val uri = Uri.parse("geo:${alert.lat},${alert.lng}?q=${alert.lat},${alert.lng}(${Uri.encode(alert.userName)})")
                                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                                context.startActivity(intent)
                                            },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Google Maps", fontSize = 11.sp)
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                val uri = Uri.parse("google.navigation:q=${alert.lat},${alert.lng}")
                                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                                context.startActivity(intent)
                                            },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            Icon(Icons.Default.Navigation, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Navigate", fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Non-interactive map preview (gestures disabled)
                    item {
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().height(160.dp)
                        ) {
                            GoogleMap(
                                modifier = Modifier.fillMaxSize(),
                                cameraPositionState = cameraPositionState,
                                uiSettings = MapUiSettings(
                                    scrollGesturesEnabled = false,
                                    zoomGesturesEnabled = false,
                                    tiltGesturesEnabled = false,
                                    rotationGesturesEnabled = false,
                                    zoomControlsEnabled = false,
                                    mapToolbarEnabled = false
                                )
                            ) {
                                val markerHue = when (alert.status) {
                                    SosAlert.STATUS_ACKNOWLEDGED -> BitmapDescriptorFactory.HUE_ORANGE
                                    SosAlert.STATUS_RESOLVED -> BitmapDescriptorFactory.HUE_GREEN
                                    else -> BitmapDescriptorFactory.HUE_RED
                                }
                                Marker(
                                    state = MarkerState(position = alertLatLng),
                                    title = alert.userName,
                                    icon = BitmapDescriptorFactory.defaultMarker(markerHue)
                                )
                            }
                        }
                    }

                    // Emergency Contacts Section
                    item {
                        Text(
                            text = "USER'S EMERGENCY CONTACTS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }

                    if (isLoadingContacts) {
                        item {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    } else if (emergencyContacts.isEmpty()) {
                        item {
                            Text(
                                text = "No emergency contacts registered.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        items(emergencyContacts) { contact ->
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(text = contact.name, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                        Text(text = "${contact.relation.ifBlank { "Contact" }} • ${contact.phone}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (contact.phone.isNotBlank()) {
                                        IconButton(
                                            onClick = {
                                                val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${contact.phone}"))
                                                context.startActivity(intent)
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Phone,
                                                contentDescription = "Call contact",
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Bottom Action Buttons
                if (alert.status != SosAlert.STATUS_RESOLVED) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (alert.status == SosAlert.STATUS_ACTIVE) {
                            OutlinedButton(
                                onClick = onAcknowledge,
                                enabled = !isActionInProgress,
                                modifier = Modifier.weight(1f)
                            ) {
                                if (isActionInProgress) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Acknowledge")
                                }
                            }
                        }

                        Button(
                            onClick = { showResolveDialog = true },
                            enabled = !isActionInProgress,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Resolve")
                        }
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Close")
                }
            }
        }
    }

    // Resolve Confirmation Dialog (Resolved vs False Alarm)
    if (showResolveDialog) {
        AlertDialog(
            onDismissRequest = { showResolveDialog = false },
            title = { Text("Resolve Incident") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Select incident resolution outcome:", fontSize = 13.sp)

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedResolutionType == SosAlert.RESOLUTION_RESOLVED,
                            onClick = { selectedResolutionType = SosAlert.RESOLUTION_RESOLVED }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Resolved (User safe / Patrol dispatched)", fontSize = 13.sp)
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = selectedResolutionType == SosAlert.RESOLUTION_FALSE_ALARM,
                            onClick = { selectedResolutionType = SosAlert.RESOLUTION_FALSE_ALARM }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("False Alarm (Accidental trigger)", fontSize = 13.sp)
                    }

                    OutlinedTextField(
                        value = resolutionNoteText,
                        onValueChange = { resolutionNoteText = it },
                        label = { Text("Optional note") },
                        placeholder = { Text("e.g. User confirmed safety via phone") },
                        singleLine = false,
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResolveDialog = false
                        onResolve(selectedResolutionType, resolutionNoteText.trim().ifEmpty { null })
                    }
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResolveDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
