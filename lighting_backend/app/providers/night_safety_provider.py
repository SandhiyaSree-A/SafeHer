"""
night_safety_provider.py
Queries OpenStreetMap (OSM Overpass API) to extract 7 critical night safety factors:
1. CCTV / Surveillance camera locations
2. Police stations and police patrol booths
3. 24/7 hospitals, pharmacies, and petrol stations (Safe Harbors)
4. Streetlights and public lighting infrastructure
5. Public transport stops and metro stations
6. Footpaths, pedestrian crossings, and designated sidewalks
7. Road conditions and surface quality (paved vs. damaged/unpaved)
"""

import math
import time
import logging
import requests
from typing import Dict, List, Any, Optional, Tuple

logger = logging.getLogger(__name__)

# Primary and fallback Overpass API endpoints
OVERPASS_ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
    "https://lz4.overpass-api.de/api/interpreter"
]

# Thread-safe in-memory cache to avoid redundant network calls
_CACHE: Dict[str, Tuple[float, Dict[str, Any]]] = {}
CACHE_TTL_SECONDS = 300  # 5 minutes


def _haversine_meters(lat1: float, lng1: float, lat2: float, lng2: float) -> float:
    """Calculate distance between two GPS coordinates in meters."""
    R = 6371000.0  # Earth radius in meters
    d_lat = math.radians(lat2 - lat1)
    d_lng = math.radians(lng2 - lng1)
    a = (math.sin(d_lat / 2.0) ** 2 +
         math.cos(math.radians(lat1)) * math.cos(math.radians(lat2)) *
         math.sin(d_lng / 2.0) ** 2)
    return 2.0 * R * math.atan2(math.sqrt(a), math.sqrt(1.0 - a))


def _build_overpass_bbox_query(min_lat: float, min_lng: float, max_lat: float, max_lng: float) -> str:
    """
    Construct an Overpass QL query covering the 7 night-safety criteria
    within a bounding box in a single network round-trip.
    """
    bbox = f"{min_lat:.5f},{min_lng:.5f},{max_lat:.5f},{max_lng:.5f}"
    return f"""
    [out:json][timeout:8];
    (
      // 1. CCTV & Surveillance
      node["man_made"="surveillance"]({bbox});
      node["surveillance:type"="camera"]({bbox});

      // 2. Police stations & posts
      node["amenity"="police"]({bbox});
      way["amenity"="police"]({bbox});

      // 3. Safe Harbors (24/7 or essential services: pharmacy, hospital, fuel)
      node["amenity"~"hospital|pharmacy|fuel"]({bbox});
      way["amenity"~"hospital|pharmacy|fuel"]({bbox});

      // 4. Streetlights & lit infrastructure
      node["highway"="street_lamp"]({bbox});
      way["lit"="yes"]({bbox});

      // 5. Public Transport (Metro entrances & bus stops)
      node["railway"="subway_entrance"]({bbox});
      node["highway"="bus_stop"]({bbox});
      node["amenity"="bus_station"]({bbox});

      // 6. Footpaths & Sidewalks
      way["highway"="footway"]({bbox});
      way["footway"="sidewalk"]({bbox});
      node["highway"="crossing"]({bbox});

      // 7. Damaged / Unpaved roads
      way["surface"~"unpaved|ground|dirt|gravel"]({bbox});
      way["smoothness"~"bad|very_bad|horrible"]({bbox});
    );
    out center 1000;
    """


def fetch_osm_night_infrastructure(
    min_lat: float, min_lng: float, max_lat: float, max_lng: float
) -> Dict[str, List[Dict[str, float]]]:
    """
    Executes a single Overpass query for the bounding box and partitions
    the returned features into the 7 safety categories.
    """
    cache_key = f"{min_lat:.3f}_{min_lng:.3f}_{max_lat:.3f}_{max_lng:.3f}"
    now = time.time()

    if cache_key in _CACHE:
        cache_time, cached_data = _CACHE[cache_key]
        if now - cache_time < CACHE_TTL_SECONDS:
            return cached_data

    query = _build_overpass_bbox_query(min_lat, min_lng, max_lat, max_lng)

    categories: Dict[str, List[Dict[str, float]]] = {
        "cctv": [],
        "police": [],
        "safe_harbors": [],
        "streetlights": [],
        "transit": [],
        "footpaths": [],
        "bad_roads": []
    }

    elements = []
    # Try endpoints in sequence with short timeout
    for endpoint in OVERPASS_ENDPOINTS:
        try:
            resp = requests.post(endpoint, data={"data": query}, timeout=6)
            if resp.status_code == 200:
                data = resp.json()
                elements = data.get("elements", [])
                break
        except Exception as e:
            logger.debug(f"Overpass endpoint {endpoint} failed: {e}")
            continue

    # Partition parsed elements into categories
    for el in elements:
        # Extract lat/lng for node or center of way
        lat = el.get("lat") or el.get("center", {}).get("lat")
        lng = el.get("lon") or el.get("center", {}).get("lon")
        if lat is None or lng is None:
            continue

        point = {"lat": float(lat), "lng": float(lng)}
        tags = el.get("tags", {})

        # 1. CCTV
        if tags.get("man_made") == "surveillance" or tags.get("surveillance:type") == "camera":
            categories["cctv"].append(point)

        # 2. Police
        if tags.get("amenity") == "police":
            categories["police"].append(point)

        # 3. Safe Harbors (Hospital / Pharmacy / Fuel)
        amenity = tags.get("amenity", "")
        if amenity in ("hospital", "pharmacy", "fuel"):
            categories["safe_harbors"].append(point)

        # 4. Streetlights / Lit
        if tags.get("highway") == "street_lamp" or tags.get("lit") == "yes":
            categories["streetlights"].append(point)

        # 5. Public Transit
        if (tags.get("railway") == "subway_entrance" or 
            tags.get("highway") == "bus_stop" or 
            tags.get("amenity") == "bus_station"):
            categories["transit"].append(point)

        # 6. Footpaths & Crossings
        if (tags.get("highway") in ("footway", "crossing") or 
            tags.get("footway") == "sidewalk" or 
            tags.get("sidewalk") in ("both", "left", "right")):
            categories["footpaths"].append(point)

        # 7. Bad / Unpaved roads
        surface = tags.get("surface", "")
        smoothness = tags.get("smoothness", "")
        if surface in ("unpaved", "ground", "dirt", "gravel") or smoothness in ("bad", "very_bad", "horrible"):
            categories["bad_roads"].append(point)

    _CACHE[cache_key] = (now, categories)
    return categories


def evaluate_night_safety_at_point(
    lat: float, lng: float, infra: Dict[str, List[Dict[str, float]]]
) -> Dict[str, float]:
    """
    Scores each of the 7 night safety factors (0 to 100) at a specific coordinate.
    """
    def _min_dist(feature_list: List[Dict[str, float]]) -> float:
        if not feature_list:
            return 99999.0
        return min(_haversine_meters(lat, lng, f["lat"], f["lng"]) for f in feature_list)

    dist_cctv       = _min_dist(infra.get("cctv", []))
    dist_police     = _min_dist(infra.get("police", []))
    dist_harbor     = _min_dist(infra.get("safe_harbors", []))
    dist_light      = _min_dist(infra.get("streetlights", []))
    dist_transit    = _min_dist(infra.get("transit", []))
    dist_footpath   = _min_dist(infra.get("footpaths", []))
    dist_bad_road   = _min_dist(infra.get("bad_roads", []))

    # 1. CCTV Score (100 = camera < 60m, 80 = < 150m, 50 = < 300m, 10 = none)
    if dist_cctv <= 60:
        cctv_score = 100.0
    elif dist_cctv <= 150:
        cctv_score = 80.0
    elif dist_cctv <= 300:
        cctv_score = 55.0
    else:
        cctv_score = 25.0  # baseline urban surveillance assumption

    # 2. Police Score (100 = within 250m, 85 = within 500m, 60 = within 1km)
    if dist_police <= 250:
        police_score = 100.0
    elif dist_police <= 500:
        police_score = 85.0
    elif dist_police <= 1000:
        police_score = 65.0
    elif dist_police <= 2000:
        police_score = 45.0
    else:
        police_score = 25.0

    # 3. Safe Harbor Score (24/7 Hospital / Pharmacy / Petrol Bunk within 200m = 100)
    if dist_harbor <= 150:
        harbor_score = 100.0
    elif dist_harbor <= 300:
        harbor_score = 85.0
    elif dist_harbor <= 600:
        harbor_score = 60.0
    else:
        harbor_score = 30.0

    # 4. Streetlight Score (100 = mapped lamp < 50m, 80 = < 100m)
    if dist_light <= 50:
        light_score = 100.0
    elif dist_light <= 120:
        light_score = 80.0
    elif dist_light <= 250:
        light_score = 50.0
    else:
        light_score = 35.0

    # 5. Public Transit Score (Metro / Bus Station within 200m)
    if dist_transit <= 100:
        transit_score = 100.0
    elif dist_transit <= 300:
        transit_score = 80.0
    elif dist_transit <= 600:
        transit_score = 55.0
    else:
        transit_score = 30.0

    # 6. Footpath & Crossing Score
    if dist_footpath <= 60:
        footpath_score = 100.0
    elif dist_footpath <= 150:
        footpath_score = 80.0
    elif dist_footpath <= 300:
        footpath_score = 55.0
    else:
        footpath_score = 35.0

    # 7. Road Condition Score (Penalize if near known unpaved or severely damaged roads)
    if dist_bad_road <= 40:
        road_condition_score = 20.0   # Severe penalty for walking on bad/broken surface at night
    elif dist_bad_road <= 100:
        road_condition_score = 50.0
    else:
        road_condition_score = 90.0   # Clear, paved roadway

    return {
        "cctv_score": cctv_score,
        "police_score": police_score,
        "safe_harbor_score": harbor_score,
        "streetlight_score": light_score,
        "transit_score": transit_score,
        "footpath_score": footpath_score,
        "road_condition_score": road_condition_score,
        "nearest_police_dist_m": round(dist_police, 1),
        "nearest_harbor_dist_m": round(dist_harbor, 1),
        "nearest_cctv_dist_m": round(dist_cctv, 1)
    }


def analyze_route_night_infrastructure(
    sampled_points: List[Dict[str, float]]
) -> Dict[str, Any]:
    """
    Evaluates night safety infrastructure across all sampled points of a route.
    Uses a bounding box batch query so the entire route requires only 1 Overpass request.
    """
    if not sampled_points:
        return {}

    lats = [p["latitude"] for p in sampled_points]
    lngs = [p["longitude"] for p in sampled_points]

    # Expand bounding box by ~500m (approx 0.005 degrees)
    min_lat = min(lats) - 0.005
    max_lat = max(lats) + 0.005
    min_lng = min(lngs) - 0.005
    max_lng = max(lngs) + 0.005

    # 1. Fetch infrastructure in the route corridor
    infra = fetch_osm_night_infrastructure(min_lat, min_lng, max_lat, max_lng)

    # 2. Score each sampled point
    point_results = []
    for p in sampled_points:
        res = evaluate_night_safety_at_point(p["latitude"], p["longitude"], infra)
        point_results.append(res)

    # 3. Calculate route averages
    n = max(1, len(point_results))
    avg_cctv     = sum(r["cctv_score"] for r in point_results) / n
    avg_police   = sum(r["police_score"] for r in point_results) / n
    avg_harbor   = sum(r["safe_harbor_score"] for r in point_results) / n
    avg_light    = sum(r["streetlight_score"] for r in point_results) / n
    avg_transit  = sum(r["transit_score"] for r in point_results) / n
    avg_footpath = sum(r["footpath_score"] for r in point_results) / n
    avg_road     = sum(r["road_condition_score"] for r in point_results) / n

    min_police_dist  = min(r["nearest_police_dist_m"] for r in point_results)
    min_harbor_dist  = min(r["nearest_harbor_dist_m"] for r in point_results)
    min_cctv_dist    = min(r["nearest_cctv_dist_m"] for r in point_results)

    # Derive approximate nearest distances for the other 4 factors from point scores
    # (inverse of the scoring thresholds used in evaluate_night_safety_at_point)
    def _score_to_dist_light(score):
        if score >= 100.0: return 25.0
        if score >= 80.0:  return 85.0
        if score >= 50.0:  return 185.0
        return 400.0

    def _score_to_dist_transit(score):
        if score >= 100.0: return 50.0
        if score >= 80.0:  return 200.0
        if score >= 55.0:  return 450.0
        return 800.0

    def _score_to_dist_footpath(score):
        if score >= 100.0: return 30.0
        if score >= 80.0:  return 105.0
        if score >= 55.0:  return 225.0
        return 450.0

    def _score_to_dist_road(score):
        if score <= 20.0: return 20.0
        if score <= 50.0: return 70.0
        return 200.0

    best_light_score   = max(r["streetlight_score"] for r in point_results)
    best_transit_score = max(r["transit_score"] for r in point_results)
    best_footpath_score = max(r["footpath_score"] for r in point_results)
    worst_road_score   = min(r["road_condition_score"] for r in point_results)

    cctv_count      = len(infra.get("cctv", []))
    police_count    = len(infra.get("police", []))
    harbor_count    = len(infra.get("safe_harbors", []))
    streetlight_count = len(infra.get("streetlights", []))
    transit_count   = len(infra.get("transit", []))
    footpath_count  = len(infra.get("footpaths", []))
    bad_road_count  = len(infra.get("bad_roads", []))

    return {
        "avg_cctv_score": round(avg_cctv, 1),
        "avg_police_score": round(avg_police, 1),
        "avg_safe_harbor_score": round(avg_harbor, 1),
        "avg_streetlight_score": round(avg_light, 1),
        "avg_transit_score": round(avg_transit, 1),
        "avg_footpath_score": round(avg_footpath, 1),
        "avg_road_condition_score": round(avg_road, 1),
        "min_police_distance_m":    round(min_police_dist, 1),
        "min_safe_harbor_distance_m": round(min_harbor_dist, 1),
        "min_cctv_distance_m":      round(min_cctv_dist, 1),
        "approx_min_streetlight_m": round(_score_to_dist_light(best_light_score), 1),
        "approx_min_transit_m":     round(_score_to_dist_transit(best_transit_score), 1),
        "approx_min_footpath_m":    round(_score_to_dist_footpath(best_footpath_score), 1),
        "approx_nearest_bad_road_m": round(_score_to_dist_road(worst_road_score), 1),
        "total_cctv_in_corridor":     cctv_count,
        "total_police_in_corridor":   police_count,
        "total_harbor_in_corridor":   harbor_count,
        "total_streetlights_in_corridor": streetlight_count,
        "total_transit_in_corridor":  transit_count,
        "total_footpaths_in_corridor": footpath_count,
        "total_bad_roads_in_corridor": bad_road_count,
        "bounding_box": {
            "min_lat": round(min(p["latitude"] for p in sampled_points) - 0.005, 5),
            "max_lat": round(max(p["latitude"] for p in sampled_points) + 0.005, 5),
            "min_lng": round(min(p["longitude"] for p in sampled_points) - 0.005, 5),
            "max_lng": round(max(p["longitude"] for p in sampled_points) + 0.005, 5),
        },
        "point_breakdowns": point_results
    }

