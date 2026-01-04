#!/usr/bin/env python3
"""
More Like This Feature - Similarity Analysis Tool

This script parses Android logcat output from the "More Like This" feature
to analyze similarity calculations and validate the algorithm's behavior.

Usage:
    # Capture logs from connected device
    adb logcat -s FeedChef_Sim:D | python analyze_more_like_this.py
    
    # Or analyze a saved log file
    python analyze_more_like_this.py --input logcat_output.txt
    
    # Generate markdown report
    python analyze_more_like_this.py --input logcat_output.txt --report

Author: Moshidon Feed Chef Team
Version: 1.0.0
"""

import argparse
import re
import sys
import json
from collections import defaultdict
from dataclasses import dataclass, field
from datetime import datetime
from typing import List, Dict, Optional, Tuple
import statistics


@dataclass
class SimilarityMatch:
    """Represents a single similarity match from the logs."""
    source_id: str
    candidate_id: str
    total_score: float
    hashtag_raw: float  # Raw Jaccard before weight
    hashtag_weighted: float  # After weight applied
    text_raw: float  # Raw cosine before weight
    text_weighted: float  # After weight applied
    author_match: float  # 0.0 or 1.0
    timestamp: Optional[datetime] = None
    
    @property
    def dominant_component(self) -> str:
        """Returns which component contributed most to the final score."""
        components = {
            'hashtag': self.hashtag_weighted,
            'text': self.text_weighted,
            'author': self.author_match * 0.2  # Assuming weight 0.2
        }
        return max(components, key=components.get)
    
    @property
    def is_author_inflated(self) -> bool:
        """Check if author match is dominating the score (potential spam)."""
        # If author match contributes more than text+hashtag combined
        author_contribution = self.author_match * 0.2
        other_contribution = self.hashtag_weighted + self.text_weighted
        return author_contribution > other_contribution and self.total_score > 0.15


@dataclass
class AnalysisResults:
    """Container for all analysis results."""
    matches: List[SimilarityMatch] = field(default_factory=list)
    total_matches: int = 0
    
    # Score distribution
    score_mean: float = 0.0
    score_median: float = 0.0
    score_std: float = 0.0
    score_min: float = 0.0
    score_max: float = 0.0
    score_p25: float = 0.0
    score_p75: float = 0.0
    score_p90: float = 0.0
    
    # Component contribution
    avg_hashtag_contribution: float = 0.0
    avg_text_contribution: float = 0.0
    avg_author_contribution: float = 0.0
    
    # Scenario validation
    scenario_a_count: int = 0  # Hashtag-dominant matches
    scenario_b_count: int = 0  # Text-dominant matches (no hashtags)
    scenario_c_count: int = 0  # Author-inflated matches (potential spam)
    
    # Unique IDs
    unique_sources: int = 0
    unique_candidates: int = 0


# Regex pattern for parsing FeedChef_Sim logs
# Format: MATCH [source_id] vs [candidate_id] | Total: X.XXX | Tags(X.XX): X.XXX | Text(X.XX): X.XXX | Auth: X.X
LOG_PATTERN = re.compile(
    r'MATCH \[([^\]]+)\] vs \[([^\]]+)\] \| '
    r'Total: ([\d.]+) \| '
    r'Tags\(([\d.]+)\): ([\d.]+) \| '
    r'Text\(([\d.]+)\): ([\d.]+) \| '
    r'Auth: ([\d.]+)'
)

# Pattern for extracting timestamp from logcat line
TIMESTAMP_PATTERN = re.compile(r'^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})')


def parse_log_line(line: str) -> Optional[SimilarityMatch]:
    """Parse a single log line and extract similarity match data."""
    match = LOG_PATTERN.search(line)
    if not match:
        return None
    
    # Extract timestamp if present
    timestamp = None
    ts_match = TIMESTAMP_PATTERN.match(line)
    if ts_match:
        try:
            # Parse Android logcat timestamp (assumes current year)
            ts_str = ts_match.group(1)
            timestamp = datetime.strptime(ts_str, '%m-%d %H:%M:%S.%f')
            timestamp = timestamp.replace(year=datetime.now().year)
        except ValueError:
            pass
    
    return SimilarityMatch(
        source_id=match.group(1),
        candidate_id=match.group(2),
        total_score=float(match.group(3)),
        hashtag_raw=float(match.group(4)),
        hashtag_weighted=float(match.group(5)),
        text_raw=float(match.group(6)),
        text_weighted=float(match.group(7)),
        author_match=float(match.group(8)),
        timestamp=timestamp
    )


def analyze_matches(matches: List[SimilarityMatch]) -> AnalysisResults:
    """Perform statistical analysis on collected matches."""
    results = AnalysisResults()
    results.matches = matches
    results.total_matches = len(matches)
    
    if not matches:
        return results
    
    # Extract scores
    scores = [m.total_score for m in matches]
    hashtag_contribs = [m.hashtag_weighted for m in matches]
    text_contribs = [m.text_weighted for m in matches]
    author_contribs = [m.author_match * 0.2 for m in matches]  # Weight 0.2
    
    # Score distribution
    results.score_mean = statistics.mean(scores)
    results.score_median = statistics.median(scores)
    results.score_std = statistics.stdev(scores) if len(scores) > 1 else 0.0
    results.score_min = min(scores)
    results.score_max = max(scores)
    
    # Percentiles
    sorted_scores = sorted(scores)
    n = len(sorted_scores)
    results.score_p25 = sorted_scores[int(n * 0.25)]
    results.score_p75 = sorted_scores[int(n * 0.75)]
    results.score_p90 = sorted_scores[int(n * 0.90)]
    
    # Component contributions
    results.avg_hashtag_contribution = statistics.mean(hashtag_contribs)
    results.avg_text_contribution = statistics.mean(text_contribs)
    results.avg_author_contribution = statistics.mean(author_contribs)
    
    # Scenario validation
    for match in matches:
        # Scenario A: Hashtag-dominant (tags > text)
        if match.hashtag_weighted > match.text_weighted and match.hashtag_weighted > 0.01:
            results.scenario_a_count += 1
        
        # Scenario B: Text-dominant with no hashtags
        if match.hashtag_raw == 0.0 and match.text_weighted > 0.05:
            results.scenario_b_count += 1
        
        # Scenario C: Author-inflated
        if match.is_author_inflated:
            results.scenario_c_count += 1
    
    # Unique IDs
    results.unique_sources = len(set(m.source_id for m in matches))
    results.unique_candidates = len(set(m.candidate_id for m in matches))
    
    return results


def generate_histogram(values: List[float], bins: int = 10, width: int = 40) -> str:
    """Generate a simple ASCII histogram."""
    if not values:
        return "No data"
    
    min_val, max_val = min(values), max(values)
    if min_val == max_val:
        return f"All values = {min_val:.3f}"
    
    bin_width = (max_val - min_val) / bins
    bin_counts = [0] * bins
    
    for v in values:
        bin_idx = min(int((v - min_val) / bin_width), bins - 1)
        bin_counts[bin_idx] += 1
    
    max_count = max(bin_counts)
    lines = []
    
    for i in range(bins):
        bin_start = min_val + i * bin_width
        bin_end = bin_start + bin_width
        bar_len = int((bin_counts[i] / max_count) * width) if max_count > 0 else 0
        bar = '█' * bar_len
        lines.append(f"  {bin_start:6.3f}-{bin_end:6.3f} │{bar} ({bin_counts[i]})")
    
    return '\n'.join(lines)


def print_console_report(results: AnalysisResults):
    """Print analysis results to console."""
    print("\n" + "=" * 70)
    print("  MORE LIKE THIS - SIMILARITY ANALYSIS REPORT")
    print("=" * 70)
    
    print(f"\n📊 SUMMARY")
    print(f"  Total matches analyzed: {results.total_matches}")
    print(f"  Unique source posts:    {results.unique_sources}")
    print(f"  Unique candidates:      {results.unique_candidates}")
    
    print(f"\n📈 SCORE DISTRIBUTION")
    print(f"  Mean:   {results.score_mean:.4f}")
    print(f"  Median: {results.score_median:.4f}")
    print(f"  StdDev: {results.score_std:.4f}")
    print(f"  Min:    {results.score_min:.4f}")
    print(f"  Max:    {results.score_max:.4f}")
    print(f"  P25:    {results.score_p25:.4f}")
    print(f"  P75:    {results.score_p75:.4f}")
    print(f"  P90:    {results.score_p90:.4f}")
    
    if results.matches:
        print(f"\n  Histogram:")
        print(generate_histogram([m.total_score for m in results.matches]))
    
    print(f"\n🧩 COMPONENT CONTRIBUTIONS (Average)")
    total_contrib = (results.avg_hashtag_contribution + 
                     results.avg_text_contribution + 
                     results.avg_author_contribution)
    
    if total_contrib > 0:
        h_pct = (results.avg_hashtag_contribution / total_contrib) * 100
        t_pct = (results.avg_text_contribution / total_contrib) * 100
        a_pct = (results.avg_author_contribution / total_contrib) * 100
    else:
        h_pct = t_pct = a_pct = 0
    
    print(f"  Hashtag: {results.avg_hashtag_contribution:.4f} ({h_pct:.1f}%)")
    print(f"  Text:    {results.avg_text_contribution:.4f} ({t_pct:.1f}%)")
    print(f"  Author:  {results.avg_author_contribution:.4f} ({a_pct:.1f}%)")
    
    print(f"\n🎯 SCENARIO VALIDATION")
    if results.total_matches > 0:
        print(f"  Cenário A (Hashtag Forte):     {results.scenario_a_count} "
              f"({results.scenario_a_count/results.total_matches*100:.1f}%)")
        print(f"  Cenário B (Rant Sem Tags):     {results.scenario_b_count} "
              f"({results.scenario_b_count/results.total_matches*100:.1f}%)")
        print(f"  Cenário C (Spam do Autor):     {results.scenario_c_count} "
              f"({results.scenario_c_count/results.total_matches*100:.1f}%)")
        
        # Warnings
        if results.scenario_c_count > results.total_matches * 0.1:
            print(f"\n  ⚠️  WARNING: {results.scenario_c_count} matches may be author-inflated spam!")
            print(f"      Consider reducing WEIGHT_AUTHOR from 0.2 to 0.1")
    
    # Recommendations
    print(f"\n💡 RECOMMENDATIONS")
    if results.score_median < 0.15:
        print("  • Score distribution is low. Consider reducing THRESHOLD to 0.12")
    if results.avg_hashtag_contribution < 0.01:
        print("  • Hashtags rarely contributing. This is expected on Mastodon.")
    if results.avg_author_contribution > results.avg_text_contribution:
        print("  • Author weight may be too high. Consider W_AUTHOR=0.1, W_TEXT=0.8")
    if results.total_matches == 0:
        print("  • No matches found! Ensure DEBUG mode is enabled and FeedChef_Sim logs are present.")
    
    print("\n" + "=" * 70)


def generate_markdown_report(results: AnalysisResults) -> str:
    """Generate a detailed Markdown report."""
    lines = []
    timestamp = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    
    lines.append("# More Like This - Similarity Analysis Report")
    lines.append(f"\n**Generated:** {timestamp}")
    lines.append(f"\n**Total Matches Analyzed:** {results.total_matches}")
    
    lines.append("\n## 1. Executive Summary")
    lines.append("\n| Metric | Value |")
    lines.append("|--------|-------|")
    lines.append(f"| Total Matches | {results.total_matches} |")
    lines.append(f"| Unique Sources | {results.unique_sources} |")
    lines.append(f"| Unique Candidates | {results.unique_candidates} |")
    lines.append(f"| Score Mean | {results.score_mean:.4f} |")
    lines.append(f"| Score Median | {results.score_median:.4f} |")
    
    lines.append("\n## 2. Score Distribution")
    lines.append("\n| Percentile | Score |")
    lines.append("|------------|-------|")
    lines.append(f"| Min | {results.score_min:.4f} |")
    lines.append(f"| P25 | {results.score_p25:.4f} |")
    lines.append(f"| Median (P50) | {results.score_median:.4f} |")
    lines.append(f"| P75 | {results.score_p75:.4f} |")
    lines.append(f"| P90 | {results.score_p90:.4f} |")
    lines.append(f"| Max | {results.score_max:.4f} |")
    lines.append(f"| StdDev | {results.score_std:.4f} |")
    
    if results.matches:
        lines.append("\n### Histogram")
        lines.append("\n```")
        lines.append(generate_histogram([m.total_score for m in results.matches]))
        lines.append("```")
    
    lines.append("\n## 3. Component Contribution Analysis")
    
    total_contrib = (results.avg_hashtag_contribution + 
                     results.avg_text_contribution + 
                     results.avg_author_contribution)
    
    if total_contrib > 0:
        h_pct = (results.avg_hashtag_contribution / total_contrib) * 100
        t_pct = (results.avg_text_contribution / total_contrib) * 100
        a_pct = (results.avg_author_contribution / total_contrib) * 100
    else:
        h_pct = t_pct = a_pct = 0
    
    lines.append("\n| Component | Avg Contribution | % of Total |")
    lines.append("|-----------|------------------|------------|")
    lines.append(f"| Hashtag (W=0.1) | {results.avg_hashtag_contribution:.4f} | {h_pct:.1f}% |")
    lines.append(f"| Text (W=0.7) | {results.avg_text_contribution:.4f} | {t_pct:.1f}% |")
    lines.append(f"| Author (W=0.2) | {results.avg_author_contribution:.4f} | {a_pct:.1f}% |")
    
    lines.append("\n### Current Weights vs Protocol")
    lines.append("\n| Component | Current | Protocol |")
    lines.append("|-----------|---------|----------|")
    lines.append("| Hashtag | 0.1 | 0.3 |")
    lines.append("| Text | 0.7 | 0.5 |")
    lines.append("| Author | 0.2 | 0.2 |")
    
    lines.append("\n## 4. Scenario Validation")
    
    if results.total_matches > 0:
        a_pct = results.scenario_a_count / results.total_matches * 100
        b_pct = results.scenario_b_count / results.total_matches * 100
        c_pct = results.scenario_c_count / results.total_matches * 100
    else:
        a_pct = b_pct = c_pct = 0
    
    lines.append("\n| Scenario | Description | Count | % |")
    lines.append("|----------|-------------|-------|---|")
    lines.append(f"| A - Hashtag Forte | Tags dominate score | {results.scenario_a_count} | {a_pct:.1f}% |")
    lines.append(f"| B - Rant Sem Tags | Text saves with no tags | {results.scenario_b_count} | {b_pct:.1f}% |")
    lines.append(f"| C - Spam do Autor | Author inflates score | {results.scenario_c_count} | {c_pct:.1f}% |")
    
    # Scenario analysis
    lines.append("\n### Scenario Analysis")
    
    if results.scenario_a_count == 0 and results.total_matches > 0:
        lines.append("\n- **Cenário A:** No hashtag-dominant matches found. This is expected since "
                     "WEIGHT_HASHTAG=0.1 is low and hashtags are rarely used on Mastodon.")
    
    if results.scenario_b_count > results.total_matches * 0.5:
        lines.append(f"\n- **Cenário B:** {b_pct:.1f}% of matches are text-dominant without tags. "
                     "The TF-IDF component is working as expected.")
    
    if results.scenario_c_count > results.total_matches * 0.1:
        lines.append(f"\n- **⚠️ Cenário C WARNING:** {c_pct:.1f}% of matches may be author-inflated. "
                     "Consider reducing W_AUTHOR from 0.2 to 0.1.")
    
    lines.append("\n## 5. Diagnostic Guide")
    lines.append("\n| Symptom | Diagnosis | Recommended Adjustment |")
    lines.append("|---------|-----------|------------------------|")
    lines.append("| Posts do mesmo autor irrelevantes | W_AUTHOR too high | W_AUTHOR → 0.1, W_TEXT → 0.8 |")
    lines.append("| Posts com mesma hashtag mas texto diferente | W_TAG too high | W_TAG → 0.05, W_TEXT → 0.75 |")
    lines.append("| Feed quase vazio | Threshold too aggressive | THRESHOLD → 0.12 or 0.10 |")
    lines.append("| Posts com palavras comuns (the, is) | TF-IDF dirty | Improve StopList in TextProcessor |")
    
    lines.append("\n## 6. Recommendations")
    
    recommendations = []
    
    if results.score_median < 0.15:
        recommendations.append("- **Lower Threshold:** Score distribution is low. "
                               "Consider reducing similarity threshold from 0.15 to 0.12.")
    
    if results.avg_author_contribution > results.avg_text_contribution:
        recommendations.append("- **Reduce Author Weight:** Author component is dominating. "
                               "Set W_AUTHOR=0.1, W_TEXT=0.8.")
    
    if results.scenario_c_count > 0:
        recommendations.append(f"- **Watch for Spam:** {results.scenario_c_count} matches may be "
                               "author-inflated false positives.")
    
    if 0.15 <= results.score_median <= 0.25:
        recommendations.append("- **Configuration OK:** Most legitimate matches are in the 0.15-0.25 "
                               "range. Current configuration (0.1, 0.7, 0.2) appears optimal.")
    
    if not recommendations:
        recommendations.append("- No specific recommendations. Continue monitoring.")
    
    for rec in recommendations:
        lines.append(rec)
    
    lines.append("\n## 7. Raw Data Sample")
    
    if results.matches:
        lines.append("\n### Top 10 Highest Scoring Matches")
        lines.append("\n| Source | Candidate | Total | Hash | Text | Auth |")
        lines.append("|--------|-----------|-------|------|------|------|")
        
        top_matches = sorted(results.matches, key=lambda m: m.total_score, reverse=True)[:10]
        for m in top_matches:
            lines.append(f"| {m.source_id} | {m.candidate_id} | {m.total_score:.3f} | "
                         f"{m.hashtag_weighted:.3f} | {m.text_weighted:.3f} | {m.author_match:.1f} |")
    
    lines.append("\n---")
    lines.append("\n*Report generated by analyze_more_like_this.py*")
    
    return '\n'.join(lines)


def main():
    parser = argparse.ArgumentParser(
        description="Analyze More Like This similarity calculations from Android logs"
    )
    parser.add_argument(
        '--input', '-i',
        type=str,
        help='Input log file (default: read from stdin)'
    )
    parser.add_argument(
        '--output', '-o',
        type=str,
        help='Output file for JSON data'
    )
    parser.add_argument(
        '--report', '-r',
        action='store_true',
        help='Generate Markdown report'
    )
    parser.add_argument(
        '--report-file',
        type=str,
        default='MORE_LIKE_THIS_ANALYSIS_RESULTS.md',
        help='Output file for Markdown report'
    )
    parser.add_argument(
        '--quiet', '-q',
        action='store_true',
        help='Suppress console output'
    )
    
    args = parser.parse_args()
    
    # Read input
    if args.input:
        try:
            with open(args.input, 'r', encoding='utf-8') as f:
                lines = f.readlines()
        except FileNotFoundError:
            print(f"Error: File not found: {args.input}", file=sys.stderr)
            sys.exit(1)
    else:
        print("Reading from stdin (pipe logcat output or use --input)...", file=sys.stderr)
        lines = sys.stdin.readlines()
    
    # Parse logs
    matches = []
    for line in lines:
        match = parse_log_line(line)
        if match:
            matches.append(match)
    
    if not matches and not args.quiet:
        print("\n⚠️  No FeedChef_Sim matches found in input!", file=sys.stderr)
        print("    Make sure to:", file=sys.stderr)
        print("    1. Enable DEBUG mode in the app", file=sys.stderr)
        print("    2. Use 'More Like This' feature on some posts", file=sys.stderr)
        print("    3. Filter logs with: adb logcat -s FeedChef_Sim:D", file=sys.stderr)
    
    # Analyze
    results = analyze_matches(matches)
    
    # Output results
    if not args.quiet:
        print_console_report(results)
    
    # Save JSON if requested
    if args.output:
        data = {
            'total_matches': results.total_matches,
            'score_stats': {
                'mean': results.score_mean,
                'median': results.score_median,
                'std': results.score_std,
                'min': results.score_min,
                'max': results.score_max,
                'p25': results.score_p25,
                'p75': results.score_p75,
                'p90': results.score_p90,
            },
            'component_contributions': {
                'hashtag': results.avg_hashtag_contribution,
                'text': results.avg_text_contribution,
                'author': results.avg_author_contribution,
            },
            'scenario_counts': {
                'a_hashtag_forte': results.scenario_a_count,
                'b_rant_sem_tags': results.scenario_b_count,
                'c_spam_autor': results.scenario_c_count,
            },
            'matches': [
                {
                    'source': m.source_id,
                    'candidate': m.candidate_id,
                    'total': m.total_score,
                    'hashtag_raw': m.hashtag_raw,
                    'hashtag_weighted': m.hashtag_weighted,
                    'text_raw': m.text_raw,
                    'text_weighted': m.text_weighted,
                    'author': m.author_match,
                }
                for m in matches
            ]
        }
        
        with open(args.output, 'w', encoding='utf-8') as f:
            json.dump(data, f, indent=2)
        
        if not args.quiet:
            print(f"\n✅ JSON data saved to: {args.output}")
    
    # Generate Markdown report if requested
    if args.report:
        report = generate_markdown_report(results)
        with open(args.report_file, 'w', encoding='utf-8') as f:
            f.write(report)
        
        if not args.quiet:
            print(f"✅ Markdown report saved to: {args.report_file}")
    
    return 0 if results.total_matches > 0 else 1


if __name__ == '__main__':
    sys.exit(main())
