#!/bin/bash
# Real-time progress monitor for PT translation

LOG_FILE="/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log"

echo "🔍 Monitoring PT Translation Progress"
echo "Press Ctrl+C to stop monitoring"
echo ""

while true; do
    clear
    echo "════════════════════════════════════════════════════════════════════"
    echo "📊 PT Translation Progress Monitor"
    echo "════════════════════════════════════════════════════════════════════"
    echo ""
    
    # Check if process is running
    if pgrep -f "test_pt_translation.py" > /dev/null; then
        echo "✅ Script is running"
    else
        echo "⏹️  Script is not running"
    fi
    echo ""
    
    # Parse logs
    if [ -f "$LOG_FILE" ]; then
        # Count retries
        RETRY_COUNT=$(grep -c "HTTP 429 retry" "$LOG_FILE" 2>/dev/null || echo "0")
        SUCCESS_COUNT=$(grep -c "Translation success" "$LOG_FILE" 2>/dev/null || echo "0")
        MAX_RETRIES=$(grep -c "HTTP 429 max retries" "$LOG_FILE" 2>/dev/null || echo "0")
        BATCH_ENTRIES=$(grep -c "_translate_batch entry" "$LOG_FILE" 2>/dev/null || echo "0")
        
        echo "📈 Statistics:"
        echo "  • Batches processed: $BATCH_ENTRIES"
        echo "  • Successful translations: $SUCCESS_COUNT"
        echo "  • Retries (429): $RETRY_COUNT"
        echo "  • Max retries reached: $MAX_RETRIES"
        echo ""
        
        # Show recent activity
        echo "🕐 Recent Activity (last 5 events):"
        tail -5 "$LOG_FILE" 2>/dev/null | while IFS= read -r line; do
            if echo "$line" | grep -q "HTTP 429 retry"; then
                TOKEN=$(echo "$line" | jq -r '.data.token' 2>/dev/null)
                ATTEMPT=$(echo "$line" | jq -r '.data.attempt' 2>/dev/null)
                DELAY=$(echo "$line" | jq -r '.data.retry_delay' 2>/dev/null)
                echo "  ⚠️  Retry #$ATTEMPT for '$TOKEN' (waiting ${DELAY}s)"
            elif echo "$line" | grep -q "Translation success"; then
                TOKEN=$(echo "$line" | jq -r '.data.token' 2>/dev/null)
                TRANSLATED=$(echo "$line" | jq -r '.data.translated' 2>/dev/null)
                echo "  ✅ '$TOKEN' → '$TRANSLATED'"
            elif echo "$line" | grep -q "_translate_batch entry"; then
                BATCH_SIZE=$(echo "$line" | jq -r '.data.batch_size' 2>/dev/null)
                echo "  📦 Processing batch of $BATCH_SIZE tokens"
            fi
        done
        
        # Show summary from last batch
        LAST_SUMMARY=$(grep "_translate_batch summary" "$LOG_FILE" 2>/dev/null | tail -1)
        if [ -n "$LAST_SUMMARY" ]; then
            echo ""
            echo "📊 Last Batch Summary:"
            TOTAL=$(echo "$LAST_SUMMARY" | jq -r '.data.total' 2>/dev/null)
            SUCCESS=$(echo "$LAST_SUMMARY" | jq -r '.data.success' 2>/dev/null)
            STATUS_429=$(echo "$LAST_SUMMARY" | jq -r '.data.status_429' 2>/dev/null)
            echo "  • Total: $TOTAL tokens"
            echo "  • Success: $SUCCESS"
            echo "  • Rate limited (429): $STATUS_429"
        fi
    else
        echo "⏳ Waiting for logs..."
    fi
    
    echo ""
    echo "════════════════════════════════════════════════════════════════════"
    echo "Refreshing in 3 seconds... (Ctrl+C to stop)"
    sleep 3
done

