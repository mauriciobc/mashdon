# Verificação da Correção dos Logs de Score

## Status da Correção

✅ **Correções implementadas** em:
- `FeedDecisionLogger.java` - Linhas 149-155
- `FeedEngineImpl.java` - Linhas 651-677 (logs de debug adicionados)

## O que foi corrigido

### 1. Logs de Console (Logcat)
**Antes**: Sempre mostrava `1.0` mesmo quando os modificadores não estavam ativos
```java
// ❌ ANTES - Sempre mostrava 1.0
Log.d(TAG, String.format("KITCHEN id=%s score=%.2f (base=%.2f, fresh=%.2f, sent=%.2f, trend=%.2f)",
    status.id, breakdown.finalScore, breakdown.base, 
    breakdown.freshnessFactor != null ? breakdown.freshnessFactor : 1.0,  // ❌ Sempre 1.0
    breakdown.sentimentBoost != null ? breakdown.sentimentBoost : 1.0,   // ❌ Sempre 1.0
    breakdown.trendBoost != null ? breakdown.trendBoost : 1.0));         // ❌ Sempre 1.0
```

**Depois**: Mostra "N/A" quando o valor é null
```java
// ✅ DEPOIS - Mostra "N/A" quando não aplicável
String freshStr = breakdown.freshnessFactor != null ? String.format("%.2f", breakdown.freshnessFactor) : "N/A";
String sentStr = breakdown.sentimentBoost != null ? String.format("%.2f", breakdown.sentimentBoost) : "N/A";
String trendStr = breakdown.trendBoost != null ? String.format("%.2f", breakdown.trendBoost) : "N/A";

Log.d(TAG, String.format("KITCHEN id=%s score=%.2f (base=%.2f, fresh=%s, sent=%s, trend=%s)",
    status.id, breakdown.finalScore, breakdown.base, freshStr, sentStr, trendStr));
```

### 2. Logs de Debug Detalhados (Logcat Verbose)
**Adicionado**: Logs explicando por que os boosts não foram aplicados:
- Freshness: mostra idade do post, tempo de decay e fator calculado
- Sentiment: mostra sentimento bruto e explica quando não é aplicado
- Trending: mostra score bruto, threshold e explica quando não é aplicado

## Como Verificar Após Recompilar

### 1. Verificar Logs JSON (Arquivos Salvos)
Os arquivos JSON em `feed_chef_logs/` sempre salvaram valores `null` corretamente. Isso **não mudou**:
```json
{
  "score_breakdown": {
    "base": 42.5,
    "freshness_factor": null,      // ✅ Correto - não aplicado
    "sentiment_boost": null,       // ✅ Correto - não aplicado
    "trend_boost": null,           // ✅ Correto - não aplicado
    "final_score": 42.5
  }
}
```

### 2. Verificar Logs do Android (Logcat)
Após recompilar e executar o app, os logs devem mostrar:

**Exemplo com modificadores não aplicados:**
```
KITCHEN id=12345 score=42.50 (base=42.50, fresh=N/A, sent=N/A, trend=N/A)
```

**Exemplo com alguns modificadores aplicados:**
```
KITCHEN id=12345 score=31.88 (base=42.50, fresh=0.75, sent=N/A, trend=N/A)
```

**Exemplo com todos aplicados:**
```
KITCHEN id=12345 score=73.50 (base=42.50, fresh=0.75, sent=1.15, trend=1.30)
```

### 3. Verificar Logs Verbose (Debug Detalhado)
Com nível de log VERBOSE, você verá detalhes adicionais:
```
KITCHEN freshness: id=12345 age=120 min, decay=360 min, factor=0.67
KITCHEN sentiment: id=12345 sentiment=-0.2 (not boosted, <= 0.0)
KITCHEN trending: id=12345 trend_score=0.15, threshold=0.30 (not boosted, below threshold)
```

## Comandos para Verificar

### Ver logs em tempo real (logcat)
```bash
adb logcat -s FeedChefDecisions:D FeedEngine:V
```

### Ver apenas logs do Kitchen
```bash
adb logcat | grep "KITCHEN"
```

### Verificar arquivo JSON mais recente
```bash
cd /home/mauriciobc/Documentos/Code/moshidon
python3 -c "
import json
import glob
files = sorted(glob.glob('feed_chef_logs/session_*.json'), reverse=True)
if files:
    with open(files[0], 'r') as f:
        data = json.load(f)
    decisions = data.get('stages', {}).get('kitchen', {}).get('decisions', [])
    if decisions:
        b = decisions[0].get('score_breakdown', {})
        print(f'freshness_factor: {b.get(\"freshness_factor\")}')
        print(f'sentiment_boost: {b.get(\"sentiment_boost\")}')
        print(f'trend_boost: {b.get(\"trend_boost\")}')
"
```

## Resumo

- ✅ **JSON files**: Sempre estiveram corretos (valores null quando não aplicável)
- ✅ **Logcat logs**: Agora mostram "N/A" em vez de "1.0" quando não aplicável
- ✅ **Debug logs**: Novos logs explicam por que boosts não foram aplicados

**Próximos passos**: Recompilar o app e executar novamente para ver os logs corrigidos.

