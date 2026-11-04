/**
 * SafeHer Security Room - Control Center & Incident Dispatch
 * Production Real-Time Operations Script
 */

// -------------------------------------------------------------
// 1. CONFIGURATION & CONSTANTS
// -------------------------------------------------------------
const DEFAULT_FIREBASE_CONFIG = {
  apiKey: "AIzaSyDnhdimIiSm0WoQuWFVc6y6wu-lYmE83QE",
  authDomain: "safeher-e0120.firebaseapp.com",
  projectId: "safeher-e0120",
  storageBucket: "safeher-e0120.firebasestorage.app",
  messagingSenderId: "472969892360",
  appId: "1:472969892360:web:safeher-control-center"
};

// Check for custom web API key saved by administrator
const savedWebApiKey = localStorage.getItem('safeher_web_api_key');
const effectiveApiKey = (savedWebApiKey && savedWebApiKey.startsWith('AIzaSy') && !savedWebApiKey.includes('EMBEDDED'))
  ? savedWebApiKey
  : DEFAULT_FIREBASE_CONFIG.apiKey;

const firebaseConfig = {
  ...DEFAULT_FIREBASE_CONFIG,
  apiKey: effectiveApiKey
};

if (!firebase.apps.length) {
  firebase.initializeApp(firebaseConfig);
}

const auth = firebase.auth();
const db = firebase.firestore();

// Chennai City Center Coordinates (Default SOC reference location)
const CHENNAI_COORDS = [12.8712, 80.2206];

// -------------------------------------------------------------
// 2. STATE MANAGEMENT
// -------------------------------------------------------------
let currentAdminUser = null;
let currentAdminDoc = null;
let activeUnsubscribe = null;
let rawAlertsList = [];
let currentFilter = 'resolved'; // Default view to see active operations or all
let searchQuery = '';
let mapInstance = null;
let mapMarkersMap = new Map(); // alertId -> Leaflet Marker
let isAudioMuted = false;
let seenAlertIds = new Set();
let isInitialSnapshot = true;
let selectedAlertForDetail = null;

// Audio Chime (Synthesized Web Audio context so no external MP3 is needed)
let audioCtx = null;
function playEmergencyChime() {
  if (isAudioMuted) return;
  try {
    if (!audioCtx) {
      audioCtx = new (window.AudioContext || window.webkitAudioContext)();
    }
    if (audioCtx.state === 'suspended') {
      audioCtx.resume();
    }

    const osc1 = audioCtx.createOscillator();
    const osc2 = audioCtx.createOscillator();
    const gain = audioCtx.createGain();

    osc1.type = 'sine';
    osc1.frequency.setValueAtTime(880, audioCtx.currentTime); // A5
    osc1.frequency.exponentialRampToValueAtTime(440, audioCtx.currentTime + 0.35);

    osc2.type = 'triangle';
    osc2.frequency.setValueAtTime(659.25, audioCtx.currentTime); // E5
    osc2.frequency.exponentialRampToValueAtTime(329.63, audioCtx.currentTime + 0.35);

    gain.gain.setValueAtTime(0.2, audioCtx.currentTime);
    gain.gain.exponentialRampToValueAtTime(0.001, audioCtx.currentTime + 0.35);

    osc1.connect(gain);
    osc2.connect(gain);
    gain.connect(audioCtx.destination);

    osc1.start();
    osc2.start();
    osc1.stop(audioCtx.currentTime + 0.35);
    osc2.stop(audioCtx.currentTime + 0.35);
  } catch (err) {
    console.warn("Could not play synthesized audio alarm:", err);
  }
}

// -------------------------------------------------------------
// 3. MAP INITIALIZATION (OpenStreetMap Leaflet Tiles)
// -------------------------------------------------------------
function initMap() {
  if (mapInstance) return;

  const mapContainer = document.getElementById('socMap');
  if (!mapContainer) return;

  mapInstance = L.map('socMap', {
    zoomControl: false,
    attributionControl: false
  }).setView(CHENNAI_COORDS, 13);

  // Standard OpenStreetMap tiles (free, reliable, public, no watermark)
  L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
    maxZoom: 19,
    attribution: '&copy; OpenStreetMap contributors'
  }).addTo(mapInstance);

  L.control.zoom({ position: 'bottomright' }).addTo(mapInstance);
}

function createMarkerIcon(status) {
  let color = '#FF4B6E'; // Active: vibrant rose
  let pulseHtml = `<div class="absolute -inset-2 rounded-full bg-[#FF4B6E]/40 animate-ping"></div>`;

  if (status === 'acknowledged') {
    color = '#F59E0B'; // Amber
    pulseHtml = '';
  } else if (status === 'resolved') {
    color = '#10B981'; // Green
    pulseHtml = '';
  }

  const svgPin = `
    <div class="relative flex items-center justify-center w-8 h-8 cursor-pointer select-none">
      ${pulseHtml}
      <div class="relative w-8 h-8 rounded-full flex items-center justify-center shadow-lg border-2 border-white" style="background-color: ${color}">
        <svg xmlns="http://www.w3.org/2000/svg" class="w-4 h-4 text-white pointer-events-none" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
          ${status === 'resolved' 
            ? '<path d="M20 6L9 17l-5-5"/>'
            : (status === 'acknowledged' ? '<circle cx="12" cy="12" r="10"/><polyline points="12 6 12 12 16 14"/>' : '<path d="M12 2L3 7v6c0 5.55 3.84 10.74 9 12 5.16-1.26 9-6.45 9-12V7l-9-5zm-1 6h2v6h-2V8zm0 8h2v2h-2v-2z"/>')}
        </svg>
      </div>
    </div>
  `;

  return L.divIcon({
    html: svgPin,
    className: 'custom-map-pin',
    iconSize: [32, 32],
    iconAnchor: [16, 16],
    popupAnchor: [0, -16]
  });
}

function fitMapToPoints(points) {
  if (!mapInstance) return;

  if (points.length === 0) {
    mapInstance.flyTo(CHENNAI_COORDS, 13, { duration: 0.8 });
    return;
  }

  if (points.length === 1) {
    mapInstance.flyTo(points[0], 16, { duration: 0.8 });
    return;
  }

  // Outlier Protection: filter out transatlantic/emulator coordinates (e.g. Mountain View, CA vs Chennai, India)
  // If we have points in India (lat: 8..38, lng: 68..98), fit bounds strictly to them
  const indiaPoints = points.filter(p => p[0] >= 8 && p[0] <= 38 && p[1] >= 68 && p[1] <= 98);
  const targetPoints = (indiaPoints.length > 0) ? indiaPoints : points;

  if (targetPoints.length === 1) {
    mapInstance.flyTo(targetPoints[0], 16, { duration: 0.8 });
    return;
  }

  const bounds = L.latLngBounds(targetPoints);
  mapInstance.fitBounds(bounds, { padding: [50, 50], maxZoom: 16 });
}

function updateMapMarkers(alerts, shouldFitBounds = false) {
  if (!mapInstance) return;

  // Filter out malformed coordinates
  const validAlerts = alerts.filter(a => a.lat !== 0 || a.lng !== 0);

  // Group coordinates to offset co-located pins
  const coordGroups = new Map();
  validAlerts.forEach(a => {
    const key = `${a.lat.toFixed(5)},${a.lng.toFixed(5)}`;
    if (!coordGroups.has(key)) coordGroups.set(key, []);
    coordGroups.get(key).push(a);
  });

  const activeAlertIdsOnMap = new Set();
  const latLngsToFit = [];

  coordGroups.forEach((group) => {
    const count = group.length;
    group.forEach((alert, index) => {
      activeAlertIdsOnMap.add(alert.alertId);

      let displayLat = alert.lat;
      let displayLng = alert.lng;

      // Circular offset if identical coordinates share the location
      if (count > 1) {
        const angle = (2 * Math.PI * index) / count;
        const radius = 0.00025; // approx 25-30 meters
        displayLat += radius * Math.sin(angle);
        displayLng += radius * Math.cos(angle);
      }

      const position = [displayLat, displayLng];
      latLngsToFit.push(position);

      if (mapMarkersMap.has(alert.alertId)) {
        // Update existing marker only if changed
        const existingMarker = mapMarkersMap.get(alert.alertId);
        const curr = existingMarker.getLatLng();
        if (Math.abs(curr.lat - displayLat) > 0.00001 || Math.abs(curr.lng - displayLng) > 0.00001) {
          existingMarker.setLatLng(position);
        }
        if (existingMarker._pinStatus !== alert.status) {
          existingMarker.setIcon(createMarkerIcon(alert.status));
          existingMarker._pinStatus = alert.status;
        }
      } else {
        // Create new marker
        const marker = L.marker(position, {
          icon: createMarkerIcon(alert.status),
          title: `SOS: ${alert.userName}`
        }).addTo(mapInstance);
        marker._pinStatus = alert.status;

        marker.on('click', () => {
          highlightAlertInFeed(alert.alertId);
          marker.openPopup();
        });

        // Interactive Popup
        const statusClass = alert.status === 'active' 
          ? 'bg-red-100 text-red-600' 
          : (alert.status === 'acknowledged' ? 'bg-amber-100 text-amber-700' : 'bg-emerald-100 text-emerald-700');

        const popupContent = `
          <div class="font-sans text-xs p-1 space-y-1.5 min-w-[170px]">
            <div class="flex items-center justify-between gap-2 border-b pb-1">
              <strong class="text-safeher-secondary font-bold truncate max-w-[110px]">${alert.userName}</strong>
              <span class="text-[9px] font-extrabold uppercase px-1.5 py-0.5 rounded ${statusClass}">${alert.status}</span>
            </div>
            <div class="text-[11px] text-slate-600 space-y-0.5">
              <div>Phone: <strong class="text-slate-900">${alert.userPhone || 'Not provided'}</strong></div>
              <div>Time: <span>${formatRelativeTime(alert.timestamp)}</span></div>
            </div>
            <button onclick="openDetailModalById('${alert.alertId}')"
              class="w-full mt-1 px-2.5 py-1.5 bg-[#FF4B6E] hover:bg-[#E83A5D] text-white text-[11px] font-bold rounded-lg transition shadow-xs">
              View Incident Details &rarr;
            </button>
          </div>
        `;
        marker.bindPopup(popupContent, { offset: [0, -14] });

        mapMarkersMap.set(alert.alertId, marker);
      }
    });
  });

  // Remove markers that don't belong to the current filtered set
  mapMarkersMap.forEach((marker, alertId) => {
    if (!activeAlertIdsOnMap.has(alertId)) {
      mapInstance.removeLayer(marker);
      mapMarkersMap.delete(alertId);
    }
  });

  const pinCountText = document.getElementById('mapPinCountText');
  if (pinCountText) {
    const filterLabel = currentFilter === 'active' 
      ? 'Active' 
      : (currentFilter === 'acknowledged' ? 'Ack' : (currentFilter === 'resolved' ? 'Resolved' : 'Total'));
    pinCountText.textContent = `${validAlerts.length} ${filterLabel} Pins`;
  }

  // Only fit bounds when explicitly requested (e.g. filter change, recenter click, initial load)
  if (shouldFitBounds) {
    fitMapToPoints(latLngsToFit);
  }
}

// -------------------------------------------------------------
// 4. ALERT PARSING & REAL-TIME LISTENER
// -------------------------------------------------------------
function parseSosAlert(doc) {
  const data = doc.data() || {};
  let lat = 0.0;
  let lng = 0.0;

  if (data.location && typeof data.location === 'object') {
    lat = Number(data.location.lat) || 0.0;
    lng = Number(data.location.lng) || 0.0;
  } else {
    lat = Number(data.lat) || 0.0;
    lng = Number(data.lng) || 0.0;
  }

  return {
    alertId: doc.id,
    userId: data.userId || '',
    userName: data.userName || 'Unknown User',
    userPhone: data.userPhone || '',
    lat: lat,
    lng: lng,
    timestamp: Number(data.timestamp) || Date.now(),
    status: data.status || 'active',
    acknowledgedBy: data.acknowledgedBy || null,
    acknowledgedByName: data.acknowledgedByName || null,
    acknowledgedAt: data.acknowledgedAt || null,
    resolvedAt: data.resolvedAt || null,
    resolvedBy: data.resolvedBy || null,
    resolution: data.resolution || null,
    resolutionNote: data.resolutionNote || null
  };
}

function startAlertsListener() {
  if (activeUnsubscribe) {
    activeUnsubscribe();
    activeUnsubscribe = null;
  }

  // Stream recent SOS alerts with limit so filtering happens instantly in memory
  const query = db.collection('sos_alerts').orderBy('timestamp', 'desc').limit(150);

  activeUnsubscribe = query.onSnapshot(
    (snapshot) => {
      const fromCache = snapshot.metadata.fromCache;
      const offlineBanner = document.getElementById('offlineBanner');
      if (offlineBanner) {
        offlineBanner.classList.toggle('hidden', !fromCache);
      }

      const alerts = [];
      snapshot.forEach(doc => {
        alerts.push(parseSosAlert(doc));
      });

      // New SOS detection AFTER initial snapshot
      if (isInitialSnapshot) {
        snapshot.forEach(doc => seenAlertIds.add(doc.id));
        isInitialSnapshot = false;
        rawAlertsList = alerts;
        renderAlerts(true); // initial load fits bounds
      } else {
        snapshot.docChanges().forEach(change => {
          if (change.type === 'added') {
            const alert = parseSosAlert(change.doc);
            if (alert.status === 'active' && !seenAlertIds.has(alert.alertId)) {
              seenAlertIds.add(alert.alertId);
              onNewEmergencySos(alert);
            }
          }
        });
        rawAlertsList = alerts;
        renderAlerts(false); // updates list and markers without resetting user camera!
      }
    },
    (err) => {
      console.error("Firestore SOS listener error:", err);
      const offlineBanner = document.getElementById('offlineBanner');
      if (offlineBanner) {
        offlineBanner.classList.remove('hidden');
      }
    }
  );
}

function onNewEmergencySos(alert) {
  playEmergencyChime();

  // Highlight card and pan camera to new incoming threat
  if (mapInstance && (alert.lat !== 0 || alert.lng !== 0)) {
    mapInstance.flyTo([alert.lat, alert.lng], 16, { duration: 1.2 });
  }

  // Desktop notification if permitted
  if ('Notification' in window && Notification.permission === 'granted') {
    try {
      new Notification("EMERGENCY SOS ALERT TRIGGERED", {
        body: `${alert.userName} triggered an SOS! Immediate response required.`,
        icon: "/favicon.ico"
      });
    } catch (_) {}
  }
}

// -------------------------------------------------------------
// 5. RENDERING & UI
// -------------------------------------------------------------
function formatRelativeTime(ts) {
  if (!ts) return 'just now';
  const diffSec = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (diffSec < 60) return `${diffSec}s ago`;
  const diffMin = Math.floor(diffSec / 60);
  if (diffMin < 60) return `${diffMin} min ago`;
  const diffHours = Math.floor(diffMin / 60);
  if (diffHours < 24) return `${diffHours}h ago`;
  const diffDays = Math.floor(diffHours / 24);
  return `${diffDays} d ago`;
}

function getFilteredAlerts() {
  return rawAlertsList.filter(a => {
    // 1. Status Filter Tab
    if (currentFilter === 'active' && a.status !== 'active') return false;
    if (currentFilter === 'acknowledged' && a.status !== 'acknowledged') return false;
    if (currentFilter === 'resolved' && a.status !== 'resolved') return false;
    if (currentFilter === 'active_and_ack' && a.status !== 'active' && a.status !== 'acknowledged') return false;

    // 2. Search query filter
    if (!searchQuery) return true;
    const q = searchQuery.toLowerCase();
    return (
      a.userName.toLowerCase().includes(q) ||
      a.userPhone.toLowerCase().includes(q) ||
      a.alertId.toLowerCase().includes(q)
    );
  });
}

function renderAlerts(shouldFitBounds = false) {
  const container = document.getElementById('alertsContainer');
  if (!container) return;

  const filtered = getFilteredAlerts();

  // Sort: Active first, then newest timestamp
  filtered.sort((a, b) => {
    const aIsActive = a.status === 'active' ? 0 : 1;
    const bIsActive = b.status === 'active' ? 0 : 1;
    if (aIsActive !== bIsActive) return aIsActive - bIsActive;
    return b.timestamp - a.timestamp;
  });

  // Header metric stats
  const activeCount = rawAlertsList.filter(a => a.status === 'active').length;
  const ackCount = rawAlertsList.filter(a => a.status === 'acknowledged').length;
  const resolvedCount = rawAlertsList.filter(a => a.status === 'resolved').length;

  document.getElementById('statActiveCount').textContent = activeCount;
  document.getElementById('statAckCount').textContent = ackCount;
  document.getElementById('statResolvedCount').textContent = resolvedCount;

  const summary = document.getElementById('alertsSummaryText');
  if (summary) {
    summary.textContent = `Showing ${filtered.length} alerts (${activeCount} active, ${ackCount} ack)`;
  }

  // Update Map
  updateMapMarkers(filtered, shouldFitBounds);

  if (filtered.length === 0) {
    container.innerHTML = `
      <div class="h-64 flex flex-col items-center justify-center text-center p-6 text-safeher-textMuted">
        <div class="w-14 h-14 rounded-full bg-safeher-primaryLight flex items-center justify-center text-safeher-primary mb-3">
          <i data-lucide="shield-check" class="w-7 h-7"></i>
        </div>
        <p class="font-bold text-safeher-text text-sm">Security Room All Clear</p>
        <p class="text-xs text-safeher-textMuted max-w-xs mt-1">No emergency SOS alerts found for current filter.</p>
      </div>
    `;
    lucide.createIcons();
    return;
  }

  const now = Date.now();
  container.innerHTML = filtered.map(alert => {
    const isDelayed = alert.status === 'active' && (now - alert.timestamp > 120000);
    const timeFormatted = new Date(alert.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });
    const relativeTime = formatRelativeTime(alert.timestamp);

    let statusBadge = '';
    if (alert.status === 'active') {
      statusBadge = `<span class="bg-red-50 text-red-600 border border-red-200 px-2 py-0.5 rounded-lg text-[10px] font-extrabold flex items-center gap-1.5"><span class="w-1.5 h-1.5 rounded-full bg-red-500 animate-ping"></span>ACTIVE</span>`;
    } else if (alert.status === 'acknowledged') {
      statusBadge = `<span class="bg-amber-50 text-amber-700 border border-amber-200 px-2 py-0.5 rounded-lg text-[10px] font-extrabold">ACKNOWLEDGED</span>`;
    } else {
      statusBadge = `<span class="bg-emerald-50 text-emerald-700 border border-emerald-200 px-2 py-0.5 rounded-lg text-[10px] font-extrabold">RESOLVED</span>`;
    }

    return `
      <div id="alertCard_${alert.alertId}" onclick="focusAlertOnMap('${alert.alertId}')"
        class="alert-card cursor-pointer bg-white hover:bg-safeher-surfaceVar/50 border rounded-2xl p-4 transition-all duration-200 relative shadow-sm hover:shadow-md ${
          isDelayed 
            ? 'active-sos-card bg-red-50/40 border-red-500' 
            : (alert.status === 'active' ? 'border-safeher-primary/50' : 'border-safeher-outline/70')
        }">
        
        ${isDelayed ? `
          <div class="mb-2 px-2 py-0.5 bg-red-600 text-white font-bold rounded-lg text-[10px] inline-flex items-center gap-1 uppercase tracking-wider">
            <i data-lucide="alert-triangle" class="w-3 h-3"></i>
            <span>Delayed Response (&gt; 2 min unacknowledged)</span>
          </div>
        ` : ''}

        <div class="flex items-start justify-between gap-2">
          <div class="flex items-center gap-2.5">
            <div class="w-8 h-8 rounded-xl flex items-center justify-center ${
              alert.status === 'active' ? 'bg-red-100 text-red-600' : (alert.status === 'acknowledged' ? 'bg-amber-100 text-amber-700' : 'bg-emerald-100 text-emerald-700')
            }">
              <i data-lucide="${alert.status === 'resolved' ? 'check' : 'alert-circle'}" class="w-4 h-4"></i>
            </div>
            <div>
              <h3 class="font-extrabold text-sm text-safeher-text">${alert.userName}</h3>
              <p class="text-[11px] text-safeher-textMuted font-mono">${alert.alertId}</p>
            </div>
          </div>
          ${statusBadge}
        </div>

        <div class="mt-3 space-y-1 text-xs text-safeher-text">
          <div class="flex items-center justify-between">
            <span class="text-safeher-textMuted font-medium">Phone:</span>
            <span class="font-bold text-safeher-primary">${alert.userPhone || 'Not provided'}</span>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-safeher-textMuted font-medium">Triggered:</span>
            <span class="alert-card-time ${isDelayed ? 'text-red-600 font-extrabold' : 'text-safeher-text'}" data-timestamp="${alert.timestamp}">${relativeTime} (${timeFormatted})</span>
          </div>
          <div class="flex items-center justify-between">
            <span class="text-safeher-textMuted font-medium">Location:</span>
            <span class="font-mono text-[11px] text-safeher-textMuted font-medium">Lat ${alert.lat.toFixed(4)}, Lng ${alert.lng.toFixed(4)}</span>
          </div>
          ${alert.resolution ? `
            <div class="pt-1.5 mt-1 border-t border-safeher-outline/40 text-[11px] text-emerald-700 truncate">
              <strong>Resolution:</strong> ${alert.resolution}
            </div>
          ` : ''}
        </div>

        <!-- Quick Card Actions -->
        <div class="mt-3.5 pt-2.5 border-t border-safeher-outline/40 flex items-center justify-between gap-2" onclick="event.stopPropagation()">
          <button onclick="openDetailModalById('${alert.alertId}')"
            class="px-2.5 py-1 text-safeher-secondary hover:text-safeher-primary text-xs font-bold transition flex items-center gap-1 rounded-lg hover:bg-safeher-surfaceVar">
            <i data-lucide="info" class="w-3.5 h-3.5"></i>
            <span>Details</span>
          </button>

          <div class="flex items-center gap-2">
            ${alert.status === 'active' ? `
              <button onclick="acknowledgeAlert('${alert.alertId}')"
                class="px-3 py-1.5 bg-white hover:bg-safeher-surfaceVar text-safeher-secondary border border-safeher-outline rounded-xl text-xs font-bold flex items-center gap-1 transition shadow-xs">
                <i data-lucide="check" class="w-3.5 h-3.5 text-safeher-primary"></i>
                <span>Acknowledge</span>
              </button>
            ` : ''}
            ${alert.status !== 'resolved' ? `
              <button onclick="openResolveModal('${alert.alertId}')"
                class="px-3.5 py-1.5 bg-safeher-primary hover:bg-safeher-primaryHover active:scale-95 text-white rounded-xl text-xs font-bold flex items-center gap-1 transition shadow-md shadow-safeher-primary/20">
                <i data-lucide="check-circle" class="w-3.5 h-3.5"></i>
                <span>Resolve</span>
              </button>
            ` : ''}
          </div>
        </div>

      </div>
    `;
  }).join('');

  lucide.createIcons();
}

function focusAlertOnMap(alertId) {
  const alert = rawAlertsList.find(a => a.alertId === alertId);
  if (!alert) return;

  // Highlight card visually
  document.querySelectorAll('.alert-card').forEach(c => c.classList.remove('ring-2', 'ring-safeher-primary'));
  const card = document.getElementById(`alertCard_${alertId}`);
  if (card) card.classList.add('ring-2', 'ring-safeher-primary');

  // Navigate map to pin and open its popup
  if (mapInstance && (alert.lat !== 0 || alert.lng !== 0)) {
    mapInstance.flyTo([alert.lat, alert.lng], 16, { duration: 0.8 });
    const marker = mapMarkersMap.get(alertId);
    if (marker) {
      setTimeout(() => marker.openPopup(), 400);
    }
  }
}

function highlightAlertInFeed(alertId) {
  document.querySelectorAll('.alert-card').forEach(c => c.classList.remove('ring-2', 'ring-safeher-primary'));
  const card = document.getElementById(`alertCard_${alertId}`);
  if (card) {
    card.classList.add('ring-2', 'ring-safeher-primary');
    card.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }
}

function openDetailModalById(alertId) {
  if (mapInstance) {
    mapInstance.closePopup();
  }
  const alert = rawAlertsList.find(a => a.alertId === alertId);
  if (alert) {
    openDetailModal(alert);
  }
}

// -------------------------------------------------------------
// 6. ALERT ACTIONS (Acknowledge & Resolve)
// -------------------------------------------------------------
async function acknowledgeAlert(alertId) {
  if (!currentAdminUser || !alertId) return;

  try {
    await db.collection('sos_alerts').doc(alertId).update({
      status: 'acknowledged',
      acknowledgedBy: currentAdminUser.uid,
      acknowledgedByName: currentAdminDoc ? currentAdminDoc.name : 'Security Room Admin',
      acknowledgedAt: Date.now()
    });
  } catch (err) {
    alert(`Failed to acknowledge alert: ${err.message}`);
  }
}

function openResolveModal(alertId) {
  const modal = document.getElementById('resolveModal');
  document.getElementById('resolveAlertId').value = alertId;
  document.getElementById('resolveNotes').value = "Patrol dispatched - user confirmed safe and secure.";
  modal.classList.remove('hidden');
  lucide.createIcons();
}

function closeResolveModal() {
  document.getElementById('resolveModal').classList.add('hidden');
}

document.getElementById('resolveForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const alertId = document.getElementById('resolveAlertId').value;
  const notes = document.getElementById('resolveNotes').value.trim();

  if (!alertId) return;

  try {
    await db.collection('sos_alerts').doc(alertId).update({
      status: 'resolved',
      resolvedAt: Date.now(),
      resolvedBy: currentAdminUser ? currentAdminUser.uid : null,
      resolution: 'resolved',
      resolutionNote: notes || 'Resolved by security team'
    });
    closeResolveModal();
    closeDetailModal();
  } catch (err) {
    alert(`Failed to resolve incident: ${err.message}`);
  }
});

// -------------------------------------------------------------
// 7. INCIDENT DOSSIER / DETAIL MODAL
// -------------------------------------------------------------
function openDetailModal(alert) {
  if (!alert) return;
  selectedAlertForDetail = alert;

  const modal = document.getElementById('detailModal');
  if (!modal) return;

  // 1. Immediately show modal and close any open map popups
  modal.classList.remove('hidden');
  if (mapInstance) {
    mapInstance.closePopup();
  }

  // 2. Synchronous fields population
  document.getElementById('detailAlertId').textContent = `ID: ${alert.alertId}`;
  document.getElementById('detailUserName').textContent = alert.userName || 'Unknown User';
  document.getElementById('detailUserPhone').textContent = alert.userPhone || 'Not provided';
  const phoneCallBtn = document.getElementById('detailPhoneCallBtn');
  if (phoneCallBtn) {
    phoneCallBtn.href = alert.userPhone ? `tel:${alert.userPhone}` : '#';
  }

  const triggerDate = new Date(alert.timestamp);
  document.getElementById('detailTriggeredTime').textContent = triggerDate.toLocaleString();
  document.getElementById('detailRelativeTime').textContent = formatRelativeTime(alert.timestamp);

  const coordsText = `${(alert.lat || 0).toFixed(5)}, ${(alert.lng || 0).toFixed(5)}`;
  document.getElementById('detailCoords').textContent = coordsText;
  document.getElementById('detailGoogleMapsLink').href = `https://www.google.com/maps/search/?api=1&query=${alert.lat},${alert.lng}`;
  document.getElementById('detailDirectionsLink').href = `https://www.google.com/maps/dir/?api=1&destination=${alert.lat},${alert.lng}`;

  // Response time calculation
  const respEl = document.getElementById('detailResponseTime');
  if (respEl) {
    if (alert.acknowledgedAt && alert.acknowledgedAt > alert.timestamp) {
      const diffSec = Math.round((alert.acknowledgedAt - alert.timestamp) / 1000);
      const m = Math.floor(diffSec / 60);
      const s = diffSec % 60;
      const timeStr = m > 0 ? `${m}m ${s}s` : `${s}s`;
      respEl.textContent = `⚡ Response time: ${timeStr}`;
      respEl.classList.remove('hidden');
    } else {
      respEl.classList.add('hidden');
    }
  }

  // Status Badge
  const badgeContainer = document.getElementById('detailStatusBadge');
  if (alert.status === 'active') {
    badgeContainer.innerHTML = `<span class="px-2.5 py-0.5 rounded-lg text-xs font-bold bg-red-100 text-red-600 border border-red-200">ACTIVE</span>`;
  } else if (alert.status === 'acknowledged') {
    badgeContainer.innerHTML = `<span class="px-2.5 py-0.5 rounded-lg text-xs font-bold bg-amber-100 text-amber-700 border border-amber-200">ACKNOWLEDGED</span>`;
  } else {
    badgeContainer.innerHTML = `<span class="px-2.5 py-0.5 rounded-lg text-xs font-bold bg-emerald-100 text-emerald-700 border border-emerald-200">RESOLVED</span>`;
  }

  // Ack Section
  const ackSec = document.getElementById('detailAckSection');
  if (alert.status === 'acknowledged' || alert.status === 'resolved') {
    ackSec.classList.remove('hidden');
    let ackName = alert.acknowledgedByName || alert.acknowledgedBy || 'Security Room Admin';
    document.getElementById('detailAckInfo').textContent = ackName;
    const ackTime = alert.acknowledgedAt ? new Date(alert.acknowledgedAt).toLocaleString() : 'N/A';
    const ackRow = document.getElementById('detailAckTimeRow');
    if (ackRow) ackRow.textContent = `Acknowledged at: ${ackTime}`;

    if (alert.acknowledgedBy && !alert.acknowledgedByName) {
      db.collection('users').doc(alert.acknowledgedBy).get().then(doc => {
        if (doc.exists && doc.data().name) {
          const el = document.getElementById('detailAckInfo');
          if (el) el.textContent = `${doc.data().name} (${alert.acknowledgedBy.slice(0, 6)}...)`;
        }
      }).catch(() => {});
    }
  } else {
    ackSec.classList.add('hidden');
  }

  // Resolved Section
  const resSec = document.getElementById('detailResolvedSection');
  if (alert.status === 'resolved') {
    resSec.classList.remove('hidden');
    document.getElementById('detailResolvedTime').textContent = alert.resolvedAt ? new Date(alert.resolvedAt).toLocaleString() : 'N/A';
    document.getElementById('detailResolutionNotes').textContent = alert.resolutionNote || alert.resolution || 'Resolved by user/security team';

    // Who resolved?
    const resolvedByUid = alert.resolvedBy || alert.userId;
    let resolvedByLabel = (resolvedByUid === alert.userId) ? `${alert.userName} (User marked safe)` : (alert.resolvedBy || 'Security Room Admin');
    const resByInfo = document.getElementById('detailResolvedByInfo');
    if (resByInfo) resByInfo.textContent = resolvedByLabel;

    if (alert.resolvedBy && alert.resolvedBy !== alert.userId && resByInfo) {
      db.collection('users').doc(alert.resolvedBy).get().then(doc => {
        if (doc.exists && doc.data().name) {
          resByInfo.textContent = `${doc.data().name} (Security Room Admin)`;
        }
      }).catch(() => {});
    }
  } else {
    resSec.classList.add('hidden');
  }

  // Action Buttons
  const actionsContainer = document.getElementById('detailActions');
  if (alert.status === 'active') {
    actionsContainer.innerHTML = `
      <button onclick="acknowledgeAlert('${alert.alertId}'); closeDetailModal();" class="px-4 py-2 bg-white hover:bg-safeher-surfaceVar text-safeher-secondary border border-safeher-outline font-bold rounded-xl text-xs transition shadow-xs">
        Acknowledge
      </button>
      <button onclick="openResolveModal('${alert.alertId}')" class="px-4 py-2 bg-safeher-primary hover:bg-safeher-primaryHover text-white font-bold rounded-xl text-xs transition shadow-md shadow-safeher-primary/20">
        Resolve Alert
      </button>
    `;
  } else if (alert.status === 'acknowledged') {
    actionsContainer.innerHTML = `
      <button onclick="openResolveModal('${alert.alertId}')" class="px-4 py-2 bg-safeher-primary hover:bg-safeher-primaryHover text-white font-bold rounded-xl text-xs transition shadow-md shadow-safeher-primary/20">
        Resolve Alert
      </button>
    `;
  } else {
    actionsContainer.innerHTML = `
      <button onclick="closeDetailModal()" class="px-4 py-2 bg-safeher-surfaceVar hover:bg-safeher-primaryLight text-safeher-secondary font-bold rounded-xl text-xs transition">
        Close
      </button>
    `;
  }

  // 3. Emergency Contacts Asynchronous Fetch
  const contactsContainer = document.getElementById('detailEmergencyContactsList');
  const countEl = document.getElementById('detailContactsCount');
  if (contactsContainer) {
    contactsContainer.innerHTML = `
      <div class="py-2 text-[11px] text-slate-500 italic flex items-center gap-2">
        <svg class="animate-spin w-3.5 h-3.5 text-safeher-primary" viewBox="0 0 24 24" fill="none" stroke="currentColor">
          <circle cx="12" cy="12" r="10" stroke-width="4" class="opacity-25"></circle>
          <path fill="currentColor" d="M4 12a8 8 0 018-8v8H4z" class="opacity-75"></path>
        </svg>
        <span>Loading emergency contacts...</span>
      </div>
    `;
    if (countEl) countEl.textContent = 'Fetching...';

    if (alert.userId) {
      db.collection('users').doc(alert.userId).collection('emergency_contacts').get().then(snap => {
        if (!selectedAlertForDetail || selectedAlertForDetail.alertId !== alert.alertId) return;

        if (!snap.empty) {
          if (countEl) countEl.textContent = `${snap.size} registered`;
          contactsContainer.innerHTML = snap.docs.map(doc => {
            const c = doc.data();
            const phone = c.phone || '';
            return `
              <div class="flex items-center justify-between p-2 rounded-xl bg-white border border-safeher-outline/50 shadow-xs">
                <div>
                  <strong class="text-xs text-slate-900 block">${c.name || 'Emergency Contact'}</strong>
                  <span class="text-[10px] text-slate-500">${c.relation || 'Contact'} &bull; ${phone}</span>
                </div>
                ${phone ? `
                  <a href="tel:${phone}" class="p-1.5 rounded-lg bg-safeher-primaryLight text-safeher-primary hover:bg-safeher-primary hover:text-white transition" title="Call ${c.name || 'Contact'}">
                    <svg class="w-3.5 h-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
                      <path d="M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z"/>
                    </svg>
                  </a>
                ` : ''}
              </div>
            `;
          }).join('');
        } else {
          if (countEl) countEl.textContent = '0 registered';
          contactsContainer.innerHTML = '<p class="text-[11px] text-slate-400 italic">No emergency contacts registered by this user.</p>';
        }
      }).catch(err => {
        console.warn("Could not fetch emergency contacts:", err);
        if (countEl) countEl.textContent = 'None found';
        contactsContainer.innerHTML = '<p class="text-[11px] text-slate-400 italic">No registered contacts accessible.</p>';
      });
    } else {
      if (countEl) countEl.textContent = 'None';
      contactsContainer.innerHTML = '<p class="text-[11px] text-slate-400 italic">User identifier not attached.</p>';
    }
  }

  lucide.createIcons();
}

function closeDetailModal() {
  const modal = document.getElementById('detailModal');
  if (modal) modal.classList.add('hidden');
  selectedAlertForDetail = null;
}

window.openDetailModalById = openDetailModalById;
window.openDetailModal = openDetailModal;
window.closeDetailModal = closeDetailModal;
window.openResolveModal = openResolveModal;
window.closeResolveModal = closeResolveModal;
window.acknowledgeAlert = acknowledgeAlert;
window.focusAlertOnMap = focusAlertOnMap;

window.copyDetailCoords = function() {
  if (selectedAlertForDetail) {
    const text = `${selectedAlertForDetail.lat},${selectedAlertForDetail.lng}`;
    navigator.clipboard.writeText(text).then(() => {
      alert(`Coordinates copied to clipboard: ${text}`);
    });
  }
};

// -------------------------------------------------------------
// 8. AUTHENTICATION & ROLE AUTHORIZATION
// -------------------------------------------------------------
auth.onAuthStateChanged(async (user) => {
  if (user) {
    try {
      const userDoc = await db.collection('users').doc(user.uid).get();
      if (userDoc.exists && userDoc.data().role === 'security_room_admin') {
        currentAdminUser = user;
        currentAdminDoc = userDoc.data();

        document.getElementById('adminName').textContent = currentAdminDoc.name || 'Admin';
        document.getElementById('adminAvatar').textContent = (currentAdminDoc.name || 'A')[0].toUpperCase();
        document.getElementById('loginOverlay').classList.add('hidden');

        initMap();
        startAlertsListener();
      } else {
        await auth.signOut();
        showLoginError("Access Denied: Your account does not have security_room_admin privileges.");
        document.getElementById('loginOverlay').classList.remove('hidden');
      }
    } catch (err) {
      console.error("Auth verification error:", err);
      showLoginError(`Authentication failed: ${err.message}`);
      document.getElementById('loginOverlay').classList.remove('hidden');
    }
  } else {
    currentAdminUser = null;
    currentAdminDoc = null;
    if (activeUnsubscribe) activeUnsubscribe();
    document.getElementById('loginOverlay').classList.remove('hidden');
  }
});

function showLoginError(msg) {
  const errBox = document.getElementById('loginError');

  const isAndroidKeyError = (
    msg.includes('requests-from-this-android-client-application') ||
    msg.includes('auth/requests-from-this-android-client') ||
    msg.includes('-are-blocked') ||
    (msg.toLowerCase().includes('android') && msg.toLowerCase().includes('blocked'))
  );

  if (isAndroidKeyError) {
    errBox.innerHTML = `
      <div class="space-y-2">
        <div class="font-bold text-red-700 flex items-center gap-1.5">
          <svg class="w-4 h-4 text-red-600 inline" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2"
              d="M12 9v2m0 4h.01m-6.938 4h13.856c1.54 0 2.502-1.667 1.732-3L13.732 4c-.77-1.333-2.694-1.333-3.464 0L3.34 16c-.77 1.333.192 3 1.732 3z"/>
          </svg>
          API Key Restricted to Android Only
        </div>
        <p class="text-[11px] text-red-600 leading-relaxed">
          The key in <code>google-services.json</code> blocks web login. Use either fix:
        </p>

        <div class="p-2 bg-white rounded-lg border border-red-200 text-[11px] text-slate-700 space-y-1">
          <p><strong>Fix A &mdash; Unrestrict the API key (30 sec):</strong></p>
          <ol class="list-decimal pl-4 space-y-0.5 text-[10px]">
            <li>Open <a href="https://console.cloud.google.com/apis/credentials?project=safeher-e0120"
              target="_blank" class="text-blue-600 underline font-semibold">Google Cloud Credentials &nearr;</a></li>
            <li>Click API key ending in <code>...3QE</code>.</li>
            <li>Under <strong>Application restrictions</strong> &rarr; choose <strong>None</strong>.</li>
            <li>Click <strong>Save</strong>, wait ~30 s, then log in again.</li>
          </ol>
        </div>

        <div class="p-2 bg-white rounded-lg border border-slate-200 text-[11px] text-slate-700 space-y-1">
          <p><strong>Fix B &mdash; Add a Web App in Firebase:</strong></p>
          <ol class="list-decimal pl-4 space-y-0.5 text-[10px]">
            <li>Open <a href="https://console.firebase.google.com/project/safeher-e0120/settings/general"
              target="_blank" class="text-blue-600 underline font-semibold">Firebase Project Settings &nearr;</a></li>
            <li>Scroll to <strong>Your apps</strong> &rarr; click <strong>&lt;/&gt; Add app</strong>.</li>
            <li>Register a Web app &rarr; copy the new <code>apiKey</code>.</li>
            <li>Paste it in the box below, click <strong>Save &amp; Reload</strong>.</li>
          </ol>
        </div>

        <div class="pt-1 space-y-1.5">
          <p class="text-[10px] font-bold text-safeher-secondary">Paste Web API Key to continue now:</p>
          <input id="customApiKeyInput" type="text" placeholder="AIzaSy..."
            class="w-full text-xs p-1.5 border border-slate-300 rounded bg-white text-slate-800">
          <button type="button" onclick="saveCustomApiKey()"
            class="w-full text-xs bg-safeher-primary text-white font-bold py-1.5 rounded">
            Save &amp; Reload
          </button>
        </div>
      </div>
    `;
  } else {
    errBox.innerHTML = '<span class="font-semibold">Login failed:</span> ' + msg;
  }
  errBox.classList.remove('hidden');
}

window.saveCustomApiKey = function() {
  const input = document.getElementById('customApiKeyInput');
  if (input && input.value.trim()) {
    localStorage.setItem('safeher_web_api_key', input.value.trim());
    window.location.reload();
  }
};

document.getElementById('loginForm').addEventListener('submit', async (e) => {
  e.preventDefault();
  const identifier = document.getElementById('loginIdentifier').value.trim();
  const password = document.getElementById('loginPassword').value;
  const loginBtn = document.getElementById('loginBtn');

  if (!identifier || !password) return;

  loginBtn.disabled = true;
  loginBtn.innerHTML = `<span>Authenticating...</span>`;

  try {
    const candidates = [];
    if (identifier.includes('@')) {
      candidates.push(identifier);
    } else {
      const digits = identifier.replace(/\D/g, '');
      if (digits.length === 10) {
        // SafeHer Android convention: PhoneUtils.normalizeIndian prepends +91 -> user_91XXXXXXXXXX@safeher.app
        candidates.push(`user_91${digits}@safeher.app`);
        candidates.push(`user_${digits}@safeher.app`);
      } else if (digits.length === 12 && digits.startsWith('91')) {
        candidates.push(`user_${digits}@safeher.app`);
        candidates.push(`user_${digits.slice(2)}@safeher.app`);
      } else if (digits.length > 0) {
        candidates.push(`user_${digits}@safeher.app`);
        candidates.push(`user_91${digits}@safeher.app`);
      }
    }

    let authSuccess = false;
    let lastError = null;

    for (const email of candidates) {
      try {
        await auth.signInWithEmailAndPassword(email, password);
        authSuccess = true;
        break;
      } catch (err) {
        lastError = err;
        if (err.code !== 'auth/invalid-credential' && err.code !== 'auth/user-not-found' && err.code !== 'auth/wrong-password') {
          throw err;
        }
      }
    }

    if (!authSuccess && lastError) {
      const attemptedList = candidates.join(' and ');
      showLoginError(`Credential error for ${attemptedList}: ${lastError.message}`);
    }
  } catch (err) {
    showLoginError(`Login failed: ${err.message}`);
  } finally {
    loginBtn.disabled = false;
    loginBtn.innerHTML = `<span>Sign In to Control Center</span><i data-lucide="arrow-right" class="w-4 h-4"></i>`;
    lucide.createIcons();
  }
});

document.getElementById('signOutBtn').addEventListener('click', async () => {
  if (confirm("Sign out of SafeHer Security Room?")) {
    await auth.signOut();
  }
});

// -------------------------------------------------------------
// 9. CONTROLS, CLOCK, AND LIVE TICKERS
// -------------------------------------------------------------

// Live UTC & IST Clock
function updateClock() {
  const now = new Date();
  const istStr = now.toLocaleTimeString('en-IN', { timeZone: 'Asia/Kolkata', hour12: true });
  const clockEl = document.getElementById('liveClock');
  if (clockEl) clockEl.textContent = `${now.toDateString()} · ${istStr} (IST)`;
}
setInterval(updateClock, 1000);
updateClock();

// Lightweight relative time ticker: updates text strings ONLY, zero camera reset
setInterval(() => {
  document.querySelectorAll('.alert-card-time').forEach(el => {
    const ts = Number(el.getAttribute('data-timestamp'));
    if (ts) el.textContent = formatRelativeTime(ts);
  });
}, 15000);

// Audio Mute Toggle
document.getElementById('toggleAudioBtn').addEventListener('click', () => {
  isAudioMuted = !isAudioMuted;
  const icon = document.getElementById('audioIcon');
  if (isAudioMuted) {
    icon.setAttribute('data-lucide', 'volume-x');
    icon.classList.remove('text-safeher-primary');
    icon.classList.add('text-slate-400');
  } else {
    icon.setAttribute('data-lucide', 'volume-2');
    icon.classList.remove('text-slate-400');
    icon.classList.add('text-safeher-primary');
    playEmergencyChime();
  }
  lucide.createIcons();
});

// Browser Notifications Permission Request
document.getElementById('enableNotifBtn').addEventListener('click', () => {
  if ('Notification' in window) {
    Notification.requestPermission().then(permission => {
      if (permission === 'granted') {
        alert("Desktop browser notifications enabled for emergency alerts!");
      }
    });
  }
});

// Filter Chips click handlers: instant in-memory filter + auto-fit camera
document.querySelectorAll('.filter-chip').forEach(button => {
  button.addEventListener('click', () => {
    document.querySelectorAll('.filter-chip').forEach(b => {
      b.classList.remove('bg-safeher-primary', 'text-white', 'shadow-sm', 'shadow-safeher-primary/20', 'font-bold');
      b.classList.add('bg-white', 'text-safeher-text', 'border', 'border-safeher-outline/70', 'font-medium');
    });

    button.classList.remove('bg-white', 'text-safeher-text', 'border', 'border-safeher-outline/70', 'font-medium');
    button.classList.add('bg-safeher-primary', 'text-white', 'shadow-sm', 'shadow-safeher-primary/20', 'font-bold');

    currentFilter = button.getAttribute('data-filter');
    renderAlerts(true); // Filters list & markers, and auto-fits camera to the matching pins!
  });
});

// Search input handler with debounce
let searchDebounceTimer = null;
document.getElementById('searchInput').addEventListener('input', (e) => {
  clearTimeout(searchDebounceTimer);
  searchDebounceTimer = setTimeout(() => {
    searchQuery = e.target.value.trim();
    renderAlerts(false);
  }, 120);
});

// Map Recenter & Chennai Buttons
document.getElementById('recenterBtn').addEventListener('click', () => {
  const filtered = getFilteredAlerts();
  const valid = filtered.filter(a => a.lat !== 0 || a.lng !== 0).map(a => [a.lat, a.lng]);
  fitMapToPoints(valid);
});

document.getElementById('focusChennaiBtn').addEventListener('click', () => {
  if (mapInstance) {
    mapInstance.flyTo(CHENNAI_COORDS, 13, { duration: 1 });
  }
});

// Close modals on Escape key
window.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    closeDetailModal();
    closeResolveModal();
  }
});

// Initialize icons on load
lucide.createIcons();
