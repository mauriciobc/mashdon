import json
import os
import glob
import statistics
from collections import defaultdict

LOG_DIR = 'feed_chef_logs'

def load_logs(log_dir):
    logs = []
    files = glob.glob(os.path.join(log_dir, '*.json'))
    print(f"Found {len(files)} log files.")
    
    for f in files:
        try:
            with open(f, 'r') as reader:
                logs.append(json.load(reader))
        except Exception as e:
            print(f"Error reading {f}: {e}")
    return logs

def analyze_efficiency(logs):
    durations = []
    fetched = []
    
    for log in logs:
        stages = log.get('stages', {})
        pantry = stages.get('pantry', {})
        
        if 'duration_ms' in pantry:
            durations.append(pantry['duration_ms'])
        if 'fetched_count' in pantry:
            fetched.append(pantry['fetched_count'])
            
    print("\n--- Efficiency Metrics ---")
    if durations:
        print(f"Avg Pantry Duration: {statistics.mean(durations):.2f} ms")
        print(f"Max Pantry Duration: {max(durations)} ms")
    if fetched:
        print(f"Avg Items Fetched: {statistics.mean(fetched):.2f}")

def analyze_pipeline(logs):
    diet_ratios = []
    kitchen_ratios = []
    
    for log in logs:
        stages = log.get('stages', {})
        diet = stages.get('diet', {})
        kitchen = stages.get('kitchen', {})
        
        d_in = diet.get('input_count', 0)
        d_out = diet.get('output_count', 0)
        if d_in > 0:
            diet_ratios.append(d_out / d_in)
            
        k_in = kitchen.get('input_count', 0)
        k_out = kitchen.get('output_count', 0)
        if k_in > 0:
            kitchen_ratios.append(k_out / k_in)
            
    print("\n--- Pipeline Retention Rates ---")
    if diet_ratios:
        print(f"Avg Diet Retention: {statistics.mean(diet_ratios)*100:.1f}%")
    if kitchen_ratios:
        print(f"Avg Kitchen Retention: {statistics.mean(kitchen_ratios)*100:.1f}%")

def analyze_scores(logs):
    final_scores = []
    freshness_factors = []
    sentiment_boosts = []
    trend_boosts = []
    
    for log in logs:
        stages = log.get('stages', {})
        kitchen = stages.get('kitchen', {})
        decisions = kitchen.get('decisions', [])
        
        for d in decisions:
            breakdown = d.get('score_breakdown', {})
            if not breakdown: continue
            
            final_scores.append(breakdown.get('final_score', 0))
            
            fresh = breakdown.get('freshness_factor')
            if fresh is not None: freshness_factors.append(fresh)
            
            sent = breakdown.get('sentiment_boost')
            if sent is not None: sentiment_boosts.append(sent)
            
            trend = breakdown.get('trend_boost')
            if trend is not None: trend_boosts.append(trend)
            
    print("\n--- Scoring Analysis ---")
    if final_scores:
        print(f"Avg Final Score: {statistics.mean(final_scores):.2f}")
        print(f"Median Final Score: {statistics.median(final_scores):.2f}")
        print(f"Max Final Score: {max(final_scores):.2f}")
        
    if freshness_factors:
        print(f"Avg Freshness Factor: {statistics.mean(freshness_factors):.2f}")
    if sentiment_boosts:
        print(f"Avg Sentiment Boost: {statistics.mean(sentiment_boosts):.2f}")
    if trend_boosts:
        print(f"Avg Trend Boost: {statistics.mean(trend_boosts):.2f}")

def main():
    if not os.path.exists(LOG_DIR):
        print(f"Directory {LOG_DIR} not found.")
        return
        
    logs = load_logs(LOG_DIR)
    if not logs:
        print("No logs found.")
        return
        
    analyze_efficiency(logs)
    analyze_pipeline(logs)
    analyze_scores(logs)

if __name__ == "__main__":
    main()
