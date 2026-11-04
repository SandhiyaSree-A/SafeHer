# SafeHer Security Operations Center (Web Admin Dashboard) 🛡️

A dedicated, real-time web-based control center for security personnel to monitor, triage, and resolve emergency SOS alerts from SafeHer users.

---

## Features

- **Live Real-Time SOS Alerts:** Direct WebSocket/listener connection to Firestore (`sos_alerts`). No page refresh required.
- **Audio Dispatch Chime & Browser Notifications:** Double-tone synthesizer alarm (Web Audio API) and system desktop notifications whenever a new active SOS alert arrives.
- **Interactive Security Operations Map (Leaflet.js):**
  - Dark-mode CartoDB map theme designed for operational control rooms.
  - Color-coded pins: 🔴 **Active** (pulsing radar effect), 🟠 **Acknowledged**, 🟢 **Resolved**.
  - Automatic circular coordinate offsetting for co-located or overlapping incidents.
  - Auto-fit bounds, manual zoom, and one-click Chennai Central snap.
- **Urgent Response Highlighting:** Active alerts older than 2 minutes unacknowledged turn into pulsing red emergency alert cards with warning badges.
- **Incident Dossier Modal:** Complete victim details, contact phone with direct dial action (`tel:`), GPS coordinates with instant link to Google Maps, and full audit trail (acknowledged by, resolved by, resolution notes).
- **Incident Resolution Workflow:** Capture official resolution notes and mark incidents as resolved in Firestore.
- **Filter Chips & Live Search:**
  - Filters: `Active & Ack` (Default), `Active`, `Ack`, `Resolved` (limit 50), and `All`.
  - Search by user name, phone number, or alert ID.
  - Unacknowledged alerts always sorted first, followed by newest timestamp.
- **Role-Based Security Guard:** Only users with `role: "security_room_admin"` in Firestore can log in. Non-admins are immediately denied access.
- **Offline Resilience:** Shows an *"Offline Mode - Displaying cached data"* banner if network drops.

---

## How to Run

### Method 1: Standalone Runner (Recommended)
Run the built-in launcher from the repository root:

```bash
python scripts/run_web_admin.py
```

This starts a local HTTP server on port `3000` and automatically opens the dashboard in your default web browser (`http://localhost:3000`).

To specify a custom port:
```bash
python scripts/run_web_admin.py --port 8080
```

---

### Method 2: Via Lighting Backend (FastAPI)
The dashboard is also mounted directly into the FastAPI backend at `/admin`:

```bash
cd lighting_backend
uvicorn app.main:app --reload --port 8000
```
Open **`http://localhost:8000/admin`** in your browser.

---

### Method 3: Deploy to Firebase Hosting
Because the dashboard is built with pure client-side web technologies and connects directly to Firebase, you can deploy it to Firebase Hosting in seconds:

```bash
firebase deploy --only hosting
```

---

## Logging In

1. Make sure your account has been promoted to `security_room_admin`:
   ```bash
   python scripts/set_admin_role.py <USER_UID>
   ```
2. Enter your **Email** or **10-digit Phone Number** and password.
3. Once authenticated, you will be in the live Security Room dashboard.

---

## Testing Real-Time Alerts

Trigger test incidents using the included CLI test script while the dashboard is open:

```bash
# 1. Normal active alert (hear the chime, see the red pin & card)
python scripts/create_test_sos.py --name "Priya Ramesh"

# 2. Delayed alert (tests > 2 min unacknowledged red warning card)
python scripts/create_test_sos.py --name "Urgent Alert" --delayed

# 3. Co-located pins (tests circular coordinate offset on map)
python scripts/create_test_sos.py --colocated
```

