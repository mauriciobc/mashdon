# Bug Report: Trending Modifier Não Está Sendo Salvo Corretamente

## 🔴 Problema Identificado

Quando o toggle de **Trending Topics** é ligado na UI, o modificador pode não estar sendo salvo corretamente na receita devido a valores padrão não inicializados nos sliders.

## 📋 Análise do Código

### Localização do Bug

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/fragments/FeedChefBuilderFragment.java`

**Método:** `updateTrendingModifier(boolean enabled)` (linha ~1265)

### Código Problemático

```java
private void updateTrendingModifier(boolean enabled) {
    if (enabled) {
        updateModifier("trending", mod -> {
            // timeWindowHours: 1-168 (1 hour to 7 days), ensure minimum of 1
            int progress = trendingTimeWindowSlider.getProgress();
            mod.timeWindowHours = Math.max(1, progress);
            // growthThreshold: 0.0-1.0
            mod.growthThreshold = trendingGrowthThresholdSlider.getProgress() / 100.0;
        });
    } else {
        removeModifier("trending");
    }
}
```

### Problema

Quando o toggle é ligado pela primeira vez:

1. **`updateTrendingModifier(true)` é chamado imediatamente** (linha 880)
2. **Os sliders podem ainda ter valores padrão (0)** se não foram inicializados
3. Isso resulta em:
   - `timeWindowHours = Math.max(1, 0) = 1` ✅ (OK, mas pode não ser o valor desejado)
   - `growthThreshold = 0 / 100.0 = 0.0` ❌ (PROBLEMA - threshold zero pode não funcionar)

### Fluxo do Problema

```
Usuário liga toggle → updateTrendingModifier(true) → 
Lê slider values (podem ser 0) → Salva com valores inválidos →
Receita salva sem trending ou com valores incorretos
```

## 🔍 Verificação Adicional

### Quando Carrega Receita Existente

O código **funciona corretamente** quando carrega uma receita existente (linhas 1161-1184):

```java
if (trendingSwitch != null) {
    trendingSwitch.setChecked(true);
}
if (trendingControls != null) {
    trendingControls.setVisibility(View.VISIBLE);
}
if (trendingTimeWindowSlider != null && mod.timeWindowHours != null) {
    int hours = Math.max(1, mod.timeWindowHours);
    trendingTimeWindowSlider.setProgress(hours); // ✅ Inicializa corretamente
    // ...
}
if (trendingGrowthThresholdSlider != null && mod.growthThreshold != null) {
    trendingGrowthThresholdSlider.setProgress((int)(mod.growthThreshold * 100)); // ✅ Inicializa corretamente
    // ...
}
```

### Quando Cria Nova Receita

O problema ocorre quando:
- Usuário cria uma nova receita
- Liga o toggle de Trending pela primeira vez
- Os sliders não foram inicializados com valores padrão

## 🛠️ Solução Proposta

### Opção 1: Inicializar Sliders com Valores Padrão (Recomendado)

Modificar o listener do toggle para inicializar os sliders antes de salvar:

```java
if (trendingSwitch != null) {
    trendingSwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
        if (trendingControls != null) {
            trendingControls.setVisibility(isChecked ? View.VISIBLE : View.GONE);
        }
        
        // ✅ NOVO: Inicializar sliders com valores padrão se ainda não foram inicializados
        if (isChecked) {
            if (trendingTimeWindowSlider != null && trendingTimeWindowSlider.getProgress() == 0) {
                trendingTimeWindowSlider.setProgress(24); // Default: 24 horas
            }
            if (trendingGrowthThresholdSlider != null && trendingGrowthThresholdSlider.getProgress() == 0) {
                trendingGrowthThresholdSlider.setProgress(30); // Default: 30%
            }
        }
        
        updateTrendingModifier(isChecked);
    });
}
```

### Opção 2: Usar Valores Padrão no updateTrendingModifier

Modificar o método para usar valores padrão se os sliders não foram inicializados:

```java
private void updateTrendingModifier(boolean enabled) {
    if (enabled) {
        updateModifier("trending", mod -> {
            // ✅ NOVO: Usar valores padrão se sliders não foram inicializados
            int timeWindowProgress = trendingTimeWindowSlider != null 
                ? trendingTimeWindowSlider.getProgress() 
                : 24; // Default: 24 horas
            mod.timeWindowHours = Math.max(1, timeWindowProgress);
            
            int thresholdProgress = trendingGrowthThresholdSlider != null 
                ? trendingGrowthThresholdSlider.getProgress() 
                : 30; // Default: 30%
            mod.growthThreshold = thresholdProgress / 100.0;
        });
    } else {
        removeModifier("trending");
    }
}
```

### Opção 3: Inicializar Sliders no onCreateView

Inicializar os sliders com valores padrão quando a view é criada:

```java
// No método setupKitchenTab ou similar
if (trendingTimeWindowSlider != null) {
    // Definir max e valores padrão
    trendingTimeWindowSlider.setMax(168); // 7 dias
    trendingTimeWindowSlider.setProgress(24); // Default: 24 horas
}

if (trendingGrowthThresholdSlider != null) {
    // Definir max e valores padrão
    trendingGrowthThresholdSlider.setMax(100);
    trendingGrowthThresholdSlider.setProgress(30); // Default: 30%
}
```

## ✅ Recomendação

**Implementar Opção 1 + Opção 3** para garantir:
1. Sliders sempre têm valores padrão quando a view é criada
2. Valores são atualizados quando o toggle é ligado pela primeira vez
3. Comportamento consistente em todos os cenários

## 🧪 Teste

Após a correção, testar:

1. ✅ Criar nova receita
2. ✅ Ligar toggle de Trending Topics
3. ✅ Verificar se modificador é salvo na receita
4. ✅ Verificar se valores padrão são aplicados (24h, 30%)
5. ✅ Ajustar sliders e verificar se valores são salvos corretamente
6. ✅ Desligar e ligar toggle novamente - valores devem ser preservados

## 📝 Valores Padrão Sugeridos

- **Time Window:** 24 horas (1 dia)
- **Growth Threshold:** 30% (0.3)

Esses valores são razoáveis e permitem detectar trending topics sem ser muito restritivo.

---

**Status:** 🔴 Bug Confirmado  
**Prioridade:** Alta  
**Impacto:** Trending modifier não funciona quando toggle é ligado pela primeira vez

