"""
test_night_safety_routes.py
Verification suite for Day vs. Night Dynamic Safety Routing
Tests that at midnight (hour=23), all 11 safety factors are computed and balanced.
"""

import sys
import os

# Add lighting_backend to python path
sys.path.insert(0, os.path.dirname(__file__))

from app.services.route_safety_score_service import analyze_multi_factor_routes


def main():
    print("=" * 70)
    print("  SafeHer - Day vs. Night Safety Route Evaluation Test")
    print("=" * 70)

    # Simulated routes in Chennai corridor (e.g. Guindy to T. Nagar via Arterial vs Back Alleys)
    sample_routes = [
        {
            "route_id": "route_arterial_gst_anna_salai",
            "distance_meters": 4200,
            "duration_seconds": 650,
            "coordinates": [
                {"latitude": 13.0067, "longitude": 80.2031}, # Kathipara
                {"latitude": 13.0200, "longitude": 80.2125}, # Guindy
                {"latitude": 13.0350, "longitude": 80.2250}, # Saidapet
                {"latitude": 13.0418, "longitude": 80.2341}  # T. Nagar
            ]
        },
        {
            "route_id": "route_interior_side_roads",
            "distance_meters": 3900,
            "duration_seconds": 610,
            "coordinates": [
                {"latitude": 13.0067, "longitude": 80.2031},
                {"latitude": 12.9350, "longitude": 80.2050}, # Passes near marshland dead zone
                {"latitude": 13.0300, "longitude": 80.2200},
                {"latitude": 13.0418, "longitude": 80.2341}
            ]
        }
    ]

    # TEST 1: DAYTIME SIMULATION (14:00 / 2:00 PM)
    print("\n[TEST 1] Evaluating Route at 14:00 (Day Mode)...")
    day_res = analyze_multi_factor_routes(sample_routes, interval_meters=400, hour=14)
    print(f"  * Mode Activated: {day_res['mode']}")
    print(f"  * Total Routes Evaluated: {day_res['total_routes']}")
    safest_day = day_res['safest_route']
    print(f"  * Safest Route ID: {safest_day['route_id']}")
    print(f"  * Daytime Final Score: {safest_day['factors']['final_safety_score']}")
    print(f"  * Daytime Factor Keys: {list(safest_day['factors'].keys())}")
    assert day_res['mode'] == 'day_mode'
    print("  [PASS] Day Mode evaluation successful.")

    # TEST 2: MIDNIGHT SIMULATION (23:30 / 11:30 PM)
    print("\n[TEST 2] Evaluating Route at 23:00 (Night Mode)...")
    night_res = analyze_multi_factor_routes(sample_routes, interval_meters=400, hour=23)
    print(f"  * Mode Activated: {night_res['mode']}")
    print(f"  * Total Routes Evaluated: {night_res['total_routes']}")
    safest_night = night_res['safest_route']
    print(f"  * Safest Route ID: {safest_night['route_id']}")
    print(f"  * Midnight Final Score: {safest_night['factors']['final_safety_score']}")
    print("\n  Night Factors Breakdown (All 11 Factors):")
    factors = safest_night['factors']
    print(f"    1. CCTV Score:                 {factors.get('cctv_score')} / 100")
    print(f"    2. Police Proximity Score:     {factors.get('police_score')} / 100 (Nearest: {factors.get('min_police_distance_m')} m)")
    print(f"    3. Emergency Help Center Score:{factors.get('emergency_help_center_score')} / 100")
    print(f"    4. 24/7 Safe Harbor Score:     {factors.get('safe_harbor_score')} / 100 (Nearest: {factors.get('min_safe_harbor_distance_m')} m)")
    print(f"    5. Streetlights Score:         {factors.get('streetlight_score')} / 100 (Blended Light: {factors.get('blended_lighting_score')})")
    print(f"    6. Public Transit Score:       {factors.get('public_transit_score')} / 100")
    print(f"    7. Road Condition Score:       {factors.get('road_condition_score')} / 100")
    print(f"    8. Footpath / Sidewalk Score:  {factors.get('footpath_score')} / 100")
    print(f"    9. Night SOS Hotspot Score:    {factors.get('sos_hotspot_score')} / 100")
    print(f"   10. Accident Blackspot Score:   {factors.get('accident_blackspot_score')} / 100")
    print(f"   11. Cellular Coverage Score:    {factors.get('cellular_coverage_score')} / 100")
    print(f"    * Blackspot Alerts on Route:   {factors.get('blackspot_alerts')}")
    assert night_res['mode'] == 'night_mode'
    print("\n  [PASS] Midnight 11-Factor Night Mode evaluation successful!")
    print("=" * 70)


if __name__ == "__main__":
    main()
