# Code Review: Inconsistência Potencial de Métricas - MoreLikeThisAnalytics

> **Data:** 04/01/2025  
> **Arquivo Afetado:** `MoreLikeThisAnalytics.java`  
> **Severidade:** Média-Alta  
> **Categoria:** Qualidade de Código / Consistência de Dados

---

## 📋 Resumo do Problema

Os métodos `trackClick()` e `trackEngagement()` não verificam se o post foi impresso primeiro, o que pode resultar em métricas matematicamente inconsistentes (CTR > 100% ou engagement rate > 100%).

---

## 🔍 Evidências Encontradas

### 1. Código Afetado

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java`

```86:90:mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java
    public void trackClick(String statusId) {
        if (sourceStatusId != null && statusId != null) {
            clickedStatusIds.add(statusId);
        }
    }
```

```98:106:mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java
    public void trackEngagement(String statusId, String type) {
        if (sourceStatusId != null && statusId != null) {
            engagedStatusIds.add(statusId);
            
            if (BuildConfig.DEBUG) {
                Log.d(TAG, "Engagement: " + type + " on " + truncateId(statusId));
            }
        }
    }
```

### 2. Cálculo de Métricas (Potencial Problema)

```138:139:mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java
        double ctr = impressions > 0 ? (double) clicks / impressions : 0;
        double engagementRate = impressions > 0 ? (double) engagements / impressions : 0;
```

**Análise:** Se `clickedStatusIds.size() > impressedStatusIds.size()`, o CTR será > 100%. O mesmo ocorre com engagement rate.

### 3. Método de Impressão

```72:79:mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java
    public void trackImpression(String statusId) {
        if (sourceStatusId != null && statusId != null) {
            // Don't count the source post itself as an impression
            if (!statusId.equals(sourceStatusId)) {
                impressedStatusIds.add(statusId);
            }
        }
    }
```

**Observação:** `trackImpression()` exclui o `sourceStatusId` das impressões, mas `trackClick()` e `trackEngagement()` não fazem essa verificação.

### 4. Contexto de Uso

**Engagement tracking:**
- Chamado em `FooterStatusDisplayItem.java` (linhas 296, 339, 448) quando usuário favorita, faz boost ou responde
- Método `trackMoreLikeThisEngagement()` verifica se MLT está ativo antes de chamar

**Click tracking:**
- Método `trackClick()` existe mas **não foi encontrada nenhuma chamada no código**
- Pode ser código preparado para uso futuro ou código órfão

**Impression tracking:**
- Método `trackMoreLikeThisImpression()` existe em `FeedChefTimelineFragment.java`
- **Não foram encontradas chamadas ativas** para este método no código atual

### 5. Cenários de Problema

#### Cenário 1: Race Condition
1. Usuário engaja um post (favoritar, boost, reply) antes que `trackImpression()` seja chamado
2. `trackEngagement()` adiciona ao `engagedStatusIds`
3. `trackImpression()` nunca é chamado (ou é chamado depois)
4. Resultado: `engagements > impressions` → engagement rate > 100%

#### Cenário 2: Engajamento via Notificações/Compartilhamentos
1. Usuário recebe notificação ou compartilhamento de um post MLT
2. Engaja diretamente da notificação (sem ver o post na timeline MLT)
3. `trackEngagement()` é chamado, mas `trackImpression()` nunca foi
4. Resultado: Métrica inconsistente

#### Cenário 3: Source Status Engagement
1. Usuário engaja o post fonte (`sourceStatusId`)
2. `trackEngagement()` adiciona ao set
3. `trackImpression()` não adiciona o source (linha 75)
4. Se houver clicks/engagements no source, pode causar inconsistências

---

## 📊 Avaliação de Impacto

### Severidade: **MÉDIA-ALTA**

**Razões:**
- ✅ **Matematicamente incorreto:** Métricas > 100% violam definições padrão de analytics
- ⚠️ **Dados potencialmente enganosos:** Pode mascarar problemas reais ou inflar métricas
- ⚠️ **Impacto funcional limitado:** Sistema continua funcionando, mas dados são imprecisos
- ⚠️ **Dependência de timing:** Problema pode não ocorrer sempre, dificultando reprodução

### Escopo de Afetação

- **Arquivo único:** `MoreLikeThisAnalytics.java`
- **Feature específica:** Analytics de "More Like This"
- **Impacto no sistema:** Isolado - não afeta funcionalidade core
- **Visibilidade:** Apenas em logs (debug e release)

---

## 💡 Recomendações

### Opção 1: Adicionar ao impressedStatusIds (Recomendada)

**Vantagens:**
- ✅ Solução simples e direta
- ✅ Alinha com lógica: se usuário clicou/engajou, o post foi "visto" de alguma forma
- ✅ Garante consistência matemática (CTR/engagement rate ≤ 100%)
- ✅ Não quebra código existente

**Desvantagens:**
- ⚠️ Pode inflar contagem de impressões (mas é aceitável para analytics)
- ⚠️ Não distingue entre impressões "visuais" e "interativas"

**Implementação proposta:**
```java
public void trackClick(String statusId) {
    if (sourceStatusId != null && statusId != null) {
        // Ensure clicked posts are counted as impressed
        if (!statusId.equals(sourceStatusId)) {
            impressedStatusIds.add(statusId);
        }
        clickedStatusIds.add(statusId);
    }
}

public void trackEngagement(String statusId, String type) {
    if (sourceStatusId != null && statusId != null) {
        // Ensure engaged posts are counted as impressed
        if (!statusId.equals(sourceStatusId)) {
            impressedStatusIds.add(statusId);
        }
        engagedStatusIds.add(statusId);
        
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Engagement: " + type + " on " + truncateId(statusId));
        }
    }
}
```

### Opção 2: Filtrar no logSessionEnd()

**Vantagens:**
- ✅ Preserva dados brutos (útil para debug)
- ✅ Permite análise posterior de discrepâncias

**Desvantagens:**
- ⚠️ Mais complexo
- ⚠️ Não resolve o problema na raiz
- ⚠️ Métricas calculadas ainda podem estar incorretas se usadas em outros lugares

**Implementação:**
```java
// Calcular apenas cliques/engagements que também foram impressos
int clicks = (int) clickedStatusIds.stream()
    .filter(impressedStatusIds::contains)
    .count();
int engagements = (int) engagedStatusIds.stream()
    .filter(impressedStatusIds::contains)
    .count();
```

### Opção 3: Documentar como Comportamento Esperado

**Quando usar:**
- Se engajamentos via notificações/compartilhamentos são comportamento esperado e desejado
- Se a métrica de "impressões" deve ser apenas visual

**Desvantagens:**
- ❌ Ainda resulta em métricas > 100%, o que é confuso
- ❌ Não resolve o problema de inconsistência

---

## ✅ Recomendação Final

**Aplicar Opção 1** (adicionar ao impressedStatusIds) por ser:
1. A solução mais simples e direta
2. Alinhada com padrões de analytics (engajamento implica impressão)
3. Garante consistência matemática
4. Não tem impactos negativos significativos

**Considerações adicionais:**
- O método `trackClick()` existe mas não é usado - considerar removê-lo ou implementar seu uso
- Verificar se `trackMoreLikeThisImpression()` está sendo chamado corretamente - pode haver problema maior se impressões não estão sendo rastreadas

---

## 📝 Ação Sugerida

**Correção imediata:** Implementar Opção 1  
**Investigação adicional:** Verificar por que `trackClick()` não é usado e se `trackImpression()` está sendo chamado

---

## 🔗 Referências

- Arquivo principal: `MoreLikeThisAnalytics.java`
- Uso de engagement: `FooterStatusDisplayItem.java:658-664`
- Wrapper de impressão: `FeedChefTimelineFragment.java:992-996`
