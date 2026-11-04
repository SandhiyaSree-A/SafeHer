#!/usr/bin/env python3
"""
scripts/create_test_sos.py

Injects sample SOS alerts into Firestore to test the SafeHer Security Room admin dashboard.
Usage:
    python scripts/create_test_sos.py
    python scripts/create_test_sos.py --name "Ananya Sharma" --status active
    python scripts/create_test_sos.py --delayed       # alert older than 2 min (tests warning color)
    python scripts/create_test_sos.py --colocated     # 2 alerts with identical coordinates (tests map pin offset)
"""

import argparse
import sys
import os
import time
import uuid

try:
    import firebase_admin
    from firebase_admin import credentials, firestore
except ImportError:
    print("Error: firebase_admin is not installed. Run 'pip install firebase-admin' first.")
    sys.exit(1)


def init_firebase(creds_path: str = None):
    if firebase_admin._apps:
        return firestore.client()

    if creds_path and os.path.exists(creds_path):
        cred = credentials.Certificate(creds_path)
        firebase_admin.initialize_app(cred)
    elif os.environ.get("GOOGLE_APPLICATION_CREDENTIALS") and os.path.exists(os.environ["GOOGLE_APPLICATION_CREDENTIALS"]):
        cred = credentials.Certificate(os.environ["GOOGLE_APPLICATION_CREDENTIALS"])
        firebase_admin.initialize_app(cred)
    elif os.path.exists("serviceAccountKey.json"):
        cred = credentials.Certificate("serviceAccountKey.json")
        firebase_admin.initialize_app(cred)
    else:
        try:
            cred = credentials.ApplicationDefault()
            firebase_admin.initialize_app(cred)
        except Exception:
            firebase_admin.initialize_app()

    return firestore.client()


def create_alert(db, user_name, user_phone, lat, lng, status="active", timestamp_ms=None):
    alert_id = f"test_sos_{uuid.uuid4().hex[:8]}"
    if timestamp_ms is None:
        timestamp_ms = int(time.time() * 1000)

    alert_data = {
        "alertId": alert_id,
        "userId": f"test_user_{uuid.uuid4().hex[:6]}",
        "userName": user_name,
        "userPhone": user_phone,
        "location": {
            "lat": lat,
            "lng": lng
        },
        "lat": lat,
        "lng": lng,
        "timestamp": timestamp_ms,
        "status": status,
        "acknowledgedBy": None,
        "acknowledgedAt": None,
        "resolvedAt": None
    }

    db.collection("sos_alerts").document(alert_id).set(alert_data)
    print(f"Created SOS Alert [{alert_id}] for {user_name} ({status}) at ({lat}, {lng})")
    return alert_id


def main():
    parser = argparse.ArgumentParser(description="Create mock SOS alerts for testing")
    parser.add_argument("--name", default="Priya Ramesh", help="User name")
    parser.add_argument("--phone", default="+919876543210", help="User phone")
    parser.add_argument("--status", default="active", choices=["active", "acknowledged", "resolved"], help="Alert status")
    parser.add_argument("--lat", type=float, default=13.0827, help="Latitude (default: Chennai Central)")
    parser.add_argument("--lng", type=float, default=80.2707, help="Longitude (default: Chennai Central)")
    parser.add_argument("--delayed", action="store_true", help="Set timestamp to 5 minutes ago to test > 2 min unacknowledged warning")
    parser.add_argument("--colocated", action="store_true", help="Create 2 alerts at the exact same coordinates to test pin offset")
    parser.add_argument("--credentials", "-c", dest="creds_path", default=None, help="Path to serviceAccountKey.json")
    args = parser.parse_args()

    db = init_firebase(args.creds_path)

    now_ms = int(time.time() * 1000)
    ts = now_ms - (5 * 60 * 1000) if args.delayed else now_ms

    if args.colocated:
        create_alert(db, f"{args.name} (Pin 1)", args.phone, args.lat, args.lng, status="active", timestamp_ms=ts)
        create_alert(db, f"Sneha Nair (Pin 2 - Same Coords)", "+919123456789", args.lat, args.lng, status="active", timestamp_ms=ts)
    else:
        create_alert(db, args.name, args.phone, args.lat, args.lng, status=args.status, timestamp_ms=ts)


if __name__ == "__main__":
    main()

