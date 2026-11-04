package com.safeher.app.ui.admin

import android.content.Context
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.safeher.app.data.model.SosAlert
import com.safeher.app.data.model.User
import com.safeher.app.data.repository.AdminAlertFilter
import com.safeher.app.data.repository.AdminAlertsState
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

enum class AdminViewMode {
    LIST, MAP, HOTSPOTS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminHomeScreen(
    user: User,
    onSignOut: () -> Unit,
    adminViewModel: AdminViewModel = viewModel()
) {
    val context = LocalContext.current
    val alertsState by adminViewModel.alertsState.collectAsState()
    val currentFilter by adminViewModel.currentFilter.collectAsState()

    // Keep the LAST good list when errors or loading occur
    var lastGoodAlerts by remember { mutableStateOf<List<SosAlert>>(emptyList()) }
    var isFromCache by remember { mutableStateOf(false) }

    LaunchedEffect(alertsState) {
        when (val state = alertsState) {
            is AdminAlertsState.Data -> {
                lastGoodAlerts = state.alerts
                isFromCache = state.fromCache
            }
            else -> { /* keep lastGoodAlerts */ }
        }
    }

    var currentViewMode by remember { mutableStateOf(AdminViewMode.LIST) }
    var selectedAlertForDetail by remember { mutableStateOf<SosAlert?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    // Live minute ticker so relative time ("3 min ago") updates every minute
    var currentTime by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000L)
            currentTime = System.currentTimeMillis()
        }
    }

    // Transaction action results observer
    LaunchedEffect(Unit) {
        adminViewModel.actionResultEvent.collect { result ->
            when (result) {
                is com.safeher.app.data.repository.AlertActionResult.Success -> {
                    snackbarHostState.showSnackbar("Alert marked as ${result.newStatus.uppercase(Locale.getDefault())}")
                }
                is com.safeher.app.data.repository.AlertActionResult.AlreadyHandled -> {
                    snackbarHostState.showSnackbar("Already ${result.currentStatus} by ${result.handledByName}")
                }
                is com.safeher.app.data.repository.AlertActionResult.NotFound -> {
                    snackbarHostState.showSnackbar("Alert not found in system")
                }
                is com.safeher.app.data.repository.AlertActionResult.Error -> {
                    snackbarHostState.showSnackbar("Error: ${result.message}")
                }
            }
        }
    }

    // New-alert signal: snackbar, vibrate, and alarm sound
    LaunchedEffect(Unit) {
        adminViewModel.newAlertEvent.collect { alert ->
            try {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                    vibratorManager?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(500)
                }
            } catch (_: Exception) { }

            try {
                val alertUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                val ringtone = RingtoneManager.getRingtone(context, alertUri)
                ringtone?.play()
            } catch (_: Exception) { }

            snackbarHostState.showSnackbar(
                message = "New SOS from ${alert.userName}",
                duration = SnackbarDuration.Short
            )
        }
    }

    // Sort: unacknowledged first, then newest
    val sortedAlerts = remember(lastGoodAlerts) {
        lastGoodAlerts.sortedWith(
            compareBy<SosAlert> { alert ->
                if (alert.status == SosAlert.STATUS_ACTIVE) 0 else 1
            }.thenByDescending { it.timestamp }
        )
    }

    val activeCount = lastGoodAlerts.count { it.status == SosAlert.STATUS_ACTIVE }
    val acknowledgedCount = lastGoodAlerts.count { it.status == SosAlert.STATUS_ACKNOWLEDGED }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Security Room",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Badge(
                            containerColor = if (activeCount > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.secondary,
                            contentColor = MaterialTheme.colorScheme.onError
                        ) {
                            Text(
                                text = "$activeCount active",
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            currentViewMode = if (currentViewMode == AdminViewMode.LIST) AdminViewMode.MAP else AdminViewMode.LIST
                        }
                    ) {
                        Icon(
                            imageVector = if (currentViewMode == AdminViewMode.LIST) Icons.Default.Map else Icons.Default.List,
                            contentDescription = "Toggle View"
                        )
                    }
                    IconButton(onClick = onSignOut) {
                        Icon(Icons.Default.ExitToApp, contentDescription = "Sign Out")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    titleContentColor = MaterialTheme.colorScheme.onErrorContainer,
                    actionIconContentColor = MaterialTheme.colorScheme.onErrorContainer
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Offline banner if snapshot came from local cache
                if (isFromCache) {
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.CloudOff,
                                contentDescription = "Offline",
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Offline - showing cached data",
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                // Error banner with Retry button (retaining the LAST good list)
                if (alertsState is AdminAlertsState.Error) {
                    val errorMsg = (alertsState as AdminAlertsState.Error).message
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = "Error",
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Error: $errorMsg",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    fontSize = 12.sp,
                                    maxLines = 2
                                )
                            }
                            TextButton(onClick = { adminViewModel.retry() }) {
                                Text("Retry", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Filter Chips Row: Active | Acknowledged | Resolved | All (default: Active + Acknowledged)
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = currentFilter == AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED,
                            onClick = { adminViewModel.setFilter(AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED) },
                            label = { Text("Active & Ack") },
                            leadingIcon = if (currentFilter == AdminAlertFilter.ACTIVE_AND_ACKNOWLEDGED) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = currentFilter == AdminAlertFilter.ACTIVE,
                            onClick = { adminViewModel.setFilter(AdminAlertFilter.ACTIVE) },
                            label = { Text("Active") },
                            leadingIcon = if (currentFilter == AdminAlertFilter.ACTIVE) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = currentFilter == AdminAlertFilter.ACKNOWLEDGED,
                            onClick = { adminViewModel.setFilter(AdminAlertFilter.ACKNOWLEDGED) },
                            label = { Text("Acknowledged") },
                            leadingIcon = if (currentFilter == AdminAlertFilter.ACKNOWLEDGED) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = currentFilter == AdminAlertFilter.RESOLVED,
                            onClick = { adminViewModel.setFilter(AdminAlertFilter.RESOLVED) },
                            label = { Text("Resolved") },
                            leadingIcon = if (currentFilter == AdminAlertFilter.RESOLVED) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                        FilterChip(
                            selected = currentFilter == AdminAlertFilter.ALL,
                            onClick = { adminViewModel.setFilter(AdminAlertFilter.ALL) },
                            label = { Text("All") },
                            leadingIcon = if (currentFilter == AdminAlertFilter.ALL) {
                                { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(14.dp)) }
                            } else null
                        )
                    }
                }

                // Subheader / View Mode Switcher
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Alerts: ${lastGoodAlerts.size} ($activeCount active, $acknowledgedCount ack)",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp
                        )

                        SingleChoiceSegmentedButtonRow {
                            SegmentedButton(
                                selected = (currentViewMode == AdminViewMode.LIST),
                                onClick = { currentViewMode = AdminViewMode.LIST },
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                            ) {
                                Icon(Icons.Default.List, contentDescription = "List", modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("List", fontSize = 11.sp)
                            }
                            SegmentedButton(
                                selected = (currentViewMode == AdminViewMode.MAP),
                                onClick = { currentViewMode = AdminViewMode.MAP },
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                            ) {
                                Icon(Icons.Default.Map, contentDescription = "Map", modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("Map", fontSize = 11.sp)
                            }
                            SegmentedButton(
                                selected = (currentViewMode == AdminViewMode.HOTSPOTS),
                                onClick = { currentViewMode = AdminViewMode.HOTSPOTS },
                                shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                            ) {
                                Icon(Icons.Default.LocalFireDepartment, contentDescription = "Hotspots", modifier = Modifier.size(15.dp))
                                Spacer(modifier = Modifier.width(2.dp))
                                Text("Hotspots", fontSize = 11.sp)
                            }
                        }
                    }
                }

                // Main Content: Map, Hotspots, or List
                if (currentViewMode == AdminViewMode.HOTSPOTS) {
                    val hotspots by adminViewModel.hotspots.collectAsState()
                    AdminHotspotsView(
                        hotspots = hotspots,
                        onToggleFalseAlarm = { cellId, isFalseAlarm ->
                            adminViewModel.toggleHotspotFalseAlarm(cellId, isFalseAlarm)
                        }
                    )
                } else if (currentViewMode == AdminViewMode.MAP) {
                    AdminMultiMapView(
                        alerts = sortedAlerts,
                        onSelectAlert = { alert -> selectedAlertForDetail = alert }
                    )
                } else {
                    if (alertsState is AdminAlertsState.Loading && lastGoodAlerts.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    } else if (sortedAlerts.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "No Alerts",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(64.dp)
                                )
                                Spacer(modifier = Modifier.height(16.dp))
                                Text(
                                    text = "All Clear in Security Room",
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "No alerts found for current filter: ${currentFilter.label}",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            items(sortedAlerts, key = { it.alertId }) { alert ->
                                AdminAlertCard(
                                    alert = alert,
                                    currentTime = currentTime,
                                    onCardClick = { selectedAlertForDetail = alert },
                                    onAcknowledge = { adminViewModel.acknowledgeAlertTransactional(alert.alertId, user.uid, user.name) },
                                    onResolve = { resolution -> adminViewModel.resolveAlertTransactional(alert.alertId, user.uid, resolution) }
                                )
                            }
                        }
                    }
                }
            }

            // Incident Details Dialog
            selectedAlertForDetail?.let { alert ->
                val currentAlert = lastGoodAlerts.find { it.alertId == alert.alertId } ?: alert
                val isActionInProgress by adminViewModel.isActionInProgress.collectAsState()
                AdminAlertDetailDialog(
                    alert = currentAlert,
                    adminUid = user.uid,
                    adminName = user.name,
                    isActionInProgress = isActionInProgress,
                    onDismiss = { selectedAlertForDetail = null },
                    onAcknowledge = {
                        adminViewModel.acknowledgeAlertTransactional(currentAlert.alertId, user.uid, user.name)
                    },
                    onResolve = { resolution, note ->
                        adminViewModel.resolveAlertTransactional(currentAlert.alertId, user.uid, resolution, note)
                    }
                )
            }
        }
    }
}

@Composable
fun AdminAlertCard(
    alert: SosAlert,
    currentTime: Long,
    onCardClick: () -> Unit,
    onAcknowledge: () -> Unit,
    onResolve: (String) -> Unit
) {
    val dateFormatter = SimpleDateFormat("hh:mm:ss a", Locale.getDefault())
    val timeStr = dateFormatter.format(Date(alert.timestamp))
    val relativeTime = formatRelativeTime(alert.timestamp, currentTime)

    // Elapsed-time warning for unacknowledged alerts older than 2 minutes
    val isDelayedUnacknowledged = alert.status == SosAlert.STATUS_ACTIVE &&
            (currentTime - alert.timestamp > 2 * 60 * 1000L)

    val cardShape = RoundedCornerShape(12.dp)
    val cardModifier = if (isDelayedUnacknowledged) {
        Modifier
            .fillMaxWidth()
            .border(2.dp, MaterialTheme.colorScheme.error, cardShape)
            .clickable(onClick = onCardClick)
    } else {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onCardClick)
    }

    ElevatedCard(
        modifier = cardModifier,
        shape = cardShape
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            // Header: Name & Status Chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Alert Icon",
                        tint = when (alert.status) {
                            SosAlert.STATUS_ACKNOWLEDGED -> MaterialTheme.colorScheme.tertiary
                            SosAlert.STATUS_RESOLVED -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.error
                        }
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = alert.userName,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Status chip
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
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Phone
            Text(
                text = "Phone: ${alert.userPhone.ifEmpty { "Not provided" }}",
                fontSize = 14.sp
            )

            // Relative time + Triggered time
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 2.dp)
            ) {
                if (isDelayedUnacknowledged) {
                    Icon(
                        Icons.Default.AccessTimeFilled,
                        contentDescription = "Delayed response",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "$relativeTime (Unacknowledged > 2m)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text(
                        text = "$relativeTime ($timeStr)",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Location
            Text(
                text = "Location: Lat ${String.format("%.4f", alert.lat)}, Lng ${String.format("%.4f", alert.lng)}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!alert.resolution.isNullOrBlank()) {
                Text(
                    text = "Resolution: ${alert.resolution}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Action Buttons
            if (alert.status != SosAlert.STATUS_RESOLVED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (alert.status == SosAlert.STATUS_ACTIVE) {
                        OutlinedButton(
                            onClick = onAcknowledge,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Check, contentDescription = "Acknowledge", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Acknowledge")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    Button(
                        onClick = { onResolve("Resolved by security room") },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = "Resolve", modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Resolve")
                    }
                }
            }
        }
    }
}

private fun formatRelativeTime(timestamp: Long, now: Long): String {
    val diffMs = (now - timestamp).coerceAtLeast(0)
    val diffMinutes = diffMs / 60_000
    val diffHours = diffMinutes / 60
    val diffDays = diffHours / 24
    return when {
        diffMinutes < 1 -> "Just now"
        diffMinutes < 60 -> "$diffMinutes min ago"
        diffHours < 24 -> "$diffHours hr ago"
        else -> "$diffDays d ago"
    }
}
