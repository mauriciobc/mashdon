#!/bin/bash
# Script para analisar iterações de cache do FeedChefTimelineFragment

echo "=== Análise de Iterações de Cache ==="
echo ""

# Capturar logs e analisar
LOG_OUTPUT=$(adb logcat -d | grep "FeedChefTimeline.*updatePostCache")

if [ -z "$LOG_OUTPUT" ]; then
    echo "⚠️  Nenhum log encontrado. Interaja com a timeline no app e tente novamente."
    echo ""
    echo "Limpe os logs e capture novos:"
    echo "  adb logcat -c"
    echo "  # Interaja com o app..."
    echo "  adb logcat -d | grep 'updatePostCache'"
    exit 1
fi

echo "📊 Resumo de Iterações:"
echo ""

# Contar total de iterações
TOTAL_ITERATIONS=$(echo "$LOG_OUTPUT" | grep -o "ITERATION #[0-9]*" | grep -o "[0-9]*" | sort -n | tail -1)
echo "Total de iterações encontradas: ${TOTAL_ITERATIONS:-0}"
echo ""

# Extrair estatísticas de cada iteração
echo "📈 Detalhes por Iteração:"
echo "$LOG_OUTPUT" | grep "ITERATION #" | while read -r line; do
    ITERATION=$(echo "$line" | grep -o "ITERATION #[0-9]*" | grep -o "[0-9]*")
    RECEIVED=$(echo "$line" | grep -o "received [0-9]*" | grep -o "[0-9]*")
    ADDED=$(echo "$line" | grep -o "added [0-9]*" | grep -o "[0-9]*")
    REMOVED=$(echo "$line" | grep -o "removed [0-9]*" | grep -o "[0-9]*")
    CACHE_BEFORE=$(echo "$line" | grep -o "cache: [0-9]*" | grep -o "[0-9]*")
    CACHE_AFTER=$(echo "$line" | grep -o "-> [0-9]* total" | grep -o "[0-9]*")
    
    echo "  Iteração #${ITERATION}: Recebidos=${RECEIVED}, Adicionados=${ADDED}, Removidos=${REMOVED}, Cache: ${CACHE_BEFORE} -> ${CACHE_AFTER}"
done

echo ""
echo "📋 Últimas 10 iterações (completo):"
echo "$LOG_OUTPUT" | tail -10

echo ""
echo "🔍 Análise de padrões:"
echo ""

# Verificar se há múltiplas iterações muito próximas (possível problema de race condition)
echo "Verificando iterações muito próximas no tempo..."
TIMESTAMPS=$(echo "$LOG_OUTPUT" | grep "ITERATION #" | awk '{print $1, $2}')
echo "$TIMESTAMPS" | awk '
{
    if (prev_time != "") {
        # Converter timestamps para segundos (aproximado)
        split($1, date_parts, "-");
        split($2, time_parts, ":");
        current_secs = time_parts[1]*3600 + time_parts[2]*60 + time_parts[3];
        
        if (prev_secs != "") {
            diff = current_secs - prev_secs;
            if (diff < 1 && diff >= 0) {
                print "⚠️  Iterações muito próximas (< 1s): " prev_iteration " -> " $0;
            }
        }
        prev_secs = current_secs;
    }
    prev_time = $2;
    prev_iteration = $0;
}'

echo ""
echo "✅ Análise completa!"
