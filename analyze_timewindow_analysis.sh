#!/bin/bash
# Script para analisar timewindow dos posts buscados pelo Extended Fetch
# Compara Algorithmic Timeline vs Feed Chef 'Fed Trendy'

LOG_FILE="${1:-timewindow_analysis_*.log}"

# Se for um padrão, pegar o mais recente
if [[ "$LOG_FILE" == *"*"* ]]; then
    LOG_FILE=$(ls -t $LOG_FILE 2>/dev/null | head -1)
fi

if [ ! -f "$LOG_FILE" ]; then
    echo "❌ Arquivo de log não encontrado: $LOG_FILE"
    echo ""
    echo "Uso: $0 [arquivo_de_log]"
    echo "Ou execute primeiro: ./capture_timewindow_analysis.sh"
    exit 1
fi

echo "=========================================="
echo "Análise de Timewindow: Extended Fetch"
echo "=========================================="
echo ""
echo "Arquivo: $LOG_FILE"
echo "Data/Hora: $(stat -c %y "$LOG_FILE" 2>/dev/null || stat -f %Sm "$LOG_FILE" 2>/dev/null)"
echo ""

# Separar logs por timeline
echo "Separando logs por timeline..."
ALGO_LOGS=$(grep -E "AlgoTimeline|TrendAnalyzer" "$LOG_FILE" || true)
FEEDCHEF_LOGS=$(grep -E "KITCHEN base_score|FEED_TRACE|Extended fetch|Fed Trendy|PASS 1|PASS 2" "$LOG_FILE" || true)

echo ""

# ============================================
# ANÁLISE 1: FEED CHEF 'FED TRENDY'
# ============================================
echo "=========================================="
echo "1. FEED CHEF: Recipe 'Fed Trendy'"
echo "=========================================="
echo ""

# Verificar Extended Mode
if grep -q "Starting PASS 1" "$LOG_FILE"; then
    echo "✅ Extended Mode (Two-Pass) detectado"
    PASS1_COUNT=$(grep -c "Starting PASS 1" "$LOG_FILE")
    PASS2_COUNT=$(grep -c "Starting PASS 2" "$LOG_FILE")
    echo "   PASS 1 executado: $PASS1_COUNT vez(es)"
    echo "   PASS 2 executado: $PASS2_COUNT vez(es)"
else
    echo "❌ Extended Mode NÃO detectado"
    if grep -q "Starting STANDARD SINGLE PASS" "$LOG_FILE"; then
        echo "   ⚠️  STANDARD SINGLE PASS detectado (Extended Mode não executou)"
    fi
fi
echo ""

# Verificar Extended Fetch
if grep -q "Extended fetch.*completed" "$LOG_FILE"; then
    echo "✅ Extended Fetch detectado:"
    grep "Extended fetch.*completed" "$LOG_FILE" | tail -3 | sed 's/^/   /'
    
    # Extrair fetchHoursBack
    FETCH_HOURS=$(grep -oP "Extended fetch.*hours=\K[0-9]+" "$LOG_FILE" | head -1)
    if [ ! -z "$FETCH_HOURS" ]; then
        echo "   Janela configurada: ${FETCH_HOURS} horas"
    fi
else
    echo "❌ Extended Fetch NÃO detectado"
fi
echo ""

# Análise de Janela Temporal do Feed Chef
echo "Análise de Janela Temporal (Feed Chef):"
KITCHEN_LOGS=$(grep "KITCHEN base_score" "$LOG_FILE" | tail -200)

if [ -z "$KITCHEN_LOGS" ]; then
    echo "   ⚠️  Nenhum log de KITCHEN base_score encontrado"
    echo "   Certifique-se de que a timeline Feed Chef foi atualizada"
else
    # Calcular estatísticas de ageHours
    echo "$KITCHEN_LOGS" | grep -oP 'ageHours=\K[0-9.]+' | awk '
    BEGIN {
        print "   Calculando estatísticas..."
    }
    {
        ages[NR]=$1
        sum+=$1
        count++
        if($1<min || min=="") min=$1
        if($1>max || max=="") max=$1
    }
    END {
        if (NR > 0) {
            asort(ages)
            median = (NR % 2 == 0) ? (ages[NR/2] + ages[NR/2+1])/2 : ages[int(NR/2)+1]
            window = max - min
            expected_window = '${FETCH_HOURS:-12}'
            coverage = expected_window > 0 ? (window/expected_window)*100 : 0
            
            printf "   Total de posts: %d\n", NR
            printf "   Post mais recente: %.2f horas\n", min
            printf "   Post mais antigo: %.2f horas\n", max
            printf "   Janela coberta: %.2f horas\n", window
            if (expected_window > 0) {
                printf "   Janela configurada: %.0f horas\n", expected_window
                printf "   Cobertura: %.1f%%\n", coverage
                printf "   Gap: %.2f horas não cobertas\n", expected_window - window
            }
            printf "   Média de idade: %.2f horas\n", sum/count
            printf "   Mediana: %.2f horas\n", median
            
            if (expected_window > 0) {
                if (coverage >= 67) {
                    print "   ✅ Janela temporal adequada (>= 67%)"
                } else if (coverage >= 33) {
                    print "   ⚠️  Janela temporal parcial (33-67%)"
                } else {
                    print "   ❌ Janela temporal insuficiente (< 33%)"
                }
            }
        } else {
            print "   Nenhum dado encontrado"
        }
    }'
fi
echo ""

# Distribuição de Idade - Feed Chef
echo "Distribuição de Idade dos Posts (Feed Chef):"
if [ -n "$KITCHEN_LOGS" ]; then
    echo "$KITCHEN_LOGS" | grep -oP 'ageHours=\K[0-9.]+' | awk '{
        age=$1
        if(age<0.5) bucket="<30min"
        else if(age<1) bucket="30min-1h"
        else if(age<2) bucket="1-2h"
        else if(age<6) bucket="2-6h"
        else if(age<12) bucket="6-12h"
        else bucket="12h+"
        buckets[bucket]++
        total++
    }
    END {
        if (total > 0) {
            printf "   %-10s %6s %8s\n", "Faixa", "Posts", "Percentual"
            printf "   %-10s %6s %8s\n", "--------", "------", "---------"
            for(b in buckets) {
                printf "   %-10s %6d %7.1f%%\n", b, buckets[b], (buckets[b]/total)*100
            }
            printf "   %-10s %6s %8s\n", "--------", "------", "---------"
            printf "   %-10s %6d\n", "Total", total
        } else {
            print "   Nenhum dado encontrado"
        }
    }' | sort -k2 -rn
else
    echo "   ⚠️  Nenhum dado disponível"
fi
echo ""

# ============================================
# ANÁLISE 2: ALGORITHMIC TIMELINE
# ============================================
echo "=========================================="
echo "2. ALGORITHMIC TIMELINE"
echo "=========================================="
echo ""

ALGO_COUNT=$(echo "$ALGO_LOGS" | wc -l)
if [ "$ALGO_COUNT" -gt 0 ]; then
    echo "✅ Logs do Algorithmic Timeline encontrados: $ALGO_COUNT linhas"
    echo ""
    echo "   Nota: O Algorithmic Timeline não usa Extended Fetch"
    echo "   e não gera logs estruturados de ageHours como o Feed Chef"
    echo ""
    echo "   Últimas linhas de log:"
    echo "$ALGO_LOGS" | tail -5 | sed 's/^/   /'
else
    echo "⚠️  Nenhum log específico do Algorithmic Timeline encontrado"
    echo "   (Isso é esperado se a timeline não foi atualizada durante a captura)"
fi
echo ""

# ============================================
# RESUMO COMPARATIVO
# ============================================
echo "=========================================="
echo "3. RESUMO COMPARATIVO"
echo "=========================================="
echo ""

FEEDCHEF_POSTS=$(echo "$KITCHEN_LOGS" | grep -c "KITCHEN base_score" || echo "0")
ALGO_LINES=$(echo "$ALGO_LOGS" | wc -l)

echo "Feed Chef 'Fed Trendy':"
echo "   Posts analisados: $FEEDCHEF_POSTS"
if [ "$FEEDCHEF_POSTS" -gt 0 ]; then
    FETCH_HOURS_DISPLAY=${FETCH_HOURS:-12}
    WINDOW=$(echo "$KITCHEN_LOGS" | grep -oP 'ageHours=\K[0-9.]+' | awk 'BEGIN{min="";max=""} {if(min=="" || $1<min) min=$1; if(max=="" || $1>max) max=$1} END{if(min!="" && max!="") print max-min; else print "N/A"}')
    echo "   Janela configurada: ${FETCH_HOURS_DISPLAY} horas"
    echo "   Janela coberta: $WINDOW horas"
fi
echo ""

echo "Algorithmic Timeline:"
echo "   Logs encontrados: $ALGO_LINES linhas"
echo "   Extended Fetch: Não utilizado (algoritmo fixo)"
echo ""

# ============================================
# RECOMENDAÇÕES
# ============================================
echo "=========================================="
echo "4. RECOMENDAÇÕES"
echo "=========================================="
echo ""

if [ "$FEEDCHEF_POSTS" -eq 0 ]; then
    echo "⚠️  Nenhum dado do Feed Chef encontrado"
    echo "   - Certifique-se de que a timeline 'Fed Trendy' foi atualizada"
    echo "   - Verifique se Extended Mode está configurado (fetchHoursBack > 0)"
    echo ""
fi

if [ ! -z "$FETCH_HOURS" ] && [ "$FETCH_HOURS" -gt 0 ]; then
    WINDOW_NUM=$(echo "$KITCHEN_LOGS" | grep -oP 'ageHours=\K[0-9.]+' | awk 'BEGIN{min="";max=""} {if(min=="" || $1<min) min=$1; if(max=="" || $1>max) max=$1} END{if(min!="" && max!="") print max-min; else print 0}')
    if [ ! -z "$WINDOW_NUM" ] && [ "$(echo "$WINDOW_NUM < $FETCH_HOURS * 0.5" | bc 2>/dev/null || echo 0)" -eq 1 ]; then
        echo "⚠️  Janela temporal abaixo de 50% do configurado"
        echo "   - Considerar ativar Freshness Modifier (Smart Decay)"
        echo "   - Verificar configuração de TimeBonus"
        echo ""
    fi
fi

echo "=========================================="
echo "Análise Completa"
echo "=========================================="
