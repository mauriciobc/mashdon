#!/usr/bin/env python3
"""
Analyze "More Like This" Analytics Sessions

This script parses Android logcat output to extract and aggregate
metrics from "More Like This" (MLT) feature sessions.

Usage:
    # Capture logs first:
    adb logcat -d | grep "MLT_Analytics" > mlt_logs.txt
    
    # Then analyze:
    python analyze_mlt_sessions.py mlt_logs.txt
    
    # Or pipe directly:
    adb logcat -d | grep "MLT_Analytics" | python analyze_mlt_sessions.py

Output:
    - Session count
    - Average CTR (Click-Through Rate)
    - Average engagement rate
    - Session duration statistics
    - Detailed per-session breakdown

Author: Moshidon Feed Chef Team
Date: January 2025
"""

import sys
import re
from dataclasses import dataclass
from typing import List, Optional
from statistics import mean, median, stdev


@dataclass
class MLTSession:
    """Represents a single "More Like This" analytics session."""
    source_id: str
    duration_seconds: float
    impressions: int
    clicks: int
    ctr_percent: float
    engagements: int
    engagement_rate_percent: float
    clicked_posts: List[str] = None
    engaged_posts: List[str] = None
    
    def __post_init__(self):
        if self.clicked_posts is None:
            self.clicked_posts = []
        if self.engaged_posts is None:
            self.engaged_posts = []


def parse_session_line(line: str) -> Optional[MLTSession]:
    """
    Parse a session end log line.
    
    Example format:
    Session ended: source=...12345678, duration=15.2s, impressions=25, clicks=3 (CTR=12.0%), engagements=1 (4.0%)
    """
    # Pattern for session ended line
    pattern = r"Session ended: source=([^,]+), duration=(\d+\.?\d*)s, impressions=(\d+), clicks=(\d+) \(CTR=(\d+\.?\d*)%\), engagements=(\d+) \((\d+\.?\d*)%\)"
    
    match = re.search(pattern, line)
    if not match:
        return None
    
    return MLTSession(
        source_id=match.group(1),
        duration_seconds=float(match.group(2)),
        impressions=int(match.group(3)),
        clicks=int(match.group(4)),
        ctr_percent=float(match.group(5)),
        engagements=int(match.group(6)),
        engagement_rate_percent=float(match.group(7))
    )


def parse_clicked_posts(line: str) -> Optional[List[str]]:
    """Parse clicked posts line."""
    pattern = r"Clicked posts: \[([^\]]*)\]"
    match = re.search(pattern, line)
    if match:
        posts_str = match.group(1)
        if posts_str:
            return [p.strip() for p in posts_str.split(",")]
    return None


def parse_engaged_posts(line: str) -> Optional[List[str]]:
    """Parse engaged posts line."""
    pattern = r"Engaged posts: \[([^\]]*)\]"
    match = re.search(pattern, line)
    if match:
        posts_str = match.group(1)
        if posts_str:
            return [p.strip() for p in posts_str.split(",")]
    return None


def parse_log_file(lines: List[str]) -> List[MLTSession]:
    """Parse all lines and extract sessions."""
    sessions = []
    current_session = None
    
    for line in lines:
        # Try to parse session end line
        session = parse_session_line(line)
        if session:
            if current_session:
                sessions.append(current_session)
            current_session = session
            continue
        
        # Try to parse clicked/engaged posts (associate with current session)
        if current_session:
            clicked = parse_clicked_posts(line)
            if clicked:
                current_session.clicked_posts = clicked
                continue
            
            engaged = parse_engaged_posts(line)
            if engaged:
                current_session.engaged_posts = engaged
                continue
    
    # Don't forget the last session
    if current_session:
        sessions.append(current_session)
    
    return sessions


def generate_report(sessions: List[MLTSession]) -> str:
    """Generate a markdown report from parsed sessions."""
    if not sessions:
        return """# More Like This Analytics Report

**Status:** ❌ No sessions found

No MLT_Analytics session logs were found in the input.

## Troubleshooting

1. Make sure you're running a DEBUG build of the app
2. Use the "More Like This" feature on some posts
3. Wait a bit, then clear the focus (or navigate away)
4. Capture logs: `adb logcat -d | grep "MLT_Analytics"`
"""
    
    # Calculate aggregate statistics
    total_sessions = len(sessions)
    total_impressions = sum(s.impressions for s in sessions)
    total_clicks = sum(s.clicks for s in sessions)
    total_engagements = sum(s.engagements for s in sessions)
    
    avg_ctr = mean(s.ctr_percent for s in sessions) if sessions else 0
    avg_engagement_rate = mean(s.engagement_rate_percent for s in sessions) if sessions else 0
    avg_duration = mean(s.duration_seconds for s in sessions) if sessions else 0
    
    # CTR and engagement rate lists for percentile calculations
    ctr_values = [s.ctr_percent for s in sessions]
    engagement_values = [s.engagement_rate_percent for s in sessions]
    duration_values = [s.duration_seconds for s in sessions]
    
    # Calculate overall CTR (not average of percentages)
    overall_ctr = (total_clicks / total_impressions * 100) if total_impressions > 0 else 0
    overall_engagement = (total_engagements / total_impressions * 100) if total_impressions > 0 else 0
    
    report = f"""# More Like This Analytics Report

**Generated:** {__import__('datetime').datetime.now().strftime('%Y-%m-%d %H:%M:%S')}  
**Sessions Analyzed:** {total_sessions}

---

## Executive Summary

| Metric | Value |
|--------|-------|
| **Total Sessions** | {total_sessions} |
| **Total Impressions** | {total_impressions} |
| **Total Clicks** | {total_clicks} |
| **Total Engagements** | {total_engagements} |
| **Overall CTR** | {overall_ctr:.1f}% |
| **Overall Engagement Rate** | {overall_engagement:.1f}% |

---

## Session Statistics

### Click-Through Rate (CTR)

| Statistic | Value |
|-----------|-------|
| Average CTR | {avg_ctr:.1f}% |
| Median CTR | {median(ctr_values):.1f}% |
| Min CTR | {min(ctr_values):.1f}% |
| Max CTR | {max(ctr_values):.1f}% |
"""

    if len(ctr_values) > 1:
        report += f"| Std Dev | {stdev(ctr_values):.1f}% |\n"
    
    report += f"""
### Engagement Rate

| Statistic | Value |
|-----------|-------|
| Average Engagement | {avg_engagement_rate:.1f}% |
| Median Engagement | {median(engagement_values):.1f}% |
| Min Engagement | {min(engagement_values):.1f}% |
| Max Engagement | {max(engagement_values):.1f}% |
"""

    if len(engagement_values) > 1:
        report += f"| Std Dev | {stdev(engagement_values):.1f}% |\n"
    
    report += f"""
### Session Duration

| Statistic | Value |
|-----------|-------|
| Average Duration | {avg_duration:.1f}s |
| Median Duration | {median(duration_values):.1f}s |
| Min Duration | {min(duration_values):.1f}s |
| Max Duration | {max(duration_values):.1f}s |
"""

    if len(duration_values) > 1:
        report += f"| Std Dev | {stdev(duration_values):.1f}s |\n"
    
    report += f"""
---

## Session Details

| # | Source ID | Duration | Impressions | Clicks | CTR | Engagements | Eng Rate |
|---|-----------|----------|-------------|--------|-----|-------------|----------|
"""
    
    for i, s in enumerate(sessions, 1):
        report += f"| {i} | `{s.source_id}` | {s.duration_seconds:.1f}s | {s.impressions} | {s.clicks} | {s.ctr_percent:.1f}% | {s.engagements} | {s.engagement_rate_percent:.1f}% |\n"
    
    report += """
---

## Interpretation Guide

### CTR Benchmarks
- **< 5%**: Low - results may not be relevant
- **5-15%**: Average - decent relevance
- **> 15%**: Good - results are engaging users

### Engagement Rate Benchmarks
- **< 2%**: Low - users viewing but not interacting
- **2-5%**: Average - some users finding value
- **> 5%**: Excellent - highly relevant results

### Session Duration
- **< 10s**: Very short - user may have cleared focus quickly
- **10-60s**: Normal browsing
- **> 60s**: Extended session - high engagement

---

## Recommendations

"""
    
    if avg_ctr < 5:
        report += "- ⚠️ **Low CTR**: Consider improving re-ranking algorithm or search terms\n"
    elif avg_ctr > 15:
        report += "- ✅ **Good CTR**: Results are engaging users effectively\n"
    
    if avg_engagement_rate < 2:
        report += "- ⚠️ **Low Engagement**: Users viewing but not interacting - may need better relevance\n"
    elif avg_engagement_rate > 5:
        report += "- ✅ **High Engagement**: Users finding valuable content\n"
    
    if avg_duration < 10:
        report += "- ⚠️ **Short Sessions**: Users clearing focus quickly - check UX or result quality\n"
    
    if total_sessions < 10:
        report += "- ℹ️ **Limited Data**: Collect more sessions for statistically significant insights\n"
    
    report += """
---

*Report generated by `analyze_mlt_sessions.py` - Moshidon Feed Chef Team*
"""
    
    return report


def main():
    """Main entry point."""
    # Read from file or stdin
    if len(sys.argv) > 1:
        filename = sys.argv[1]
        try:
            with open(filename, 'r') as f:
                lines = f.readlines()
        except FileNotFoundError:
            print(f"Error: File '{filename}' not found", file=sys.stderr)
            sys.exit(1)
    else:
        # Read from stdin
        lines = sys.stdin.readlines()
    
    # Parse sessions
    sessions = parse_log_file(lines)
    
    # Generate and print report
    report = generate_report(sessions)
    print(report)
    
    # Also save to file
    output_file = "MLT_ANALYTICS_REPORT.md"
    with open(output_file, 'w') as f:
        f.write(report)
    print(f"\n[Report saved to {output_file}]", file=sys.stderr)


if __name__ == "__main__":
    main()
