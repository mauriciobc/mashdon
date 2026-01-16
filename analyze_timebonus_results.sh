#!/bin/bash
# Script para analisar os resultados do teste de TimeBonus Adaptativo

LOG_FILE="/tmp/timebonus_test.log"

if [ ! -f "$LOG_FILE" ]; then
    echo "Arquivo de log não encontrado: $LOG_FILE"
    echo "Execute primeiro: ./capture_timebonus_test.sh"
    exit 1
fi

echo "=== Análise: TimeBonus Adaptativo ==="
echo ""

# Verificar se TimeBonus adaptativo foi aplicado
echo "1. Verificando TimeBonus Adaptativo:"
if grep -q "TimeBonus adaptativo" "$LOG_FILE"; then
    echo "   ✅ TimeBonus adaptativo detectado!"
    grep "TimeBonus adaptativo" "$LOG_FILE" | tail -3
else
    echo "   ❌ TimeBonus adaptativo NÃO detectado"
    echo "   Verifique se fetchHoursBack > 4 na recipe"
fi
echo ""

# Verificar Smart Decay
echo "2. Verificando Smart Decay (Freshness Modifier):"
if grep -q "Smart Decay" "$LOG_FILE"; then
    echo "   ✅ Smart Decay detectado!"
    grep "Smart Decay" "$LOG_FILE" | tail -3
else
    echo "   ⚠️  Smart Decay NÃO detectado"
    echo "   Verifique se o toggle 'Considerar Idade' está ativado"
fi
echo ""

# Análise de janela temporal
echo "3. Análise de Janela Temporal:"
KITCHEN_LOGS=$(grep "KITCHEN base_score" "$LOG_FILE" | tail -160)

if [ -z "$KITCHEN_LOGS" ]; then
    echo "   ⚠️  Nenhum log de KITCHEN base_score encontrado"
    echo "   Certifique-se de que a timeline foi atualizada"
else
    echo "$KITCHEN_LOGS" | grep -oP 'ageHours=\K[0-9.]+' | awk '
    BEGIN {
        print "   Calculando janela temporal..."
    }
    {
        ages[NR]=$1
    }
    END {
        if (NR > 0) {
            asort(ages)
            min=ages[1]
            max=ages[NR]
            window=max-min
            coverage=(window/12)*100
            printf "   Post mais recente: %.2f horas\n", min
            printf "   Post mais antigo: %.2f horas\n", max
            printf "   Janela coberta: %.2f horas (%.1f%% do desejado)\n", window, coverage
            printf "   Gap: %.2f horas não cobertas\n", 12-window
        } else {
            print "   Nenhum dado encontrado"
        }
    }'
fi
echo ""

# Distribuição de idade
echo "4. Distribuição de Idade dos Posts:"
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
            for(b in buckets) {
                printf "   %s: %d (%.1f%%)\n", b, buckets[b], (buckets[b]/total)*100
            }
        } else {
            print "   Nenhum dado encontrado"
        }
    }' | sort
else
    echo "   ⚠️  Nenhum dado disponível"
fi
echo ""

# Estatísticas de TimeBonus
echo "5. Estatísticas de TimeBonus:"
if [ -n "$KITCHEN_LOGS" ]; then
    echo "$KITCHEN_LOGS" | grep -oP 'timeBonus=\K[0-9.]+' | awk '{
        sum+=$1
        count++
        if($1<min || min=="") min=$1
        if($1>max || max=="") max=$1
    }
    END {
        if (count > 0) {
            printf "   Mínimo: %.2f\n", min
            printf "   Máximo: %.2f\n", max
            printf "   Média: %.2f\n", sum/count
            if (max < 6.0) {
                print "   ✅ TimeBonus reduzido detectado (maxBonus=5.0)"
            } else {
                print "   ⚠️  TimeBonus ainda alto (maxBonus=20.0?)"
            }
        } else {
            print "   Nenhum dado encontrado"
        }
    }'
else
    echo "   ⚠️  Nenhum dado disponível"
fi
echo ""

# Extended fetch
echo "6. Extended Fetch:"
if grep -q "Extended fetch.*completed" "$LOG_FILE"; then
    echo "   ✅ Extended fetch detectado:"
    grep "Extended fetch.*completed" "$LOG_FILE" | tail -1
else
    echo "   ⚠️  Extended fetch não detectado"
fi
echo ""

echo "=== Análise Completa ==="
