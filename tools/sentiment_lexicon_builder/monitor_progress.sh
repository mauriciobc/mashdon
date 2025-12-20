#!/bin/bash
# Monitor progress of lexicon scaling pipeline

echo "Monitoring lexicon scaling pipeline..."
echo "Press Ctrl+C to stop monitoring"
echo ""

while true; do
    clear
    echo "=== Lexicon Scaling Progress Monitor ==="
    echo "Time: $(date '+%H:%M:%S')"
    echo ""
    
    # Check if process is running
    if pgrep -f "main.py.*target-size" > /dev/null; then
        echo "✓ Pipeline is running"
    else
        echo "✗ Pipeline is not running"
    fi
    echo ""
    
    # Check intermediate files
    INTERMEDIATE_DIR="data/intermediate"
    if [ -f "$INTERMEDIATE_DIR/lexicon_en_filtered.json" ]; then
        EN_COUNT=$(jq 'length' "$INTERMEDIATE_DIR/lexicon_en_filtered.json" 2>/dev/null || echo "0")
        echo "EN filtered: $EN_COUNT words"
    else
        echo "EN filtered: Not yet generated"
    fi
    
    if [ -f "$INTERMEDIATE_DIR/lexicon_multilingual_norm.json" ]; then
        echo ""
        echo "Multilingual lexicon:"
        for lang in pt en de es fr; do
            COUNT=$(jq ".$lang | length" "$INTERMEDIATE_DIR/lexicon_multilingual_norm.json" 2>/dev/null || echo "0")
            if [ "$COUNT" != "0" ] && [ "$COUNT" != "null" ]; then
                echo "  $lang: $COUNT words"
            fi
        done
    else
        echo "Multilingual lexicon: Not yet generated"
    fi
    
    # Check translation cache
    echo ""
    echo "Translation cache files:"
    CACHE_COUNT=$(ls -1 "$INTERMEDIATE_DIR"/translate_*.json 2>/dev/null | wc -l)
    echo "  $CACHE_COUNT cached translations"
    
    # Check output file
    OUTPUT_FILE="../../mastodon/src/main/res/raw/sentiment_words.json"
    if [ -f "$OUTPUT_FILE" ]; then
        echo ""
        echo "Output file stats:"
        for lang in pt en de es fr; do
            COUNT=$(jq ".$lang.lexicon | length" "$OUTPUT_FILE" 2>/dev/null || echo "0")
            if [ "$COUNT" != "0" ] && [ "$COUNT" != "null" ]; then
                echo "  $lang: $COUNT words"
            fi
        done
    fi
    
    echo ""
    echo "Refreshing in 5 seconds... (Ctrl+C to stop)"
    sleep 5
done

