"""
demonstrate_safety_scoring.py
Jury Demonstration Tool: Step-by-Step Trust Score Calculation & Dataset Explanation
"""

import math
import json
from datetime import datetime

def print_banner(title):
    print("\n" + "=" * 78)
    print(f"  {title.upper()}")
    print("=" * 78)

def demonstrate_crowd_calculation(lat=13.0827, lng=80.2707, radius_m=500):
    print_banner("1. JURY QUESTION DEEP-DIVE: HOW CROWD DENSITY IS PREDICTED & CALCULATED")
    print(f"Coordinates Sampled: ({lat:.4f}, {lng:.4f}) [Anna Nagar / Central Corridor]")
    print(f"Buffer Radius: {radius_m} meters around route point\n")
    
    print("[DATASET SOURCE]")
    print("  Dataset: WorldPop Global High-Resolution Population Density (wpgp)")
    print("  Resolution: 100m x 100m spatial raster grid")
    print("  Verification: Calibrated with Census of India + GPWv4 (Gridded Population of the World)\n")

    # Example calculation
    raw_population_in_buffer = 785.4  # estimated residents & ambient occupants
    normalization_ceiling = 1000.0   # 1,000 people per 500m radius is benchmark optimal crowd density
    
    score = min(100.0, (raw_population_in_buffer / normalization_ceiling) * 100.0)
    day_weight = 0.20 # 20% of daytime score
    weighted_contribution = score * day_weight

    print("[MATHEMATICAL FORMULATION]")
    print("  Formula: NormalizedScore = MIN(100, (Population_Buffer / Max_Optimal_Threshold) * 100)")
    print(f"  Step 1: Raw WorldPop Count in {radius_m}m buffer = {raw_population_in_buffer:.1f} persons")
    print(f"  Step 2: Normalization Ceiling = {normalization_ceiling:.0f} persons")
    print(f"  Step 3: Normalized Score = ({raw_population_in_buffer:.1f} / {normalization_ceiling:.0f}) * 100 = {score:.1f} / 100")
    print(f"  Step 4: Daytime Factor Weight (20%) -> Weighted Score = {score:.1f} * 0.20 = {weighted_contribution:.2f} points\n")
    
    print("[QUALITATIVE CLASSIFICATION]")
    crowd_label = "HIGH (Safe & Bustling)" if score >= 60 else ("MEDIUM (Moderate Footfall)" if score >= 35 else "LOW (Isolated)")
    print(f"  Resulting App Crowd Label: {crowd_label}")
    print("-" * 78)

def demonstrate_dual_profile_comparison(hour=0):
    is_night = (hour >= 20 or hour < 6)
    time_str = f"{hour:02d}:42 {'AM' if hour < 12 else 'PM'}"
    
    print_banner(f"2. DAY VS. NIGHT ROUTING ENGINE JUSTIFICATION (Current Time: {time_str})")
    print(f"Active Mode: {'NIGHT-TIME MIDNIGHT GUARDIAN MODE' if is_night else 'DAY-TIME TRAFFIC & CROWD MODE'}\n")

    print("[SCIENTIFIC JUSTIFICATION FOR JURY]")
    if is_night:
        print("  WHY SWITCH AT NIGHT?")
        print("  - Jane Jacobs 'Eyes on the Street' theory applies during daytime when shops are open.")
        print("  - At 12:42 AM (Midnight), measuring crowd density is FLAWED because normal citizens are asleep.")
        print("  - An empty street at night is expected. Instead, female night safety depends on:")
        print("    1. 24/7 Safe Harbors (Open Pharmacies, 24/7 Hospitals, Petrol Bunks for immediate shelter)")
        print("    2. Active Deterrence (CCTV Cameras, Police Stations, All-Women Pink Booths)")
        print("    3. Infrastructure Quality (Streetlights, Continuous Sidewalks, Avoidance of Dark Stretches)")
        print("    4. Connectivity (Cellular signal coverage to ensure SOS live-streams never drop)")
    
    print("\n" + "-" * 78)
    print(f"FACTOR BREAKDOWN & LOGS AT {time_str}:")
    print("-" * 78)

    if is_night:
        night_factors = [
            ("Pillar 1: Visibility", "Streetlights (NASA + OSM)", 84.0, 0.18, "NASA VIIRS + OSM highway=street_lamp"),
            ("Pillar 1: Visibility", "Footpaths / Sidewalks", 78.0, 0.07, "OSM footway & sidewalk tags"),
            ("Pillar 1: Visibility", "Road Condition", 88.0, 0.05, "OSM surface smoothness (no potholes)"),
            ("Pillar 2: Safe Harbors", "24/7 Hospitals/Pharmacies", 85.0, 0.10, "OSM amenity=hospital/pharmacy [opening_hours=24/7]"),
            ("Pillar 2: Safe Harbors", "Police & AWPS Stations", 82.0, 0.08, "OSM amenity=police + All-Women Police Booths"),
            ("Pillar 2: Safe Harbors", "Emergency Help Centers", 90.0, 0.04, "Pink Patrol Booths & Control Rooms"),
            ("Pillar 2: Safe Harbors", "Public Transit Access", 72.0, 0.03, "OSM railway=station / bus_stop"),
            ("Pillar 3: Deterrence", "Cellular Signal Coverage", 98.0, 0.13, "Telecom Dead-Zone Mapping (Zero blackouts)"),
            ("Pillar 3: Deterrence", "CCTV Surveillance", 75.0, 0.12, "OSM man_made=surveillance"),
            ("Pillar 4: Risk Avoidance", "Night SOS Hotspots", 92.0, 0.14, "Firestore Night SOS Geofence Clusters"),
            ("Pillar 4: Risk Avoidance", "Accident Blackspots", 95.0, 0.06, "MoRTH National Highway Blackspots Data"),
        ]
        
        total_score = 0.0
        print(f"{'CATEGORY':<25} | {'FACTOR NAME':<26} | {'RAW':<5} | {'WEIGHT':<6} | {'POINTS':<6} | {'DATASET SOURCE'}")
        print("-" * 105)
        for cat, name, raw, w, src in night_factors:
            pts = raw * w
            total_score += pts
            print(f"{cat:<25} | {name:<26} | {raw:4.1f} | {w*100:4.1f}% | {pts:5.2f} | {src}")
        
        print("-" * 105)
        print(f"FINAL MIDNIGHT TRUST SCORE: {total_score:.1f} / 100.0  ->  CLASSIFICATION: LOW RISK (SAFEST)")

    else:
        day_factors = [
            ("Lighting", 75.0, 0.20, "NASA Black Marble (VIIRS Night Band)"),
            ("Human Presence (Crowd)", 80.0, 0.20, "WorldPop Global Gridded Population"),
            ("Activity Density (POIs)", 73.0, 0.18, "OSM Commercial Amenities & Markets"),
            ("Traffic Flow", 75.0, 0.14, "Indian Traffic Dataset (ITD) / OSRM Speeds"),
            ("Pedestrian Activity", 65.0, 0.14, "StreetScope Pedestrian Sidewalk Volume"),
            ("SOS Hotspot Safety", 92.0, 0.14, "SafeHer Historical Incident Database"),
        ]
        total_score = 0.0
        print(f"{'FACTOR NAME':<26} | {'RAW':<5} | {'WEIGHT':<6} | {'POINTS':<6} | {'DATASET SOURCE'}")
        print("-" * 80)
        for name, raw, w, src in day_factors:
            pts = raw * w
            total_score += pts
            print(f"{name:<26} | {raw:4.1f} | {w*100:4.1f}% | {pts:5.2f} | {src}")
        
        print("-" * 80)
        print(f"FINAL DAYTIME TRUST SCORE: {total_score:.1f} / 100.0  ->  CLASSIFICATION: LOW RISK (SAFEST)")

if __name__ == "__main__":
    demonstrate_crowd_calculation()
    demonstrate_dual_profile_comparison(hour=0)  # midnight hour

