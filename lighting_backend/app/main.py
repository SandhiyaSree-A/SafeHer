import os
import hashlib
import hmac
import logging
import uuid
import requests
from datetime import datetime, timezone
from typing import Optional, List, Dict, Any
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel
from dotenv import load_dotenv

# Ensure .env is loaded regardless of working directory
_backend_env = os.path.join(os.path.dirname(__file__), "..", ".env")
if os.path.exists(_backend_env):
    load_dotenv(_backend_env)
load_dotenv()

logger = logging.getLogger(__name__)

SOS_HASH_SALT = os.environ.get("SOS_HASH_SALT", "default_secret_salt").encode('utf-8')
DATABASE_URL = os.environ.get("DATABASE_URL")
_pg_pool = None

def get_pg_pool():
    global _pg_pool
    if _pg_pool is None:
        if os.path.exists(_backend_env):
            load_dotenv(_backend_env)
        load_dotenv()
        db_url = os.environ.get("DATABASE_URL")
        if db_url:
            try:
                from psycopg_pool import ConnectionPool
                _pg_pool = ConnectionPool(db_url, min_size=1, max_size=5)
                print("[SUPABASE] Connected to PostgreSQL pool successfully.", flush=True)
            except Exception as e:
                logger.warning("Failed to init psycopg pool in main.py: %s", e)
                print(f"[SUPABASE ERROR] Failed to connect: {e}", flush=True)
    return _pg_pool

from app.services.routing_service import get_routes
from app.services.route_safety_score_service import analyze_multi_factor_routes
from fastapi.middleware.cors import CORSMiddleware


# ----------------------------------
# CREATE FASTAPI APP
# ----------------------------------

app = FastAPI(
    title="SafeHer Lighting API",
    description=(
        "Route safety analysis using "
        "NASA Black Marble nighttime lights"
    ),
    version="1.0"
)

# ----------------------------------
# CORS CONFIGURATION
# ----------------------------------

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"]
)

# ----------------------------------
# MOUNT WEB ADMIN DASHBOARD
# ----------------------------------
from fastapi.staticfiles import StaticFiles

_web_admin_dir = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "web_admin"))
if os.path.exists(_web_admin_dir):
    app.mount("/admin", StaticFiles(directory=_web_admin_dir, html=True), name="admin")

# ----------------------------------
# REQUEST MODEL
# ----------------------------------

class RouteRequest(BaseModel):

    source_lat: float
    source_lon: float

    destination_lat: float
    destination_lon: float

    mode: str = "driving"  # driving | walking | bicycling

    # Optional fields for trust score persistence
    user_id: str = ""
    session_id: str = ""
    destination_address: str = ""
    hour: Optional[int] = None

class SosEventRequest(BaseModel):
    alertId: str
    userId: str
    lat: float
    lng: float
    timestamp: int  # milliseconds epoch

# ----------------------------------
# HOME ENDPOINT
# ----------------------------------

@app.get("/")
def home():

    return {
        "message": "SafeHer Lighting Backend is Running",
        "status": "success"
    }

@app.get("/geocode")
def geocode_destination(query: str):

    try:

        response = requests.get(
            "https://nominatim.openstreetmap.org/search",
            params={
                "q": query,
                "format": "jsonv2",
                "limit": 1
            },
            headers={
                "User-Agent": "SafeHer-Hackathon-App/1.0"
            },
            timeout=20
        )

        response.raise_for_status()

        results = response.json()

        if not results:
            raise HTTPException(
                status_code=404,
                detail="Destination not found"
            )

        location = results[0]

        return {
            "status": "success",
            "latitude": float(location["lat"]),
            "longitude": float(location["lon"]),
            "display_name": location["display_name"]
        }

    except HTTPException:
        raise

    except Exception as error:

        print("GEOCODING ERROR:", str(error))

        raise HTTPException(
            status_code=500,
            detail=str(error)
        )

# ----------------------------------
# ROUTE ANALYSIS ENDPOINT
# ----------------------------------

def log_safety_calculation_to_terminal(request: RouteRequest, result: Dict[str, Any]):
    """
    Prints verbose step-by-step calculation logs to the terminal for every factor.
    Shows: dataset queried, nodes found, nearest distance, scoring formula, raw score,
    weight, and weighted contribution -- so juries can trace every number.
    """
    try:
        eval_mode = result.get("mode", "day_mode")
        hour = result.get("evaluation_hour", datetime.now().hour)
        safest = result.get("safest_route", {})
        factors = safest.get("factors", {})
        route_id = safest.get("route_id", 1)
        via = safest.get("via_route", "Primary Corridor")
        diagnostics = factors.get("diagnostics", {})
        bbox = None
        for _d in diagnostics.values():
            if isinstance(_d, dict) and "bounding_box" in _d:
                bbox = _d["bounding_box"]
                break

        sep = "=" * 90

        print("\n" + sep, flush=True)
        print("[SAFEHER ROUTE SCORING ENGINE]  --  ROUTE ANALYSIS TRIGGERED VIA 'GO'", flush=True)
        print(sep, flush=True)
        print(f"  Origin      : ({request.source_lat:.5f}, {request.source_lon:.5f})", flush=True)
        print(f"  Destination : ({request.destination_lat:.5f}, {request.destination_lon:.5f})"
              f"  [{request.destination_address or 'Coordinates'}]", flush=True)
        print(f"  Transport   : {request.mode.upper()}   |   Wall-Clock Hour: {hour:02d}:xx   |   Mode: {eval_mode.upper()}", flush=True)
        if bbox:
            print(f"  OSM BBox    : ({bbox.get('min_lat','?')}, {bbox.get('min_lng','?')}) -> ({bbox.get('max_lat','?')}, {bbox.get('max_lng','?')})", flush=True)
        print(sep, flush=True)

        # -----------------------------------------------------------------
        # NIGHT MODE -- verbose 11-factor breakdown
        # -----------------------------------------------------------------
        if eval_mode == "night_mode":
            print(f"  [NIGHT-MODE]  11-Factor Safety Matrix  |  Safest Route #{route_id}", flush=True)
            print(sep, flush=True)

            NIGHT_FACTOR_DISPLAY = [
                # (key_in_diagnostics, pillar_label, friendly_name)
                ("cctv",                  "Pillar 3: Deterrence",     "CCTV Surveillance"),
                ("police",                "Pillar 2: Safe Harbors",   "Police & AWPS Stations"),
                ("safe_harbors",          "Pillar 2: Safe Harbors",   "24/7 Hospitals/Pharmacies"),
                ("lighting",              "Pillar 1: Visibility",     "Streetlights (NASA+OSM)"),
                ("public_transit",        "Pillar 2: Safe Harbors",   "Public Transit Stations"),
                ("footpaths",             "Pillar 1: Visibility",     "Footpaths & Sidewalks"),
                ("road_condition",        "Pillar 1: Visibility",     "Road Surface Condition"),
                ("accident_blackspot",    "Pillar 4: Risk Avoidance", "Accident Blackspots"),
                ("emergency_help_centers","Pillar 2: Safe Harbors",   "Emergency Help Centers"),
                ("cellular_coverage",     "Pillar 3: Deterrence",     "Cellular Signal Coverage"),
                ("sos_hotspot",           "Pillar 4: Risk Avoidance", "Night SOS Hotspots"),
            ]

            for idx, (key, pillar, name) in enumerate(NIGHT_FACTOR_DISPLAY, 1):
                diag = diagnostics.get(key, {})
                if not diag:
                    continue
                nodes    = diag.get("osm_nodes_found", 0)
                dist_m   = diag.get("nearest_dist_m", 9999)
                rule     = diag.get("threshold_rule", "N/A")
                score    = float(diag.get("raw_score", 0))
                weight   = float(diag.get("weight", 0))
                contrib  = float(diag.get("contribution", 0))
                dataset  = diag.get("dataset", "N/A")
                method   = diag.get("method", "")

                dist_str = f"{dist_m:.0f} m" if dist_m < 9000 else ">5 km (none in corridor)"
                nodes_label = "features" if key in ("footpaths", "bad_roads", "road_condition") else "nodes"

                print(f"\n  [{idx:02d}] {pillar} >> {name}", flush=True)
                print(f"       Dataset   : {dataset}", flush=True)
                if method:
                    print(f"       Method    : {method}", flush=True)
                print(f"       Records   : {nodes} OSM {nodes_label} found inside route corridor", flush=True)
                print(f"       Nearest   : {dist_str} from route", flush=True)

                # Special blended lighting note
                if key == "lighting":
                    nasa_sc  = float(diag.get("nasa_radiance_score", 0))
                    osm_sc   = float(diag.get("osm_streetlight_score", 0))
                    print(f"       NASA Radiance Score : {nasa_sc:.1f} / 100", flush=True)
                    print(f"       OSM Streetlight Score: {osm_sc:.1f} / 100", flush=True)
                    print(f"       Blend Formula : (NASA_score * 0.5) + (OSM_score * 0.5) = {score:.1f}", flush=True)
                else:
                    print(f"       Score Rule : {rule}", flush=True)
                    print(f"       Formula    : nearest_dist={dist_str} -> Score = {score:.1f} / 100", flush=True)

                print(f"       Weight     : {weight*100:.0f}%  ({weight})", flush=True)
                print(f"       Contribution: {score:.1f} x {weight} = {contrib:.2f} pts", flush=True)

            # Summary table
            final_trust = factors.get("final_safety_score", 0)
            conf = factors.get("confidence", 0)
            print("\n" + "-" * 90, flush=True)
            print(f"  {'FACTOR':<28} {'SCORE':>6}   {'WEIGHT':>6}   {'CONTRIBUTION':>12}", flush=True)
            print("  " + "-" * 60, flush=True)
            total_contrib = 0.0
            for key, pillar, name in NIGHT_FACTOR_DISPLAY:
                diag = diagnostics.get(key, {})
                sc  = float(diag.get("raw_score", 0))
                wt  = float(diag.get("weight", 0))
                ct  = float(diag.get("contribution", 0))
                total_contrib += ct
                print(f"  {name:<28} {sc:6.1f}   {wt*100:5.0f}%   {ct:12.2f} pts", flush=True)
            print("  " + "-" * 60, flush=True)
            print(f"  {'COMPOSITE TRUST SCORE (weighted)':<28} {final_trust:6.1f}   {'100%':>6}   {total_contrib:12.2f} pts", flush=True)

        # -----------------------------------------------------------------
        # DAY MODE -- verbose 6-factor breakdown
        # -----------------------------------------------------------------
        else:
            print(f"  [DAY-MODE]  Traffic & Pedestrian Safety Matrix  |  Safest Route #{route_id}", flush=True)
            print(sep, flush=True)

            DAY_FACTOR_DISPLAY = [
                ("lighting",         "Lighting Baseline"),
                ("human_presence",   "Human Presence (Crowd)"),
                ("activity_density", "Activity Density (POIs)"),
                ("traffic",          "Traffic Flow"),
                ("pedestrian",       "Pedestrian Activity"),
                ("sos_hotspot",      "Historical SOS Safety"),
            ]

            for idx, (key, name) in enumerate(DAY_FACTOR_DISPLAY, 1):
                diag = diagnostics.get(key, {})
                if not diag:
                    continue
                dataset  = diag.get("dataset", "N/A")
                method   = diag.get("method", "N/A")
                formula  = diag.get("formula", "N/A")
                api_live = diag.get("api_live", False)
                dist_km  = diag.get("dist_to_center_km", None)
                density  = diag.get("urban_density_factor", None)
                score    = float(diag.get("raw_score", 0))
                weight   = float(diag.get("weight", 0))
                contrib  = float(diag.get("contribution", 0))
                hotspot_count = diag.get("hotspot_count", None)

                print(f"\n  [{idx:02d}] {name}", flush=True)
                print(f"       Dataset  : {dataset}", flush=True)
                print(f"       Method   : {method}", flush=True)
                if dist_km is not None:
                    print(f"       Input    : dist_to_city_center = {dist_km:.2f} km", flush=True)
                if density is not None:
                    print(f"       Input    : urban_density_factor = {density:.3f}", flush=True)
                if hotspot_count is not None:
                    print(f"       Input    : SOS hotspots near route = {hotspot_count}", flush=True)
                print(f"       API Live : {'YES (real data used)' if api_live else 'NO  (urban density fallback model)'}", flush=True)
                print(f"       Formula  : {formula}", flush=True)
                print(f"       Score    : {score:.1f} / 100", flush=True)
                print(f"       Weight   : {weight*100:.0f}%  ({weight})", flush=True)
                print(f"       Contribution: {score:.1f} x {weight} = {contrib:.2f} pts", flush=True)

            # Summary table
            final_trust = factors.get("final_safety_score", 0)
            conf = factors.get("confidence", 0)
            print("\n" + "-" * 90, flush=True)
            print(f"  {'FACTOR':<28} {'SCORE':>6}   {'WEIGHT':>6}   {'CONTRIBUTION':>12}", flush=True)
            print("  " + "-" * 60, flush=True)
            total_contrib = 0.0
            for key, name in DAY_FACTOR_DISPLAY:
                diag = diagnostics.get(key, {})
                sc  = float(diag.get("raw_score", 0))
                wt  = float(diag.get("weight", 0))
                ct  = float(diag.get("contribution", 0))
                total_contrib += ct
                print(f"  {name:<28} {sc:6.1f}   {wt*100:5.0f}%   {ct:12.2f} pts", flush=True)
            print("  " + "-" * 60, flush=True)
            print(f"  {'COMPOSITE TRUST SCORE (weighted)':<28} {final_trust:6.1f}   {'100%':>6}   {total_contrib:12.2f} pts", flush=True)

        # -----------------------------------------------------------------
        # Final verdict
        # -----------------------------------------------------------------
        final_trust = factors.get("final_safety_score", 0)
        conf = factors.get("confidence", 0)
        risk = "LOW RISK (SAFEST ROUTE)" if final_trust >= 75 else ("MEDIUM RISK" if final_trust >= 50 else "HIGH RISK")
        print("\n" + sep, flush=True)
        print(f"  [RESULT]  COMPOSITE TRUST SCORE : {final_trust:.1f}%   |   Confidence : {conf*100:.0f}%   |   {risk}", flush=True)
        print(sep + "\n", flush=True)

    except Exception as log_err:
        print(f"[Log Error]: {log_err}", flush=True)


@app.post("/analyze-route")
def analyze_route(request: RouteRequest):

    try:

        # ----------------------------------
        # VALIDATE COORDINATES
        # ----------------------------------

        if not -90 <= request.source_lat <= 90:
            raise HTTPException(
                status_code=400,
                detail="Invalid source latitude"
            )

        if not -180 <= request.source_lon <= 180:
            raise HTTPException(
                status_code=400,
                detail="Invalid source longitude"
            )

        if not -90 <= request.destination_lat <= 90:
            raise HTTPException(
                status_code=400,
                detail="Invalid destination latitude"
            )

        if not -180 <= request.destination_lon <= 180:
            raise HTTPException(
                status_code=400,
                detail="Invalid destination longitude"
            )

        # ----------------------------------
        # GET ROUTES FROM OSRM
        # ----------------------------------

        routes = get_routes(
            request.source_lat,
            request.source_lon,
            request.destination_lat,
            request.destination_lon,
            mode=request.mode
        )

        if not routes:
            raise HTTPException(
                status_code=404,
                detail="No routes found"
            )

        # ----------------------------------
        # ANALYZE ALL ROUTES
        # ----------------------------------

        result = analyze_multi_factor_routes(
            routes,
            interval_meters=300,
            hour=request.hour
        )

        # Print prominent step-by-step logs to terminal for jury demonstration
        log_safety_calculation_to_terminal(request, result)

        # ----------------------------------
        # GET SAFEST ROUTE
        # ----------------------------------

        safest = result["safest_route"]

        lighting = safest["lighting"]

        darkest = lighting.get("darkest_point")

        dark_analysis = lighting.get(
            "dark_stretch_analysis",
            {}
        )

        safety = lighting.get(
            "lighting_safety",
            {}
        )

        # ----------------------------------
        # SAFEST ROUTE RESPONSE
        # ----------------------------------

        safest_route_response = {

            "route_id": safest["route_id"],

            "distance_km": round(
                safest["distance_meters"] / 1000,
                2
            ),

            "duration_minutes": round(
                safest["duration_seconds"] / 60,
                2
            ),

            # Route coordinates for map
            "coordinates": safest.get(
                "coordinates",
                []
            ),

            # Safety information
            "safety": {

                "lighting_safety_score": safety.get(
                    "lighting_safety_score",
                    0
                ),

                "average_light_score": lighting.get(
                    "average_light_score",
                    0
                ),

                "darkest_point_score": (
                    darkest.get("light_score")
                    if darkest
                    else None
                ),

                "dark_points": dark_analysis.get(
                    "total_dark_points",
                    0
                ),

                "dark_stretches": dark_analysis.get(
                    "total_dark_stretches",
                    0
                )
            },

            # Darkest location
            "darkest_location": (

                {
                    "latitude": darkest.get("latitude"),

                    "longitude": darkest.get("longitude"),

                    "light_score": darkest.get(
                        "light_score"
                    )
                }

                if darkest

                else None
            ),

            # All sampled NASA lighting points
            "lighting_points": lighting.get(
                "points",
                []
            )
        }

        # ----------------------------------
        # BUILD ALL ROUTES RESPONSE
        # ----------------------------------

        all_routes = []

        for route in result["routes"]:

            route_lighting = route.get(
                "lighting",
                {}
            )

            route_safety = route_lighting.get(
                "lighting_safety",
                {}
            )

            route_darkest = route_lighting.get(
                "darkest_point"
            )

            route_id = route["route_id"]
            
            factors = route.get("factors", {})

            traffic_score        = factors.get("traffic_score") or 0
            human_score          = factors.get("human_presence_score") or 0
            activity_score       = factors.get("activity_density_score") or 0
            pedestrian_score     = factors.get("pedestrian_score") or 0
            confidence           = factors.get("confidence") or 1.0
            composite            = factors.get("final_safety_score") or 0
            sos_hotspot_score_val = factors.get("sos_hotspot_score")   # None when unavailable

            # Proxied textual condition
            traffic_condition = "Smooth Traffic" if traffic_score > 60 else ("Moderate Traffic" if traffic_score > 30 else "Congested Traffic")
            crowd_density = "HIGH" if human_score > 60 else ("MEDIUM" if human_score > 30 else "LOW")

            all_routes.append({
                "route_id": route["route_id"],
                "distance_km": round(route["distance_meters"] / 1000, 2),
                "duration_minutes": round(route["duration_seconds"] / 60, 2),
                "lighting_safety_score": route_safety.get("lighting_safety_score", 0),
                "average_light_score": route_lighting.get("average_light_score", 0),
                "crowd_density": crowd_density,
                "traffic_condition": traffic_condition,

                # Factor scores
                "traffic_score":          traffic_score,
                "human_presence_score":   human_score,
                "activity_density_score": activity_score,
                "pedestrian_score":       pedestrian_score,
                "confidence_score":       confidence,
                "composite_score":        composite,

                # Dark stretch stats (for trust score persistence)
                "dark_points":    route_lighting.get("dark_stretch_analysis", {}).get("total_dark_points", 0),
                "dark_stretches": route_lighting.get("dark_stretch_analysis", {}).get("total_dark_stretches", 0),

                # SOS Hotspot factor (None when Firestore unavailable)
                "sos_hotspot_score":  sos_hotspot_score_val,
                "sos_hotspot_count":  route.get("sos_hotspot_count", 0),
                "sos_hotspot_points": route.get("sos_hotspot_points", []),

                "mode": route.get("mode", "day_mode"),
                "night_factors": factors if factors.get("mode") == "night_mode" else None,
                "via_route": route.get("via_route", ""),
                "darkest_point_score": route_darkest.get("light_score") if route_darkest else None,
                "coordinates": route.get("coordinates", []),

                # Ethical disclaimer
                "disclaimer": (
                    "Risk-awareness estimate for prototype/demo purposes only, "
                    "not a guarantee of real-world safety or crime prediction"
                ),
            })

        # ----------------------------------
        # PERSIST TRUST SCORES TO DATABASE
        # ----------------------------------

        pool = get_pg_pool()
        historical_averages = {}  # route_id -> dict of avg scores

        if pool:
            try:
                with pool.connection() as conn:
                    with conn.cursor() as cur:

                        # ── 1. Fetch historical averages for this corridor ────────
                        # Matches destination within ~500 m (0.005 degrees ≈ 500 m)
                        cur.execute("""
                            SELECT
                                route_id,
                                COUNT(*) AS history_count,
                                AVG(lighting_safety_score)  AS avg_lighting_safety,
                                AVG(average_light_score)    AS avg_light_score,
                                AVG(traffic_score)          AS avg_traffic,
                                AVG(human_presence_score)   AS avg_human_presence,
                                AVG(activity_density_score) AS avg_activity_density,
                                AVG(pedestrian_score)       AS avg_pedestrian,
                                AVG(sos_hotspot_score)      AS avg_sos_hotspot,
                                AVG(composite_score)        AS avg_composite,
                                AVG(confidence)             AS avg_confidence
                            FROM route_trust_scores
                            WHERE
                                ABS(dest_lat - %s) < 0.005
                                AND ABS(dest_lng - %s) < 0.005
                                AND transport_mode = %s
                            GROUP BY route_id
                        """, (
                            request.destination_lat,
                            request.destination_lon,
                            request.mode
                        ))

                        for row in cur.fetchall():
                            historical_averages[row[0]] = {
                                "history_count":        row[1],
                                "avg_lighting_safety":  row[2],
                                "avg_light_score":      row[3],
                                "avg_traffic":          row[4],
                                "avg_human_presence":   row[5],
                                "avg_activity_density": row[6],
                                "avg_pedestrian":       row[7],
                                "avg_sos_hotspot":      row[8],
                                "avg_composite":        row[9],
                                "avg_confidence":       row[10],
                            }

                        # ── 2. Insert fresh scores for every route in this call ──
                        now = datetime.now(tz=timezone.utc)

                        for r in all_routes:
                            cur.execute("""
                                INSERT INTO route_trust_scores (
                                    id, route_id, user_id, session_id,
                                    origin_lat, origin_lng,
                                    dest_lat, dest_lng,
                                    destination_address, transport_mode,
                                    lighting_safety_score, average_light_score,
                                    traffic_score, human_presence_score,
                                    activity_density_score, pedestrian_score,
                                    sos_hotspot_score, sos_hotspot_count,
                                    confidence, composite_score,
                                    distance_km, duration_minutes,
                                    dark_points, dark_stretches,
                                    computed_at
                                ) VALUES (
                                    %s, %s, %s, %s,
                                    %s, %s, %s, %s, %s, %s,
                                    %s, %s, %s, %s, %s, %s,
                                    %s, %s, %s, %s,
                                    %s, %s, %s, %s, %s
                                )
                                ON CONFLICT (id) DO NOTHING
                            """, (
                                str(uuid.uuid4()),
                                r["route_id"],
                                request.user_id or None,
                                request.session_id or None,
                                request.source_lat,
                                request.source_lon,
                                request.destination_lat,
                                request.destination_lon,
                                request.destination_address or None,
                                request.mode,
                                r.get("lighting_safety_score", 0.0),
                                r.get("average_light_score", 0.0),
                                r.get("traffic_score", 0.0),
                                r.get("human_presence_score", 0.0),
                                r.get("activity_density_score", 0.0),
                                r.get("pedestrian_score", 0.0),
                                r.get("sos_hotspot_score"),
                                r.get("sos_hotspot_count", 0),
                                r.get("confidence_score", 1.0),
                                r.get("composite_score", 0.0),
                                r.get("distance_km"),
                                r.get("duration_minutes"),
                                r.get("dark_points", 0),
                                r.get("dark_stretches", 0),
                                now
                            ))

                    conn.commit()
            except Exception as db_err:
                logger.warning("Trust score DB operation failed: %s", db_err)

        # ── Attach historical context & blend community feedback into ranking ──
        feedback_adjustments = {}
        if pool:
            try:
                with pool.connection() as conn:
                    with conn.cursor() as cur:
                        cur.execute("""
                            SELECT route_id,
                                   SUM(CASE WHEN was_safe THEN 1 ELSE 0 END) AS safe_votes,
                                   SUM(CASE WHEN NOT was_safe THEN 1 ELSE 0 END) AS unsafe_votes
                            FROM route_feedback
                            WHERE ABS(dest_lat - %s) < 0.005
                              AND ABS(dest_lng - %s) < 0.005
                              AND transport_mode = %s
                            GROUP BY route_id
                        """, (request.destination_lat, request.destination_lon, request.mode))
                        for row in cur.fetchall():
                            safe_v, unsafe_v = row[1] or 0, row[2] or 0
                            total_v = safe_v + unsafe_v
                            if total_v > 0:
                                # Up to +/- 10 point adjustment based on community feedback ratio
                                feedback_adjustments[row[0]] = round(((safe_v - unsafe_v) / total_v) * 10.0, 2)
            except Exception as fb_err:
                logger.warning("Feedback adjustment query failed: %s", fb_err)

        for r in all_routes:
            hist = historical_averages.get(r["route_id"])
            if hist:
                r["historical_trust"] = {
                    "history_count":        hist["history_count"],
                    "avg_composite_score":  round(hist["avg_composite"] or 0, 2),
                    "avg_lighting_safety":  round(hist["avg_lighting_safety"] or 0, 2),
                    "avg_traffic":          round(hist["avg_traffic"] or 0, 2),
                    "avg_human_presence":   round(hist["avg_human_presence"] or 0, 2),
                    "avg_pedestrian":       round(hist["avg_pedestrian"] or 0, 2),
                    "avg_sos_hotspot":      round(hist["avg_sos_hotspot"] or 0, 2) if hist["avg_sos_hotspot"] is not None else None,
                    "avg_confidence":       round(hist["avg_confidence"] or 1.0, 3),
                }
                # Blend 85% live score + 15% historical corridor trust
                r["composite_score"] = round(
                    r["composite_score"] * 0.85 + (hist["avg_composite"] or r["composite_score"]) * 0.15, 1
                )
            else:
                r["historical_trust"] = None  # no prior data for this route

            adj = feedback_adjustments.get(r["route_id"], 0.0)
            if adj != 0.0:
                r["composite_score"] = round(min(100.0, max(0.0, r["composite_score"] + adj)), 1)

        # Re-select safest_route_response if community feedback/history changed the top route
        if all_routes:
            best_route = max(all_routes, key=lambda x: x.get("composite_score", 0.0))
            safest_route_response["route_id"] = best_route["route_id"]
            safest_route_response["distance_km"] = best_route["distance_km"]
            safest_route_response["duration_minutes"] = best_route["duration_minutes"]

        # ----------------------------------
        # FINAL API RESPONSE
        # ----------------------------------

        return {

            "status": "success",

            "total_routes": result["total_routes"],
            "mode": result.get("mode", "day_mode"),
            "evaluation_hour": result.get("evaluation_hour"),

            "safest_route": safest_route_response,

            "all_routes": all_routes
        }


    # ----------------------------------
    # HANDLE HTTP ERRORS
    # ----------------------------------

    except HTTPException:
        raise


    # ----------------------------------
    # HANDLE UNEXPECTED ERRORS
    # ----------------------------------

    except Exception as error:

        print("\nERROR:", str(error))

        raise HTTPException(
            status_code=500,
            detail=str(error)
        )

# ----------------------------------
# SOS EVENTS ENDPOINT
# ----------------------------------
@app.post("/sos-events")
def create_sos_event(event: SosEventRequest):
    pool = get_pg_pool()
    if not pool:
        # DB empty or unreachable = fallback logic / do not crash
        logger.warning("Database not configured or unreachable for /sos-events")
        return {"status": "ignored", "reason": "database_unavailable"}

    user_hash = hmac.new(SOS_HASH_SALT, event.userId.encode('utf-8'), hashlib.sha256).hexdigest()

    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
                from datetime import datetime, timezone
                dt = datetime.fromtimestamp(event.timestamp / 1000.0, tz=timezone.utc)
                
                cur.execute("""
                    SELECT id FROM sos_events 
                    WHERE user_hash = %s 
                      AND ST_DWithin(geom, ST_SetSRID(ST_MakePoint(%s, %s), 4326), 150)
                      AND triggered_at >= %s - INTERVAL '24 hours'
                    LIMIT 1
                """, (user_hash, event.lng, event.lat, dt))
                
                if cur.fetchone():
                    return {"status": "ignored", "reason": "duplicate_within_24h_150m"}

                cur.execute("""
                    INSERT INTO sos_events (id, user_hash, geom, triggered_at)
                    VALUES (%s, %s, ST_SetSRID(ST_MakePoint(%s, %s), 4326), %s)
                    ON CONFLICT (id) DO NOTHING
                """, (event.alertId, user_hash, event.lng, event.lat, dt))
                
            conn.commit()
        return {"status": "success", "alertId": event.alertId}
    except Exception as e:
        logger.error(f"Error inserting SOS event: {e}", exc_info=True)
        # We don't want to crash the caller for background SOS tracking
        return {"status": "error", "reason": str(e)}

# ----------------------------------
# ROUTE FEEDBACK ENDPOINT
# ----------------------------------

class RouteFeedbackRequest(BaseModel):
    id: str = ""
    journey_id: str = ""
    user_id: str = ""
    route_id: str = ""
    route_name: str = ""
    origin_lat: float = 0.0
    origin_lng: float = 0.0
    dest_lat: float = 0.0
    dest_lng: float = 0.0
    destination_address: str = ""
    hour: Optional[int] = None
    transport_mode: str = "driving"
    was_safe: bool = False
    reasons: str = ""         # semicolon-separated
    custom_reason: str = ""

@app.post("/route-feedback")
def save_route_feedback(req: RouteFeedbackRequest):
    pool = get_pg_pool()
    if not pool:
        logger.warning("Database not configured for /route-feedback")
        return {"status": "ignored", "reason": "database_unavailable"}

    record_id = req.id if req.id else str(uuid.uuid4())

    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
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
                    ON CONFLICT (id) DO NOTHING
                """, (
                    record_id, req.journey_id, req.user_id,
                    req.route_id, req.route_name,
                    req.origin_lat, req.origin_lng,
                    req.dest_lat, req.dest_lng,
                    req.destination_address, req.transport_mode,
                    req.was_safe, req.reasons, req.custom_reason
                ))
            conn.commit()
        return {"status": "success", "id": record_id}
    except Exception as e:
        logger.error(f"Error saving route feedback: {e}", exc_info=True)
        return {"status": "error", "reason": str(e)}

# ----------------------------------
# SAFEST ROUTES ENDPOINT
# ----------------------------------

class SafestRouteRequest(BaseModel):
    id: str = ""
    journey_id: str = ""
    user_id: str = ""
    route_id: str = ""
    route_name: str = ""
    origin_lat: float = 0.0
    origin_lng: float = 0.0
    dest_lat: float = 0.0
    dest_lng: float = 0.0
    destination_address: str = ""
    hour: Optional[int] = None
    transport_mode: str = "driving"
    composite_score: float = 0.0
    risk_label: str = ""
    distance: str = ""
    duration: str = ""

@app.post("/safest-routes")
def save_safest_route(req: SafestRouteRequest):
    pool = get_pg_pool()
    if not pool:
        logger.warning("Database not configured for /safest-routes")
        return {"status": "ignored", "reason": "database_unavailable"}

    record_id = req.id if req.id else str(uuid.uuid4())

    try:
        with pool.connection() as conn:
            with conn.cursor() as cur:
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
                    ON CONFLICT (id) DO NOTHING
                """, (
                    record_id, req.journey_id, req.user_id,
                    req.route_id, req.route_name,
                    req.origin_lat, req.origin_lng,
                    req.dest_lat, req.dest_lng,
                    req.destination_address, req.transport_mode,
                    req.composite_score, req.risk_label,
                    req.distance, req.duration
                ))
            conn.commit()
        return {"status": "success", "id": record_id}
    except Exception as e:
        logger.error(f"Error saving safest route: {e}", exc_info=True)
        return {"status": "error", "reason": str(e)}


# ----------------------------------
# SERVER-SIDE JOURNEY HEARTBEAT WATCHDOG
# ----------------------------------

_ACTIVE_HEARTBEATS: Dict[str, Dict[str, Any]] = {}

class HeartbeatRequest(BaseModel):
    journey_id: str
    user_id: str
    lat: float
    lng: float
    status: str = "active"  # active | completed

@app.post("/journey-heartbeat")
def record_journey_heartbeat(req: HeartbeatRequest):
    if req.status == "completed":
        _ACTIVE_HEARTBEATS.pop(req.journey_id, None)
        return {"status": "cleared", "journey_id": req.journey_id}
    _ACTIVE_HEARTBEATS[req.journey_id] = {
        "journey_id": req.journey_id,
        "user_id": req.user_id,
        "lat": req.lat,
        "lng": req.lng,
        "last_seen": datetime.now(tz=timezone.utc).timestamp(),
    }
    return {"status": "ok", "journey_id": req.journey_id}

@app.get("/check-stale-journeys")
def check_stale_journeys(timeout_seconds: int = 300):
    now = datetime.now(tz=timezone.utc).timestamp()
    stale = [
        {**info, "silent_seconds": int(now - info["last_seen"])}
        for info in _ACTIVE_HEARTBEATS.values()
        if (now - info["last_seen"]) >= timeout_seconds
    ]
    return {"stale_count": len(stale), "stale_journeys": stale}