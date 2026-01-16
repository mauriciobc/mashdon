#!/bin/bash
# Script para analisar logs capturados do Extended Fetch

LOG_FILE="/tmp/extended_fetch_test.log"

if [ ! -f "$LOG_FILE" ]; then
    echo "Arquivo de log não encontrado: $LOG_FILE"
    echo "Execute primeiro: ./capture_extended_fetch_logs.sh"
    echo "Ou use: adb logcat -d -v time > $LOG_FILE"
    exit 1
fi

echo "=== Análise: Extended Fetch + TimeBonus Adaptativo ==="
echo ""

# 1. Verificar Extended Mode
echo "1. Verificando Extended Mode (PASS 1 e PASS 2):"
if grep -q "Starting PASS 1" "$LOG_FILE"; then
    echo "   ✅ PASS 1 detectado"
    grep "Starting PASS 1" "$LOG_FILE" | tail -1
else
    echo "   ❌ PASS 1 NÃO detectado"
fi

if grep -q "Starting PASS 2" "$LOG_FILE"; then
    echo "   ✅ PASS 2 detectado"
    grep "Starting PASS 2" "$LOG_FILE" | tail -1
else
    echo "   ❌ PASS 2 NÃO detectado"
    echo "   Verifique se Extended Mode está sendo executado"
fi

if grep -q "Starting STANDARD SINGLE PASS" "$LOG_FILE"; then
    echo "   ⚠️  STANDARD SINGLE PASS detectado (Extended Mode não executou)"
    grep "Starting STANDARD SINGLE PASS" "$LOG_FILE" | tail -1
fi
echo ""

# 2. Verificar Extended Fetch
echo "2. Verificando Extended Fetch:"
if grep -q "Extended fetch.*completed" "$LOG_FILE"; then
    echo "   ✅ Extended Fetch detectado:"
    grep "Extended fetch.*completed" "$LOG_FILE" | tail -3
else
    echo "   ❌ Extended Fetch NÃO detectado"
    echo "   Verifique se fetchHoursBack > 0 e Extended Mode executou"
fi
echo ""

# 3. Verificar TimeBonus Adaptativo
echo "3. Verificando TimeBonus Adaptativo:"
if grep -q "TimeBonus adaptativo" "$LOG_FILE"; then
    echo "   ✅ TimeBonus adaptativo detectado:"
    grep "TimeBonus adaptativo" "$LOG_FILE" | tail -3
else
    echo "   ❌ TimeBonus adaptativo NÃO detectado"
    echo "   Verifique se fetchHoursBack > 4"
fi
echo ""

# 4. Verificar Smart Decay
echo "4. Verificando Smart Decay (Freshness Modifier):"
if grep -q "Smart Decay" "$LOG_FILE"; then
    echo "   ✅ Smart Decay detectado:"
    grep "Smart Decay" "$LOG_FILE" | tail -3
else
    echo "   ⚠️  Smart Decay NÃO detectado"
    echo "   Verifique se o toggle 'Considerar Idade' está ativado"
fi
echo ""

# 5. Verificar Pass 2 Extended Count
echo "5. Verificando Pass 2 Extended Count:"
if grep -q "Pass 2: Extended count" "$LOG_FILE"; then
    echo "   ✅ Pass 2 Extended Count detectado:"
    grep "Pass 2: Extended count" "$LOG_FILE" | tail -3
else
    echo "   ⚠️  Pass 2 Extended Count NÃO detectado"
    echo "   Verifique se Pass 2 foi executado"
fi
echo ""

# 6. Análise de Janela Temporal
echo "6. Análise de Janela Temporal:"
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
            printf "   Total de posts: %d\n", NR
            printf "   Post mais recente: %.2f horas\n", min
            printf "   Post mais antigo: %.2f horas\n", max
            printf "   Janela coberta: %.2f horas (%.1f%% do desejado)\n", window, coverage
            printf "   Gap: %.2f horas não cobertas\n", 12-window
            
            if (coverage >= 67) {
                print "   ✅ Janela temporal adequada (>= 67%)"
            } else if (coverage >= 33) {
                print "   ⚠️  Janela temporal melhorou, mas ainda abaixo do ideal"
            } else {
                print "   ❌ Janela temporal ainda muito pequena"
            }
        } else {
            print "   Nenhum dado encontrado"
        }
    }'
fi
echo ""

# 7. Distribuição de Idade
echo "7. Distribuição de Idade dos Posts:"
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
            printf "   Total: %d posts\n", total
        } else {
            print "   Nenhum dado encontrado"
        }
    }' | sort
else
    echo "   ⚠️  Nenhum dado disponível"
fi
echo ""

# 8. Estatísticas de TimeBonus
echo "8. Estatísticas de TimeBonus:"
if [ -n "$KITCHEN_LOGS" ]; then
    echo "$KITCHEN_LOGS" | grep -oP 'timeBonus=\K[0-9.]+' | awk '{
        sum+=$1
        count++
        if($1<min || min=="") min=$1
        if($1>max || max=="") max=$1
    }
    END {
        if (count > 0) {
            printf "   Total de posts: %d\n", count
            printf "   Mínimo: %.2f\n", min
            printf "   Máximo: %.2f\n", max
            printf "   Média: %.2f\n", sum/count
            
            if (max < 6.0) {
                print "   ✅ TimeBonus reduzido detectado (maxBonus=5.0)"
            } else if (max < 15.0) {
                print "   ⚠️  TimeBonus parcialmente reduzido"
            } else {
                print "   ❌ TimeBonus ainda alto (maxBonus=20.0?)"
            }
        } else {
            print "   Nenhum dado encontrado"
        }
    }'
else
    echo "   ⚠️  Nenhum dado disponível"
fi
echo ""

# 9. Contagem de Posts por Pass
echo "9. Contagem de Posts por Estágio:"
if grep -q "FEED_TRACE: Finished PANTRY stage" "$LOG_FILE"; then
    echo "   PANTRY stage:"
    grep "FEED_TRACE: Finished PANTRY stage" "$LOG_FILE" | tail -5 | sed 's/.*items: /     /'
else
    echo "   ⚠️  Nenhum log de PANTRY stage encontrado"
fi
echo ""

echo "=== Análise Completa ==="
