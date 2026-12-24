"""
patch_route_button.py
Fixes the expandable route bottom panel in JourneyTabContent.kt so the
'Select & Save Route' button is always visible on physical mobile screens.
"""

PATH = r"c:\Users\sandh\Documents\test-ps\SafeHer\app\src\main\java\com\safeher\app\ui\journey\JourneyTabContent.kt"

with open(PATH, "r", encoding="utf-8") as f:
    text = f.read()

OLD = '''            val collapsedHeight = 48.dp
            val expandedHeight = if (uiState.routes.isEmpty()) collapsedHeight else 320.dp
            val panelHeight by androidx.compose.animation.core.animateDpAsState(
                targetValue = if (routePanelExpanded) expandedHeight else collapsedHeight,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 300),
                label = "panelHeight"
            )
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(panelHeight),
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 8.dp,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            ) {
                Column {
                    // Drag handle — tap or drag up to expand / tap to collapse
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clickable { routePanelExpanded = !routePanelExpanded },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        )
                    }

                    if (routePanelExpanded) {
                        Column(modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                            if (uiState.routes.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Search a destination above for real-time safe route navigation.",
                                        color = MaterialTheme.colorScheme.outline,
                                        fontSize = 13.sp
                                    )
                                }
                            } else {
                                // Offline Verified Safest Route Banner
                                if (uiState.isOfflineVerifiedRoute) {
                                    Surface(
                                        color = Color(0xFF1B5E20).copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = Color(0xFF2E7D32),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column {
                                                Text(
                                                    text = "Offline Safest Route Active 🛡️",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                    color = Color(0xFF1B5E20)
                                                )
                                                Text(
                                                    text = "Loaded from your offline database. Zero computation needed.",
                                                    fontSize = 10.sp,
                                                    color = Color(0xFF2E7D32)
                                                )
                                            }
                                        }
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 220.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {'''

NEW = '''            val collapsedHeight = 48.dp
            val expandedHeight = if (uiState.routes.isEmpty()) collapsedHeight else 420.dp
            val panelHeight by androidx.compose.animation.core.animateDpAsState(
                targetValue = if (routePanelExpanded) expandedHeight else collapsedHeight,
                animationSpec = androidx.compose.animation.core.tween(durationMillis = 300),
                label = "panelHeight"
            )
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(panelHeight),
                color = MaterialTheme.colorScheme.background,
                shadowElevation = 8.dp,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Drag handle — tap or drag up to expand / tap to collapse
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clickable { routePanelExpanded = !routePanelExpanded },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.4f))
                        )
                    }

                    if (routePanelExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                        ) {
                            if (uiState.routes.isEmpty()) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(20.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "Search a destination above for real-time safe route navigation.",
                                        color = MaterialTheme.colorScheme.outline,
                                        fontSize = 13.sp
                                    )
                                }
                            } else {
                                // Offline Verified Safest Route Banner
                                if (uiState.isOfflineVerifiedRoute) {
                                    Surface(
                                        color = Color(0xFF1B5E20).copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = Color(0xFF2E7D32),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Column {
                                                Text(
                                                    text = "Offline Safest Route Active 🛡️",
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 12.sp,
                                                    color = Color(0xFF1B5E20)
                                                )
                                                Text(
                                                    text = "Loaded from your offline database. Zero computation needed.",
                                                    fontSize = 10.sp,
                                                    color = Color(0xFF2E7D32)
                                                )
                                            }
                                        }
                                    }
                                }
                                LazyColumn(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {'''

# Normalize line endings for replacement
norm_text = text.replace("\r\n", "\n")
norm_old = OLD.replace("\r\n", "\n")
norm_new = NEW.replace("\r\n", "\n")

if norm_old in norm_text:
    norm_text = norm_text.replace(norm_old, norm_new, 1)
    with open(PATH, "w", encoding="utf-8") as f:
        f.write(norm_text)
    print("[OK] Successfully patched JourneyTabContent.kt")
else:
    print("[ERROR] Could not find target block in JourneyTabContent.kt")

