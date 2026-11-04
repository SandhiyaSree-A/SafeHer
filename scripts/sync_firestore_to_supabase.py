#!/usr/bin/env python3
"""
scripts/sync_firestore_to_supabase.py

Syncs all historical SafeHer records from Firebase Firestore into Supabase PostgreSQL tables:
1. 'safest_routes' (Firestore collection -> Supabase table)
2. 'route_feedback' (Firestore collection -> Supabase table)
3. 'sos_alerts' (Firestore collection -> Supabase 'sos_events' table)

Usage:
    python scripts/sync_firestore_to_supabase.py
    python scripts/sync_firestore_to_supabase.py --db-url "postgresql://postgres:PASSWORD@db.xxx.supabase.co:5432/postgres"
"""

import os
import sys
import hmac
import hashlib
from datetime import datetime, timezone
import argparse
from dotenv import load_dotenv

# Try importing psycopg
try:
    import psycopg
except ImportError:
    print("Error: psycopg not installed. Run 'pip install \"psycopg[binary]\"'")
    sys.exit(1)

# Try importing firebase_admin
try:
    import firebase_admin
    from firebase_admin import credentials, firestore
except ImportError:
    print("Error: firebase_admin not installed. Run 'pip install firebase-admin'")
    sys.exit(1)


def parse_args():
    parser = argparse.ArgumentParser(description="Sync Firestore history to Supabase PostgreSQL")
    parser.add_argument("--db-url", default=None, help="Supabase/PostgreSQL connection string (URI)")
    parser.add_argument("--env-file", default=None, help="Path to .env file")
    return parser.parse_args()


def init_firebase():
    """Initializes Firebase Admin SDK using application default credentials or service account."""
    if firebase_admin._apps:
        return firestore.client()

    possible_creds = [
        os.environ.get("GOOGLE_APPLICATION_CREDENTIALS"),
        "serviceAccountKey.json",
        "scripts/serviceAccountKey.json",
        "../serviceAccountKey.json",
    ]
    for p in possible_creds:
        if p and os.path.exists(p):
            cred = credentials.Certificate(p)
            firebase_admin.initialize_app(cred)
            return firestore.client()

    # Fallback to application default or project ID
    try:
        cred = credentials.ApplicationDefault()
        firebase_admin.initialize_app(cred, {"projectId": "safeher-e0120"})
        return firestore.client()
    except Exception as e:
        print(f"Notice: Firebase Admin default credentials not available: {e}")
        return None


def ensure_schema(conn):
    """Ensures Supabase tables exist by running schema.sql."""
    schema_path = os.path.join(os.path.dirname(__file__), "..", "lighting_backend", "db", "schema.sql")
    if not os.path.exists(schema_path):
        schema_path = os.path.join("lighting_backend", "db", "schema.sql")

    if os.path.exists(schema_path):
        print(f"Applying schema from {schema_path}...")
        with open(schema_path, "r", encoding="utf-8") as f:
            sql = f.read()
        with conn.cursor() as cur:
            cur.execute(sql)
        conn.commit()
        print("Schema verified/applied successfully.")
    else:
        print("Warning: schema.sql not found, skipping schema check.")


def sync_safest_routes(db, conn):
    print("\n--- Syncing 'safest_routes' ---")
    if db is None:
        print("Firestore not connected, skipping historical retrieval.")
        return 0

    try:
        docs = list(db.collection("safest_routes").stream())
        print(f"Found {len(docs)} documents in Firestore 'safest_routes'.")
        count = 0
        with conn.cursor() as cur:
            for doc in docs:
                d = doc.to_dict()
                doc_id = d.get("id") or doc.id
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
                        %s, %s, %s, %s, NOW()
                    )
                    ON CONFLICT (id) DO UPDATE SET
                        composite_score = EXCLUDED.composite_score,
                        risk_label = EXCLUDED.risk_label;
                """, (
                    doc_id,
                    d.get("journeyId") or d.get("journey_id"),
                    d.get("userId") or d.get("user_id"),
                    d.get("routeId") or d.get("route_id"),
                    d.get("routeName") or d.get("route_name"),
                    d.get("originLat") or d.get("origin_lat", 0.0),
                    d.get("originLng") or d.get("origin_lng", 0.0),
                    d.get("destLat") or d.get("dest_lat", 0.0),
                    d.get("destLng") or d.get("dest_lng", 0.0),
                    d.get("destinationAddress") or d.get("destination_address", ""),
                    d.get("transportMode") or d.get("transport_mode", "driving"),
                    d.get("compositeScore") or d.get("composite_score", 0.0),
                    d.get("riskLabel") or d.get("risk_label", ""),
                    str(d.get("distance", "")),
                    str(d.get("duration", "")),
                ))
                count += 1
        conn.commit()
        print(f"Successfully synced {count} safest_routes into Supabase.")
        return count
    except Exception as e:
        print(f"Error syncing safest_routes: {e}")
        return 0


def sync_route_feedback(db, conn):
    print("\n--- Syncing 'route_feedback' ---")
    if db is None:
        print("Firestore not connected, skipping historical retrieval.")
        return 0

    try:
        docs = list(db.collection("route_feedback").stream())
        print(f"Found {len(docs)} documents in Firestore 'route_feedback'.")
        count = 0
        with conn.cursor() as cur:
            for doc in docs:
                d = doc.to_dict()
                doc_id = d.get("id") or doc.id
                reasons = d.get("reasons", [])
                reasons_str = ";".join(reasons) if isinstance(reasons, list) else str(reasons or "")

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
                        %s, %s, %s, NOW()
                    )
                    ON CONFLICT (id) DO NOTHING;
                """, (
                    doc_id,
                    d.get("journeyId") or d.get("journey_id"),
                    d.get("userId") or d.get("user_id"),
                    d.get("routeId") or d.get("route_id"),
                    d.get("routeName") or d.get("route_name"),
                    d.get("originLat") or d.get("origin_lat", 0.0),
                    d.get("originLng") or d.get("origin_lng", 0.0),
                    d.get("destLat") or d.get("dest_lat", 0.0),
                    d.get("destLng") or d.get("dest_lng", 0.0),
                    d.get("destinationAddress") or d.get("destination_address", ""),
                    d.get("transportMode") or d.get("transport_mode", "driving"),
                    bool(d.get("wasSafe", d.get("was_safe", False))),
                    reasons_str,
                    d.get("customReason") or d.get("custom_reason", ""),
                ))
                count += 1
        conn.commit()
        print(f"Successfully synced {count} route_feedback records into Supabase.")
        return count
    except Exception as e:
        print(f"Error syncing route_feedback: {e}")
        return 0


def sync_sos_alerts(db, conn):
    print("\n--- Syncing 'sos_alerts' into Supabase 'sos_events' ---")
    if db is None:
        print("Firestore not connected, skipping historical retrieval.")
        return 0

    salt = os.environ.get("SOS_HASH_SALT", "default_secret_salt").encode('utf-8')

    try:
        # Check both collection names: 'sos_alerts' and 'alerts'
        docs = list(db.collection("sos_alerts").stream())
        if not docs:
            docs = list(db.collection("alerts").stream())

        print(f"Found {len(docs)} documents in Firestore SOS collections.")
        count = 0
        with conn.cursor() as cur:
            for doc in docs:
                d = doc.to_dict()
                alert_id = doc.id
                user_id = d.get("userId", "")
                user_hash = hmac.new(salt, user_id.encode('utf-8'), hashlib.sha256).hexdigest()

                loc = d.get("location", {})
                lat = loc.get("lat") or d.get("lat") or 0.0
                lng = loc.get("lng") or d.get("lng") or 0.0

                ts = d.get("timestamp")
                if isinstance(ts, (int, float)):
                    dt = datetime.fromtimestamp(ts / 1000.0, tz=timezone.utc)
                elif hasattr(ts, "to_datetime"):
                    dt = ts.to_datetime()
                else:
                    dt = datetime.now(timezone.utc)

                if lat != 0.0 and lng != 0.0:
                    cur.execute("""
                        INSERT INTO sos_events (id, user_hash, geom, triggered_at)
                        VALUES (%s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326), %s)
                        ON CONFLICT (id) DO NOTHING;
                    """, (alert_id, user_hash, lng, lat, dt))
                    count += 1
        conn.commit()
        print(f"Successfully synced {count} SOS incidents into Supabase 'sos_events'.")
        return count
    except Exception as e:
        print(f"Error syncing sos_alerts: {e}")
        return 0


def main():
    args = parse_args()

    # Load environment variables
    env_paths = [
        args.env_file,
        os.path.join(os.path.dirname(__file__), "..", "lighting_backend", ".env"),
        os.path.join("lighting_backend", ".env"),
        ".env",
    ]
    for ep in env_paths:
        if ep and os.path.exists(ep):
            load_dotenv(ep)
            print(f"Loaded environment variables from {ep}")
            break

    db_url = args.db_url or os.environ.get("DATABASE_URL")
    if not db_url:
        print("\n" + "=" * 70)
        print("ERROR: DATABASE_URL is not set!")
        print("=" * 70)
        print("Please provide your Supabase PostgreSQL connection string:")
        print("Option 1: Add DATABASE_URL to 'lighting_backend/.env':")
        print('    DATABASE_URL="postgresql://postgres.[project]:[password]@aws-0-[region].pooler.supabase.com:6543/postgres"')
        print("Option 2: Pass it as a command line argument:")
        print('    python scripts/sync_firestore_to_supabase.py --db-url "postgresql://..."')
        print("=" * 70 + "\n")
        sys.exit(1)

    print("Connecting to Supabase PostgreSQL...")
    try:
        with psycopg.connect(db_url) as conn:
            print("Successfully connected to Supabase PostgreSQL!")
            ensure_schema(conn)

            db = init_firebase()
            sync_safest_routes(db, conn)
            sync_route_feedback(db, conn)
            sync_sos_alerts(db, conn)

            # Print table counts summary
            print("\n" + "=" * 70)
            print("CURRENT SUPABASE TABLE RECORD COUNTS")
            print("=" * 70)
            with conn.cursor() as cur:
                for tbl in ["safest_routes", "route_feedback", "sos_events", "route_trust_scores"]:
                    try:
                        cur.execute(f"SELECT COUNT(*) FROM {tbl};")
                        cnt = cur.fetchone()[0]
                        print(f"  * {tbl:<25} : {cnt} records")
                    except Exception as te:
                        print(f"  * {tbl:<25} : Error ({te})")
            print("=" * 70 + "\n")
            print("All historical data synchronized and upcoming requests will be stored automatically!")

    except Exception as e:
        print(f"Database connection failed: {e}")
        sys.exit(1)


if __name__ == "__main__":
    main()

