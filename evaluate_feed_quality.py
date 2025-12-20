import json
import os
import glob
import statistics
import math
from collections import defaultdict
from datetime import datetime
import argparse

def load_logs(log_dir):
    logs = []
    files = glob.glob(os.path.join(log_dir, '*.json'))
    print(f"Found {len(files)} log files in {log_dir}")
    
    for f in files:
        try:
            with open(f, 'r') as reader:
                logs.append(json.load(reader))
        except Exception as e:
            print(f"Error reading {f}: {e}")
    return logs

def calculate_entropy(counts, total):
    if total == 0: return 0.0
    entropy = 0.0
    for count in counts.values():
        p = count / total
        if p > 0:
            entropy -= p * math.log2(p)
    return entropy

def analyze_reliability(logs):
    total_sessions = len(logs)
    if total_sessions == 0: return

    errors = 0
    fallbacks = 0
    pantry_durations = []
    diet_durations = []
    kitchen_durations = []
    total_durations = []

    for log in logs:
        reliability = log.get('reliability', {})
        if reliability.get('errors'):
            errors += 1
        if reliability.get('fallbacks'):
            fallbacks += 1
            
        stages = log.get('stages', {})
        p = stages.get('pantry', {}).get('duration_ms', 0)
        d = stages.get('diet', {}).get('duration_ms', 0)
        k = stages.get('kitchen', {}).get('duration_ms', 0)
        
        if p > 0: pantry_durations.append(p)
        if d > 0: diet_durations.append(d)
        if k > 0: kitchen_durations.append(k)
        if p+d+k > 0: total_durations.append(p+d+k)

    print("\n=== 1. RELIABILITY ===")
    print(f"Success Rate: {(total_sessions - errors) / total_sessions * 100:.1f}% ({total_sessions - errors}/{total_sessions})")
    print(f"Fallback Rate: {fallbacks / total_sessions * 100:.1f}%")
    
    if total_durations:
        print(f"Avg Total Latency: {statistics.mean(total_durations):.0f} ms")
        print(f"P95 Total Latency: {statistics.quantiles(total_durations, n=20)[18]:.0f} ms")
    
    if pantry_durations: print(f"Avg Pantry: {statistics.mean(pantry_durations):.0f} ms")
    if diet_durations: print(f"Avg Diet: {statistics.mean(diet_durations):.0f} ms")
    if kitchen_durations: print(f"Avg Kitchen: {statistics.mean(kitchen_durations):.0f} ms")

def analyze_diversity(logs):
    author_entropies = []
    instance_entropies = []
    
    for log in logs:
        stages = log.get('stages', {})
        kitchen = stages.get('kitchen', {})
        diversity = kitchen.get('diversity_stats', {})
        
        if not diversity: continue
        
        author_counts = diversity.get('author_counts', {})
        instance_counts = diversity.get('instance_counts', {})
        
        total_authors = sum(author_counts.values())
        total_instances = sum(instance_counts.values())
        
        if total_authors > 0:
            author_entropies.append(calculate_entropy(author_counts, total_authors))
        
        if total_instances > 0:
            instance_entropies.append(calculate_entropy(instance_counts, total_instances))

    print("\n=== 2. DIVERSITY ===")
    if author_entropies:
        print(f"Avg Author Entropy: {statistics.mean(author_entropies):.2f} (Higher is better)")
    else:
        print("No diversity stats found.")
        
    if instance_entropies:
        print(f"Avg Instance Entropy: {statistics.mean(instance_entropies):.2f}")

def analyze_relevance(logs):
    final_scores = []
    ranks = []
    
    for log in logs:
        stages = log.get('stages', {})
        kitchen = stages.get('kitchen', {})
        decisions = kitchen.get('decisions', [])
        
        for d in decisions:
            breakdown = d.get('score_breakdown', {})
            if breakdown:
                final_scores.append(breakdown.get('final_score', 0))
            
            rank = d.get('rank', -1)
            if rank != -1:
                ranks.append((rank, breakdown.get('final_score', 0)))

    print("\n=== 3. RELEVANCE ===")
    if final_scores:
        print(f"Avg Score: {statistics.mean(final_scores):.2f}")
        print(f"Max Score: {max(final_scores):.2f}")
        
    # Simple correlation check: do higher ranks (lower number) have higher scores?
    # We expect a negative correlation between Rank (1, 2, 3...) and Score (100, 90, 80...)
    # So Rank increases -> Score decreases.
    # Let's just check top 5 vs bottom 5 avg score
    if ranks:
        ranks.sort(key=lambda x: x[0])
        top_5 = [s for r, s in ranks if r <= 5]
        if top_5:
            print(f"Avg Score (Top 5): {statistics.mean(top_5):.2f}")

def analyze_yield(logs):
    pantry_outputs = []
    diet_outputs = []
    kitchen_outputs = []
    
    for log in logs:
        stages = log.get('stages', {})
        p = stages.get('pantry', {}).get('deduplicated_count', 0)
        d = stages.get('diet', {}).get('output_count', 0)
        k = stages.get('kitchen', {}).get('output_count', 0)
        
        pantry_outputs.append(p)
        diet_outputs.append(d)
        kitchen_outputs.append(k)
        
    print("\n=== 4. YIELD ===")
    if pantry_outputs:
        avg_p = statistics.mean(pantry_outputs)
        avg_d = statistics.mean(diet_outputs)
        avg_k = statistics.mean(kitchen_outputs)
        
        print(f"Funnel: Pantry({avg_p:.1f}) -> Diet({avg_d:.1f}) -> Kitchen({avg_k:.1f})")
        if avg_p > 0:
            print(f"Retention: {(avg_k / avg_p * 100):.1f}%")

def main():
    parser = argparse.ArgumentParser(description='Evaluate Feed Chef Quality Metrics')
    parser.add_argument('log_dir', nargs='?', default='feed_chef_logs', help='Directory containing JSON logs')
    args = parser.parse_args()
    
    if not os.path.exists(args.log_dir):
        print(f"Directory {args.log_dir} not found.")
        return
        
    logs = load_logs(args.log_dir)
    if not logs:
        print("No logs found.")
        return
        
    analyze_reliability(logs)
    analyze_diversity(logs)
    analyze_relevance(logs)
    analyze_yield(logs)

if __name__ == "__main__":
    main()
