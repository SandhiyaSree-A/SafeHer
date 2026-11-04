#!/usr/bin/env python3
"""
scripts/migrate_all_history_to_supabase.py

Pulls real historical records from Android emulator's SQLite DB (safeher_offline.db)
and inserts them directly into Supabase PostgreSQL tables:
- safest_routes
- route_feedback
- saved_offline_routes
- sos_events
"""

import os
import sys
import json
import subprocess
from datetime import datetime, timezone
from dotenv import load_dotenv
import psycopg

# 1. Load DATABASE_URL
env_file = os.path.join(os.path.dirname(__file__), "..", "lighting_backend", ".env")
load_dotenv(env_file)
db_url = os.environ.get("DATABASE_URL")

if not db_url:
    print("Error: DATABASE_URL not found in lighting_backend/.env")
    sys.exit(1)

ADB = r"C:\Users\sandh\AppData\Local\Android\Sdk\platform-tools\adb.exe"

def run_adb_query(table):
    cmd = [ADB, "shell", f"run-as com.safeher.app sqlite3 -json databases/safeher_offline.db 'SELECT * FROM {table};'"]
    res = subprocess.run(cmd, capture_output=True, text=True, encoding="utf-8")
    if res.returncode != 0:
        print(f"ADB query failed for {table}: {res.stderr}")
        return []
    try:
        return json.loads(res.stdout) if res.stdout.strip() else []
    except Exception as e:
        print(f"JSON parse error for {table}: {e}")
        return []

print("Connecting to Supabase PostgreSQL...")
with psycopg.connect(db_url) as conn:
    print("Connected successfully!")
    cur = conn.cursor()

    # --- 1. SAFEST ROUTES ---
    safest_routes = run_adb_query("safest_routes")
    print(f"\nMigrating {len(safest_routes)} safest_routes from Android SQLite to Supabase...")
    for r in safest_routes:
        ts = r.get("markedSafeAt")
        dt = datetime.fromtimestamp(ts / 1000.0, tz=timezone.utc) if ts else datetime.now(timezone.utc)
        cur.execute("""
            INSERT INTO safest_routes (
                id, journey_id, user_id, route_id, route_name,
                origin_lat, origin_lng, dest_lat, dest_lng,
                destination_address, transport_mode,
                composite_score, risk_label, distance, duration,
                marked_safe_at
            ) VALUES (
                %s, %s, %s, %s, %s,
                %s, %s, %s, %s,
                %s, %s,
                %s, %s, %s, %s, %s
            )
            ON CONFLICT (id) DO UPDATE SET
                composite_score = EXCLUDED.composite_score,
                risk_label = EXCLUDED.risk_label;
        """, (
            r["id"], r.get("journeyId"), r.get("userId"), r.get("routeId"), r.get("routeName"),
            r.get("originLat"), r.get("originLng"), r.get("destLat"), r.get("destLng"),
            r.get("destinationAddress"), r.get("transportMode", "driving"),
            r.get("compositeScore", 0.0), r.get("riskLabel"), r.get("distance"), r.get("duration"),
            dt
        ))
    print(f"[OK] Migrated {len(safest_routes)} safest_routes.")

    # --- 2. ROUTE FEEDBACK ---
    feedback_list = run_adb_query("route_feedback")
    print(f"\nMigrating {len(feedback_list)} route_feedback records from Android SQLite to Supabase...")
    for f in feedback_list:
        ts = f.get("submittedAt")
        dt = datetime.fromtimestamp(ts / 1000.0, tz=timezone.utc) if ts else datetime.now(timezone.utc)
        cur.execute("""
            INSERT INTO route_feedback (
                id, journey_id, user_id, route_id, route_name,
                origin_lat, origin_lng, dest_lat, dest_lng,
                destination_address, transport_mode,
                was_safe, reasons, custom_reason, submitted_at
            ) VALUES (
                %s, %s, %s, %s, %s,
                %s, %s, %s, %s,
                %s, %s,
                %s, %s, %s, %s
            )
            ON CONFLICT (id) DO UPDATE SET
                was_safe = EXCLUDED.was_safe,
                reasons = EXCLUDED.reasons,
                custom_reason = EXCLUDED.custom_reason;
        """, (
            f["id"], f.get("journeyId"), f.get("userId"), f.get("routeId"), f.get("routeName"),
            f.get("originLat"), f.get("originLng"), f.get("destLat"), f.get("destLng"),
            f.get("destinationAddress"), f.get("transportMode", "driving"),
            bool(f.get("wasSafe", 0)), f.get("reasonsString", ""), f.get("customReason", ""),
            dt
        ))
    print(f"[OK] Migrated {len(feedback_list)} route_feedback records.")

    # --- 3. SAVED OFFLINE ROUTES ---
    offline_routes = run_adb_query("saved_offline_routes")
    print(f"\nMigrating {len(offline_routes)} saved_offline_routes from Android SQLite to Supabase...")
    for o in offline_routes:
        ts1 = o.get("firstRatedAt")
        ts2 = o.get("lastRatedAt")
        dt1 = datetime.fromtimestamp(ts1 / 1000.0, tz=timezone.utc) if ts1 else datetime.now(timezone.utc)
        dt2 = datetime.fromtimestamp(ts2 / 1000.0, tz=timezone.utc) if ts2 else datetime.now(timezone.utc)
        cur.execute("""
            INSERT INTO saved_offline_routes (
                id, user_id, route_id, route_name,
                origin_lat, origin_lng, dest_lat, dest_lng,
                destination_address, transport_mode,
                safe_rating_count, is_offline_ready,
                composite_score, risk_label, distance, duration,
                lighting_score, crowd_density, traffic_condition,
                via_route, route_points_json, turn_steps_json,
                first_rated_at, last_rated_at
            ) VALUES (
                %s, %s, %s, %s,
                %s, %s, %s, %s,
                %s, %s,
                %s, %s,
                %s, %s, %s, %s,
                %s, %s, %s,
                %s, %s, %s,
                %s, %s
            )
            ON CONFLICT (id) DO NOTHING;
        """, (
            o["id"], o["userId"], o["routeId"], o.get("routeName"),
            o.get("originLat"), o.get("originLng"), o.get("destLat"), o.get("destLng"),
            o.get("destinationAddress"), o.get("transportMode", "driving"),
            o.get("safeRatingCount", 1), bool(o.get("isOfflineReady", 0)),
            o.get("compositeScore", 0.0), o.get("riskLabel"), o.get("distance"), o.get("duration"),
            o.get("lightingScore", 0.0), o.get("crowdDensity"), o.get("trafficCondition"),
            o.get("viaRoute"), o.get("routePointsJson"), o.get("turnStepsJson"),
            dt1, dt2
        ))
    print(f"[OK] Migrated {len(offline_routes)} saved_offline_routes.")

    conn.commit()

    # --- 4. VERIFY RECORD COUNTS IN SUPABASE ---
    print("\n" + "=" * 60)
    print("  VERIFIED SUPABASE RECORD COUNTS")
    print("=" * 60)
    for tbl in ["safest_routes", "route_feedback", "saved_offline_routes", "sos_events", "route_trust_scores"]:
        cur.execute(f"SELECT COUNT(*) FROM {tbl};")
        cnt = cur.fetchone()[0]
        print(f"  * {tbl:<25} : {cnt:>4} records")
    print("=" * 60 + "\n")

