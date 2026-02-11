# Guia de Validação: Heat Filter = 0 (Feed Reordenado)

## Pré-requisitos

1. APK instalado no dispositivo (já feito)
2. Dispositivo conectado via ADB
3. Acesso ao Feed Chef no app

## Passos para Validação

### 1. Iniciar Coleta de Logs

Execute o script de coleta de logs:

```bash
./collect_heat_filter_logs.sh
```

Ou manualmente:

```bash
adb logcat -v time KitchenRanker:D FeedEngine:D FeedChefBuilderFragment:D "*:S" | tee heat_filter_validation.log
```

### 2. Testar no App

#### Teste 1: Configurar Heat Filter = 0

1. Abra o app Moshidon
2. Navegue até Feed Chef Builder
3. Vá para a aba "Kitchen"
4. Ajuste o slider "Heat" para **0** (extremo esquerdo)
5. Observe o label: deve mostrar **"Off (Reorder Only)"** ou **"Desligado (Apenas Reordenar)"**

**Logs esperados:**
```
FeedChefBuilderFragment: updateHeatLabel called with progress=0
FeedChefBuilderFragment: Setting label to "Off (Reorder Only)"
```

#### Teste 2: Criar Recipe com Heat Filter = 0

1. Configure um recipe simples:
   - Pantry: scope = "federated" (ou "home")
   - Kitchen: Heat Filter = 0
   - Salve o recipe

2. Abra o feed criado

**Logs esperados:**
```
FeedEngine: Starting feed processing for recipe [recipe_id]
FeedEngine: Extended mode: false (ou true se fetchHoursBack > 0)
KitchenRanker: KITCHEN heat: Heat Filter is set to 0 (OFF). Keeping all X posts, just sorted by score.
KitchenRanker: logHeatFilter(0, 0.0, totalCount, totalCount)
```

#### Teste 3: Verificar que Todos os Posts São Mantidos

1. Observe o feed gerado
2. Verifique que **todos** os posts estão presentes (nada foi cortado)
3. Verifique que os posts estão **ordenados por score** (melhor primeiro)

**Logs esperados:**
```
KitchenRanker: applyHeatFilterForModifier: percentileThreshold=0, returning early (no filtering)
KitchenRanker: All X posts kept (0 filtered)
```

#### Teste 4: Comparar com Heat Filter = 50

1. Volte ao Builder
2. Ajuste o slider para **50** (P50)
3. Salve e abra o feed

**Logs esperados:**
```
KitchenRanker: KITCHEN heat: P50 threshold=X.XX, before=Y, after=Z, filtered=W (XX.X%)
```

**Diferença:** Com P50, você verá que alguns posts foram filtrados (after < before).

### 3. Validar Logs Coletados

Procure pelos seguintes padrões nos logs:

#### ✅ Sucesso: Heat Filter = 0

```
KitchenRanker: KITCHEN heat: Heat Filter is set to 0 (OFF). Keeping all X posts, just sorted by score.
KitchenRanker: logHeatFilter(0, 0.0, X, X)  // X = totalCount, 0.0 = threshold, X = afterCount
```

#### ✅ Sucesso: Early Return

```
KitchenRanker: applyHeatFilterForModifier: percentileThreshold=0, returning early
```

#### ❌ Problema: Filtragem Acontecendo

Se você ver logs como:
```
KitchenRanker: KITCHEN heat: P50 threshold=...
KitchenRanker: scored.removeIf(...)
```

Quando `percentileThreshold = 0`, isso indica que a verificação não está funcionando.

#### ❌ Problema: UI Não Atualiza

Se o label não muda para "Off (Reorder Only)" quando progress = 0:
```
FeedChefBuilderFragment: updateHeatLabel called with progress=0
// Mas label ainda mostra "Cool" ou outro valor
```

## Comandos Úteis

### Ver logs em tempo real (filtrado)
```bash
adb logcat -v time | grep -E "(KitchenRanker|FeedEngine|Heat Filter|percentileThreshold)"
```

### Ver apenas logs do KitchenRanker
```bash
adb logcat -s KitchenRanker:D
```

### Ver logs do FeedEngine
```bash
adb logcat -s FeedEngine:D
```

### Salvar logs para análise
```bash
adb logcat -v time > full_logs_$(date +%Y%m%d_%H%M%S).txt
```

### Limpar logs antes de testar
```bash
adb logcat -c
```

## Validação de Cenários Específicos

### Cenário 1: Heat Filter = 0 + fetchHoursBack = 8

**Configuração:**
```json
{
  "pantry": {
    "fetch_hours_back": 8
  },
  "kitchen": {
    "modifiers": [
      { "type": "heat", "percentile_threshold": 0 }
    ]
  }
}
```

**Logs esperados:**
```
FeedEngine: Extended mode: true
FeedEngine: Starting PASS 1: FAST PASS
FeedEngine: Starting PASS 2: BACKGROUND PASS
KitchenRanker: KITCHEN heat: Heat Filter is set to 0 (OFF). Keeping all X posts
```

### Cenário 2: Heat Filter = 0 + Outros Modificadores

**Configuração:**
```json
{
  "kitchen": {
    "modifiers": [
      { "type": "heat", "percentile_threshold": 0 },
      { "type": "freshness", "decay_minutes": 360 },
      { "type": "trending" }
    ]
  }
}
```

**Validação:** Heat Filter = 0 não deve interferir com outros modificadores. Todos devem funcionar normalmente.

## Checklist de Validação

- [ ] Label mostra "Off (Reorder Only)" quando slider = 0
- [ ] Log mostra "Heat Filter is set to 0 (OFF)"
- [ ] Log mostra "Keeping all X posts" (onde X = total de posts)
- [ ] Log mostra `logHeatFilter(0, 0.0, X, X)` (0 removidos)
- [ ] Todos os posts são mantidos no feed
- [ ] Posts estão ordenados por score (melhor primeiro)
- [ ] Comparação com P50 mostra diferença (P50 filtra, 0 não filtra)
- [ ] Extended mode funciona corretamente com Heat Filter = 0
- [ ] Outros modificadores funcionam normalmente

## Problemas Conhecidos e Soluções

### Problema: Logs não aparecem

**Solução:** Verifique se o app está em modo DEBUG:
```bash
adb shell setprop log.tag.KitchenRanker DEBUG
adb shell setprop log.tag.FeedEngine DEBUG
```

### Problema: Label não atualiza

**Solução:** Verifique se a string resource foi adicionada:
```bash
adb shell dumpsys activity | grep -A 5 "feed_chef_heat_off"
```

## Análise de Logs Coletados

Após coletar os logs, você pode analisar:

1. **Contagem de posts:**
   ```bash
   grep "Keeping all" heat_filter_validation.log
   ```

2. **Verificar early return:**
   ```bash
   grep "returning early" heat_filter_validation.log
   ```

3. **Comparar filtragem:**
   ```bash
   grep "logHeatFilter" heat_filter_validation.log
   ```

4. **Verificar UI:**
   ```bash
   grep "updateHeatLabel" heat_filter_validation.log
   ```
