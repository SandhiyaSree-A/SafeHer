from app.providers.worldpop_provider import get_population_stats

def calculate_human_presence_score(lat, lng):
    """
    Calculates a normalized 0-100 human presence score.
    Returns (score, reason_if_unavailable).
    """
    pop = get_population_stats(lat, lng)
    if pop is None:
        return None, "WorldPop data unavailable"
    
    # Logarithmic normalization so both village centers (~100-300) and dense cities (~1000+) scale smoothly
    import math
    score = min(100.0, (math.log1p(max(0, pop)) / math.log1p(1000.0)) * 100.0)
    return round(score, 1), None
