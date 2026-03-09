#!/usr/bin/env bash
# Collect device logcat to investigate "Too many requests" / rate limit (429).
# Usage:
#   ./docs/collect_too_many_requests_logcat.sh           # dump current buffer (filtered)
#   ./docs/collect_too_many_requests_logcat.sh 60       # clear, capture 60s while you reproduce, then dump

set -e
DURATION="${1:-0}"
OUT_DIR="$(dirname "$0")"
STAMP=$(date +%Y%m%d_%H%M%S)
OUT="$OUT_DIR/logcat_too_many_requests_$STAMP.txt"
RAW="$OUT_DIR/logcat_raw_too_many_requests_$STAMP.txt"

# Tags: FeedEngine (rate limit retry + "More Like This search rate limited"), MastodonAPIRequest, OkHttp.
# Keywords: 429, rate limit, too many, error message from server, exceptions.
FILTER='FeedEngine|MastodonAPIRequest|OkHttp|FEED_AUDIT|MoreLikeThis|FeedChef|429|rate limit|rate limited|too many request|Too many request|retrying.*rate|Error|Exception|FATAL|ANR'

if [[ "$DURATION" -gt 0 ]]; then
  echo "Capturing logcat for ${DURATION}s. Reproduce: trigger the action that causes 'Too many requests', then wait."
  adb logcat -c
  adb logcat -v time 2>&1 | tee "$RAW" | grep --line-buffered -iE "$FILTER" > "$OUT" || true
  echo "Raw log: $RAW"
else
  echo "Dumping current logcat buffer (filtered for rate limit / API errors)..."
  adb logcat -d -v time 2>&1 | tee "$RAW" | grep -iE "$FILTER" > "$OUT" || true
fi

if [[ -s "$OUT" ]]; then
  echo "Filtered log: $OUT ($(wc -l < "$OUT") lines)"
else
  echo "No matching lines. Reproduce the 'Too many requests' flow, then run: $0 60"
fi
