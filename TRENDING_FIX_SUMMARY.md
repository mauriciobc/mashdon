# Correção: Trending Modifier UI Bug

## ✅ Problema Resolvido

O modificador de **Trending Topics** não estava sendo salvo corretamente quando o toggle era ligado pela primeira vez, devido a valores padrão não inicializados nos sliders.

## 🔧 Correções Aplicadas

### 1. Inicialização de Valores Padrão no Toggle

**Arquivo:** `FeedChefBuilderFragment.java`  
**Localização:** Listener do `trendingSwitch` (linha ~875)

**Mudança:**
- Quando o toggle é ligado, os sliders são inicializados com valores padrão se ainda não foram configurados:
  - **Time Window:** 24 horas (padrão)
  - **Growth Threshold:** 30% (padrão)

### 2. Validação no updateTrendingModifier

**Arquivo:** `FeedChefBuilderFragment.java`  
**Localização:** Método `updateTrendingModifier()` (linha ~1265)

**Mudança:**
- Adicionada validação para usar valores padrão se os sliders não estiverem inicializados ou tiverem valores inválidos
- Garante que sempre há valores válidos mesmo se os sliders não estiverem disponíveis

## 📋 Valores Padrão

- **Time Window:** 24 horas (1 dia)
- **Growth Threshold:** 30% (0.3)

Esses valores são razoáveis e permitem detectar trending topics sem ser muito restritivo.

## 🧪 Como Testar

1. ✅ Criar uma nova receita
2. ✅ Ligar o toggle de "Trending Topics"
3. ✅ Verificar se o modificador é salvo na receita com valores padrão (24h, 30%)
4. ✅ Ajustar os sliders e verificar se os valores são salvos corretamente
5. ✅ Desligar e ligar o toggle novamente - valores devem ser preservados
6. ✅ Compartilhar a receita e verificar se o deep link contém o modificador de trending

## 🔍 Verificação

Para verificar se a correção funcionou:

1. Use o script de verificação:
   ```bash
   python3 recipe_configuration_check.py "moshidon://feedchef?recipe=..."
   ```

2. Verifique se o JSON da receita contém:
   ```json
   {
     "type": "trending",
     "time_window_hours": 24,
     "growth_threshold": 0.3
   }
   ```

3. Execute o feed e verifique os logs de decisão para confirmar que `trend_boost` está sendo aplicado.

## 📝 Notas

- A correção é **backward compatible** - receitas existentes continuam funcionando
- Valores padrão são aplicados apenas quando necessário (sliders não inicializados)
- Usuários podem ajustar os valores padrão através dos sliders

---

**Status:** ✅ Corrigido  
**Data:** 2025-01-26  
**Arquivos Modificados:**
- `mastodon/src/main/java/org/joinmastodon/android/fragments/FeedChefBuilderFragment.java`

