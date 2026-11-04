"""
test_api_route.py
Tests the FastAPI `/analyze-route` endpoint with Day and Night requests.
Mocks `get_routes` to return immediate sample coordinates so test executes in seconds.
"""

from unittest.mock import patch
from fastapi.testclient import TestClient
from app.main import app

client = TestClient(app)

MOCK_ROUTES = [
    {
        "route_id": "route_1_arterial",
        "distance_meters": 3500,
        "duration_seconds": 540,
        "coordinates": [
            {"latitude": 13.0067, "longitude": 80.2031},
            {"latitude": 13.0200, "longitude": 80.2125},
            {"latitude": 13.0350, "longitude": 80.2250},
            {"latitude": 13.0418, "longitude": 80.2341}
        ]
    },
    {
        "route_id": "route_2_side_road",
        "distance_meters": 3200,
        "duration_seconds": 510,
        "coordinates": [
            {"latitude": 13.0067, "longitude": 80.2031},
            {"latitude": 12.9350, "longitude": 80.2050},
            {"latitude": 13.0300, "longitude": 80.2200},
            {"latitude": 13.0418, "longitude": 80.2341}
        ]
    }
]

def test_root():
    resp = client.get("/")
    assert resp.status_code == 200
    assert resp.json()["status"] == "success"
    print("  [PASS] Root endpoint / is active.")

@patch("app.main.get_pg_pool", return_value=None)
@patch("app.main.get_routes", return_value=MOCK_ROUTES)
def test_analyze_route_day(mock_routes, mock_pool):
    payload_day = {
        "source_lat": 13.0067,
        "source_lon": 80.2031,
        "destination_lat": 13.0418,
        "destination_lon": 80.2341,
        "mode": "driving",
        "hour": 14  # Day Mode (2 PM)
    }

    resp = client.post("/analyze-route", json=payload_day)
    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["status"] == "success"
    assert data["mode"] == "day_mode"
    print(f"  [PASS] /analyze-route at hour=14 -> mode='{data['mode']}', total_routes={data['total_routes']}")

@patch("app.main.get_pg_pool", return_value=None)
@patch("app.main.get_routes", return_value=MOCK_ROUTES)
def test_analyze_route_night(mock_routes, mock_pool):
    payload_night = {
        "source_lat": 13.0067,
        "source_lon": 80.2031,
        "destination_lat": 13.0418,
        "destination_lon": 80.2341,
        "mode": "driving",
        "hour": 23  # Night Mode (11 PM)
    }

    resp = client.post("/analyze-route", json=payload_night)
    assert resp.status_code == 200, resp.text
    data = resp.json()
    assert data["status"] == "success"
    assert data["mode"] == "night_mode"
    
    first_route = data["all_routes"][0]
    night_f = first_route.get("night_factors")
    assert night_f is not None, "night_factors must be present in night_mode"
    
    print(f"  [PASS] /analyze-route at hour=23 -> mode='{data['mode']}'")
    print(f"  * Composite Safety Score: {first_route.get('composite_score')}")
    print(f"  * 11 Night Factors Output:")
    print(f"    - CCTV: {night_f.get('cctv_score')}/100")
    print(f"    - Police: {night_f.get('police_score')}/100")
    print(f"    - 24/7 Safe Harbors: {night_f.get('safe_harbor_score')}/100")
    print(f"    - Streetlights: {night_f.get('streetlight_score')}/100 (Blended: {night_f.get('blended_lighting_score')})")
    print(f"    - Transit: {night_f.get('public_transit_score')}/100")
    print(f"    - Footpaths: {night_f.get('footpath_score')}/100")
    print(f"    - Road Condition: {night_f.get('road_condition_score')}/100")
    print(f"    - Accident Blackspot: {night_f.get('accident_blackspot_score')}/100")
    print(f"    - Help Centers: {night_f.get('emergency_help_center_score')}/100")
    print(f"    - Cellular Coverage: {night_f.get('cellular_coverage_score')}/100")
    print(f"    - Night SOS Hotspot: {night_f.get('sos_hotspot_score')}/100")
    print(f"    - Blackspot Alerts: {night_f.get('blackspot_alerts')}")

if __name__ == "__main__":
    print("=" * 65)
    print("  SafeHer - FastAPI /analyze-route Day & Night Engine Test")
    print("=" * 65)
    test_root()
    test_analyze_route_day()
    test_analyze_route_night()
    print("=" * 65)
    print("  ALL TESTS PASSED SUCCESSFULLY!")
    print("=" * 65)
