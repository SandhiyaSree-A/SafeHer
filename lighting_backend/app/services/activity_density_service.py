from app.providers.osm_activity_provider import get_activity_density

def calculate_activity_density_score(lat, lng):
    """
    Calculates a normalized 0-100 activity density score.
    Returns (score, reason_if_unavailable).
    """
    count = get_activity_density(lat, lng)
    if count is None:
        return None, "Overpass OSM data unavailable"
    
    # Logarithmic normalization so village markets/shops (3-8 POIs) aren't crushed to near-zero
    import math
    score = min(100.0, (math.log1p(max(0, count)) / math.log1p(20.0)) * 100.0)
    return round(score, 1), None
