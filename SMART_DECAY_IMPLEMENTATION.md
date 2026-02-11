# Implementação: Smart Decay (Freshness Adaptativo)

## Problema Resolvido

O toggle de Freshness estava **hardcoded** para aplicar um decaimento de **360 minutos (6 horas)**, independentemente da janela de tempo configurada no Pantry.

**Consequência:** Se o usuário configura uma janela de **12 horas** ("Fed Trendy"), mas o freshness aplica decaimento de **6 horas**, a segunda metade da lista (posts de 6-12h) é "matada" matematicamente antes mesmo de ter chance de competir.

## Solução Implementada: Smart Decay

O freshness modifier agora se adapta automaticamente à janela de tempo configurada:

- **Se `fetchHoursBack = 0` (padrão):** Usa 360 minutos (6h) como fallback
- **Se `fetchHoursBack > 0`:** Usa `fetchHoursBack * 90` minutos (1.5x da janela)

### Exemplos

| Janela Configurada | Decay Calculado | Efeito |
|-------------------|-----------------|--------|
| 0h (padrão) | 360 min (6h) | Comportamento padrão |
| 2h | 180 min (3h) | Decay suave para janela curta |
| 8h | 720 min (12h) | Decay alinhado com janela |
| 12h | 1080 min (18h) | Decay gentil, preserva posts antigos |
| 24h | 2160 min (36h) | Decay muito gentil para janela longa |

## Mudanças no Código

### 1. Método `updateFreshnessModifier` (linha ~1687)

**Antes:**
```java
private void updateFreshnessModifier(boolean enabled) {
    if (enabled) {
        updateModifier("freshness", mod -> mod.decayMinutes = 360);
    } else {
        removeModifier("freshness");
    }
}
```

**Depois:**
```java
private void updateFreshnessModifier(boolean enabled) {
    if (enabled) {
        updateModifier("freshness", mod -> {
            // Smart Decay: Adapt freshness decay to match the time window
            int fetchHours = 0;
            if (currentRecipe.pantry != null) {
                fetchHours = currentRecipe.pantry.fetchHoursBack;
            }
            
            // Calculate smart decay: use fetchHours * 90 (1.5x for gentler decay)
            // If fetchHours is 0 (default), use 360 minutes (6h) as fallback
            int smartDecayMinutes = (fetchHours > 0) ? (fetchHours * 90) : 360;
            
            mod.decayMinutes = smartDecayMinutes;
            
            if (BuildConfig.DEBUG) {
                Log.d("FeedChef", String.format(
                    "Smart Decay: Adjusted freshness to %d minutes (%.1f hours) based on window of %d hours",
                    smartDecayMinutes, smartDecayMinutes / 60.0, fetchHours));
            }
        });
    } else {
        removeModifier("freshness");
    }
}
```

### 2. Listener do History Slider (linha ~900)

Adicionada atualização automática do freshness quando a janela de tempo muda:

```java
// Smart Decay: Update freshness modifier if it's already enabled
// This ensures the decay adjusts when the time window changes
if (freshnessCheck != null && freshnessCheck.isChecked()) {
    updateFreshnessModifier(true);
}
```

## Benefícios

1. **Alinhamento Matemático:** O decaimento agora está alinhado com a janela de busca
2. **UI Limpa:** O usuário continua vendo apenas um toggle simples ("Considerar Idade")
3. **Comportamento Inteligente:** O sistema se adapta automaticamente ao contexto da receita
4. **Preservação de Posts Antigos:** Posts de 10h em uma janela de 12h ainda têm pontuação decente

## Impacto no "Fed Trendy"

**Antes:**
- Janela: 12h
- Decay: 6h (360 min)
- **Problema:** Posts de 6-12h eram penalizados demais

**Depois:**
- Janela: 12h
- Decay: 18h (1080 min)
- **Resultado:** Posts de 6-12h mantêm pontuação competitiva

## Validação

Para validar a correção:

1. **Criar/Editar Recipe "Fed Trendy":**
   - Configurar `fetchHoursBack = 12`
   - Ativar Freshness toggle
   - Verificar logs: `Smart Decay: Adjusted freshness to 1080 minutes (18.0 hours)`

2. **Verificar Distribuição de Idade:**
   - Após correção, posts de 6-12h devem aparecer mais frequentemente
   - Distribuição deve ser mais balanceada

3. **Comparar com AlgorithmicTimeline:**
   - Comportamento deve ser mais similar agora

## Próximos Passos

1. **Testar no dispositivo:** Validar comportamento com recipe "Fed Trendy"
2. **Monitorar logs:** Verificar se Smart Decay está sendo aplicado corretamente
3. **Ajustar multiplicador (opcional):** Se necessário, ajustar de 1.5x (90) para outro valor
