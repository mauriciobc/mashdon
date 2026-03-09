#!/usr/bin/env bash
# Collect logcat for "More like this" timeline (loading stuck, errors).
# Usage:
#   ./docs/collect_more_like_this_logcat.sh          # dump current buffer
#   ./docs/collect_more_like_this_logcat.sh 45      # clear, capture 45s, then dump

set -e
DURATION="${1:-0}"
OUT_DIR="$(dirname "$0")"
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$OUT_DIR/logcat_more_like_this_$STAMP.txt"
RAW="$OUT_DIR/logcat_raw_more_like_this_$STAMP.txt"

# Match: our code (MoreLikeThis, FeedEngine, FeedChef), MastodonAPI, and common failure signs
FILTER='MoreLikeThis|FeedEngine|FEED_AUDIT|FeedChef|MoreLikeThisTimeline|MoreLikeThisViewModel|fetchRelatedPosts|MastodonAPI|AndroidRuntime|FATAL|Exception|Error|ANR'

if [[ "$DURATION" -gt 0 ]]; then
  echo "Capturing logcat for ${DURATION}s (repro: tap More like this, wait for loading)..."
  adb logcat -c
  adb logcat -v time 2>&1 | tee "$RAW" | grep --line-buffered -E "$FILTER" > "$OUT" || true
  echo "Raw log: $RAW"
else
  echo "Dumping current logcat buffer (filtered)..."
  adb logcat -d -v time 2>&1 | tee "$RAW" | grep -E "$FILTER" > "$OUT" || true
fi

if [[ -s "$OUT" ]]; then
  echo "Filtered log: $OUT ($(wc -l < "$OUT") lines)"
else
  echo "No matching lines. Reproduce (tap More like this, wait), then run: $0 45"
fi
