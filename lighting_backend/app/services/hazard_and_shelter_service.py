"""
hazard_and_shelter_service.py
Evaluates:
- Proximity to high-fatality accident black spots (MoRTH / City Traffic Police data)
- Proximity to dedicated emergency help centers, All-Women Police Stations (AWPS), and Pink Booths
- Cellular coverage and mobile network dead-zone avoidance
"""

import os
import json
import math
import logging
from typing import Dict, List, Any, Tuple

logger = logging.getLogger(__name__)

DATA_FILE_PATH = os.path.join(
    os.path.dirname(__file__), "..", "data", "accident_blackspots.json"
)

# In-memory storage for seeded data
_BLACKSPOTS: List[Dict[str, Any]] = []
_HELP_CENTERS: List[Dict[str, Any]] = []
_DEAD_ZONES: List[Dict[str, Any]] = []
_LOADED = False


def _haversine_meters(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    """Computes great-circle distance between two GPS coordinates in meters."""
    R = 6371000.0
    d_lat = math.radians(lat2 - lat1)
    d_lng = math.radians(lng2 - lng1)
    a = (math.sin(d_lat / 2.0) ** 2 +
         math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) *
         math.sin(d_lng / 2.0) ** 2)
    return 2.0 * R * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


def _ensure_data_loaded():
    global _BLACKSPOTS, _HELP_CENTERS, _DEAD_ZONES, _LOADED
    if _LOADED:
        return

    try:
        if os.path.exists(DATA_FILE_PATH):
            with open(DATA_FILE_PATH, "r", encoding="utf-8") as f:
                data = json.load(f)
                _BLACKSPOTS = data.get("accident_blackspots", [])
                _HELP_CENTERS = data.get("emergency_help_centers", [])
                _DEAD_ZONES = data.get("known_cellular_dead_zones", [])
                _LOADED = True
        else:
            logger.warning(f"Data file not found at {DATA_FILE_PATH}")
    except Exception as e:
        logger.error(f"Failed to load accident & shelter data: {e}")


def calculate_blackspot_score_at_point(lat: float, lng: float) -> Tuple[float, Dict[str, Any]]:
    """
    Evaluates proximity to dangerous collision zones.
    100 = perfectly safe, no black spot nearby.
    Drops down to 20 if within 150m of a critical collision zone.
    """
    _ensure_data_loaded()

    if not _BLACKSPOTS:
        return 100.0, {"blackspot_count": 0}

    nearest_dist = 99999.0
    critical_hit = None

    for bs in _BLACKSPOTS:
        dist = _haversine_meters(lat, lng, bs["lat"], bs["lng"])
        if dist < nearest_dist:
            nearest_dist = dist
            critical_hit = bs

    # Penalty radii
    if nearest_dist <= 150:
        score = 25.0
    elif nearest_dist <= 300:
        score = 50.0
    elif nearest_dist <= 500:
        score = 75.0
    else:
        score = 100.0

    return score, {
        "nearest_blackspot_dist_m": round(nearest_dist, 1),
        "nearest_blackspot_name": critical_hit["name"] if critical_hit and nearest_dist <= 500 else None
    }


def calculate_emergency_center_score_at_point(lat: float, lng: float) -> Tuple[float, Dict[str, Any]]:
    """
    Evaluates proximity to All-Women Police Stations (AWPS), Pink Booths, and 112 Control Centers.
    100 = within 300m of a dedicated women help center.
    """
    _ensure_data_loaded()

    if not _HELP_CENTERS:
        return 50.0, {"center_count": 0}

    nearest_dist = 99999.0
    nearest_center = None

    for center in _HELP_CENTERS:
        dist = _haversine_meters(lat, lng, center["lat"], center["lng"])
        if dist < nearest_dist:
            nearest_dist = dist
            nearest_center = center

    if nearest_dist <= 300:
        score = 100.0
    elif nearest_dist <= 750:
        score = 85.0
    elif nearest_dist <= 1500:
        score = 65.0
    elif nearest_dist <= 3000:
        score = 45.0
    else:
        score = 25.0

    return score, {
        "nearest_help_center_dist_m": round(nearest_dist, 1),
        "nearest_help_center_name": nearest_center["name"] if nearest_center and nearest_dist <= 1500 else None
    }


def calculate_cellular_coverage_score_at_point(lat: float, lng: float) -> Tuple[float, Dict[str, Any]]:
    """
    Evaluates cellular connection reliability.
    100 = standard reliable urban coverage.
    Drops to 20 if traversing a known cellular dead zone.
    """
    _ensure_data_loaded()

    for dz in _DEAD_ZONES:
        dist = _haversine_meters(lat, lng, dz["lat"], dz["lng"])
        if dist <= dz.get("radius_m", 300):
            return 20.0, {
                "in_dead_zone": True,
                "dead_zone_name": dz["name"]
            }

    return 100.0, {"in_dead_zone": False}


def analyze_route_hazards_and_shelters(sampled_points: List[Dict[str, float]]) -> Dict[str, Any]:
    """
    Analyzes an entire route across the blackspots, emergency centers, and cellular factors.
    """
    if not sampled_points:
        return {
            "avg_blackspot_safety_score": 100.0,
            "avg_emergency_center_score": 50.0,
            "avg_cellular_coverage_score": 100.0,
            "blackspot_alerts": []
        }

    blackspot_scores = []
    shelter_scores = []
    cellular_scores = []
    blackspots_encountered = []

    min_blackspot_dist = 99999.0
    min_help_center_dist = 99999.0
    min_dead_zone_dist = 99999.0
    blackspots_near_route = 0
    help_centers_near_route = 0
    dead_zones_near_route = 0

    for p in sampled_points:
        lat, lng = p["latitude"], p["longitude"]

        bs_score, bs_meta = calculate_blackspot_score_at_point(lat, lng)
        sh_score, sh_meta = calculate_emergency_center_score_at_point(lat, lng)
        cell_score, cell_meta = calculate_cellular_coverage_score_at_point(lat, lng)

        blackspot_scores.append(bs_score)
        shelter_scores.append(sh_score)
        cellular_scores.append(cell_score)

        # Track nearest distances for diagnostics
        bs_dist = bs_meta.get("nearest_blackspot_dist_m", 99999.0)
        sh_dist = sh_meta.get("nearest_help_center_dist_m", 99999.0)

        if bs_dist < min_blackspot_dist:
            min_blackspot_dist = bs_dist
        if sh_dist < min_help_center_dist:
            min_help_center_dist = sh_dist

        if bs_dist <= 2000:
            blackspots_near_route += 1
        if sh_dist <= 3000:
            help_centers_near_route += 1
        if cell_meta.get("in_dead_zone"):
            dead_zones_near_route += 1
            min_dead_zone_dist = 0.0  # We're inside the dead zone

        if bs_meta.get("nearest_blackspot_name") and bs_dist <= 300:
            name = bs_meta["nearest_blackspot_name"]
            if name not in blackspots_encountered:
                blackspots_encountered.append(name)

    n = max(1, len(sampled_points))
    return {
        "avg_blackspot_safety_score":  round(sum(blackspot_scores) / n, 1),
        "avg_emergency_center_score":  round(sum(shelter_scores) / n, 1),
        "avg_cellular_coverage_score": round(sum(cellular_scores) / n, 1),
        "blackspot_alerts":            blackspots_encountered,
        # Diagnostic fields for verbose terminal logging
        "nearest_blackspot_m":         round(min_blackspot_dist, 1) if min_blackspot_dist < 99999 else 9999,
        "nearest_help_center_m":       round(min_help_center_dist, 1) if min_help_center_dist < 99999 else 9999,
        "nearest_dead_zone_m":         round(min_dead_zone_dist, 1) if min_dead_zone_dist < 99999 else 9999,
        "total_blackspots_near_route": blackspots_near_route,
        "total_help_centers_near_route": help_centers_near_route,
        "total_dead_zones_near_route": dead_zones_near_route,
    }

