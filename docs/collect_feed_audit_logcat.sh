#!/usr/bin/env bash
# Collect logcat filtered by FEED_AUDIT (and related) for Feed Chef analysis.
# Usage:
#   ./docs/collect_feed_audit_logcat.sh          # dump current buffer
#   ./docs/collect_feed_audit_logcat.sh 30       # capture for 30 seconds then dump

set -e
DURATION="${1:-0}"
OUT_DIR="$(dirname "$0")"
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$OUT_DIR/logcat_feed_audit_$STAMP.txt"

if [[ "$DURATION" -gt 0 ]]; then
  echo "Capturing logcat for ${DURATION}s (use Feed Chef: open recipe, refresh, scroll)..."
  adb logcat -c
  timeout "$DURATION" adb logcat -v time 2>&1 | tee "$OUT_DIR/logcat_raw_$STAMP.txt" | grep --line-buffered -E "FEED_AUDIT|FEED_TRACE|FeedEngine|FeedChefTimeline" || true
  echo "Raw log in $OUT_DIR/logcat_raw_$STAMP.txt"
  grep -E "FEED_AUDIT|FEED_TRACE|FeedEngine|FeedChefTimeline" "$OUT_DIR/logcat_raw_$STAMP.txt" > "$OUT" 2>/dev/null || true
else
  echo "Dumping current logcat buffer (filtered)..."
  adb logcat -d -v time 2>&1 | grep -E "FEED_AUDIT|FEED_TRACE|FeedEngine|FeedChefTimeline" > "$OUT" || true
fi

if [[ -s "$OUT" ]]; then
  echo "FEED_AUDIT lines saved to $OUT ($(wc -l < "$OUT") lines)"
else
  echo "No matching lines. Use app (Feed Chef) then run again, or: $0 30"
fi
