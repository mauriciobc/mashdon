# Revisão dos Logs de Decisões do Algoritmo de Alcance (Network Reach)

**Data:** 2025-11-26  
**Arquivo analisado:** `recipe_decisions_latest.json`

## 🔍 Problema Identificado

### Situação Atual

O algoritmo de network reach está sendo aplicado **após** o estágio DIET, mas os logs não estão capturando corretamente as decisões de network reach. 

**Problema principal:** O método `logDietPassed()` está sendo chamado duas vezes para o mesmo post:
1. Primeira chamada em `passDiet()` com checks genéricos (keyword_blocklist, must_have_alt_text, etc)
2. Segunda chamada em `applyNetworkReachFilter()` apenas com `network_reach`

Como `logDietPassed()` sempre cria uma **nova entrada** de decisão, isso resulta em:
- Entradas duplicadas no log, OU
- A segunda entrada sobrescreve a primeira (perdendo os checks genéricos)

### Evidência no Log Atual

No arquivo `recipe_decisions_latest.json`, todos os posts que passaram no DIET mostram apenas os checks genéricos:

```json
{
  "author": "CAPETOK@mastodon.social",
  "checks": {
    "keyword_blocklist": "pass",
    "no_sensitive_media": false,
    "min_content_length": 0,
    "must_have_alt_text": false
  },
  "post_id": "115617094247412960",
  "verdict": "PASSED"
}
```

**Falta o campo `network_reach`** nos checks, mesmo que o filtro tenha sido aplicado (conforme documentado em `RECIPE_DECISIONS_VERIFICATION.md`).

## 📊 Análise do Código

### Fluxo Atual

```406:499:mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java
private List<Status> applyNetworkReachFilter(List<Status> input, FeedRecipe.NetworkReachConfig config, FeedDecisionLogger logger) {
    // ... código de filtragem ...
    
    // Para cada post que passa:
    logger.logDietPassed(status, Map.of("network_reach", degrees));
    
    // Para posts filtrados:
    logger.logDietDecision(status, "FILTERED", "network_reach", "degree " + degrees + " > " + maxDegrees);
}
```

### Problema no Logger

```89:103:mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedDecisionLogger.java
public void logDietPassed(Status status, Map<String, Object> checks) {
    DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
    decision.postId = status.id;
    decision.author = status.account != null ? 
            (status.account.username + "@" + getHost(status.account.url)) : "unknown";
    decision.verdict = "PASSED";
    decision.checks = checks;  // ⚠️ Substitui completamente, não mescla
    
    synchronized (currentLog.stages.diet.decisions) {
        currentLog.stages.diet.decisions.add(decision);  // ⚠️ Adiciona nova entrada
    }
}
```

## 🎯 Soluções Propostas

### Opção 1: Mesclar Checks na Entrada Existente (Recomendada)

Modificar `logDietPassed()` para procurar uma entrada existente do mesmo post e mesclar os checks:

```java
public void logDietPassed(Status status, Map<String, Object> checks) {
    synchronized (currentLog.stages.diet.decisions) {
        // Procurar entrada existente
        DecisionLog.DietDecision existing = null;
        for (DecisionLog.DietDecision d : currentLog.stages.diet.decisions) {
            if (d.postId.equals(status.id) && "PASSED".equals(d.verdict)) {
                existing = d;
                break;
            }
        }
        
        if (existing != null) {
            // Mesclar checks
            if (existing.checks == null) {
                existing.checks = new HashMap<>();
            }
            existing.checks.putAll(checks);
        } else {
            // Criar nova entrada
            DecisionLog.DietDecision decision = new DecisionLog.DietDecision();
            decision.postId = status.id;
            decision.author = status.account != null ? 
                    (status.account.username + "@" + getHost(status.account.url)) : "unknown";
            decision.verdict = "PASSED";
            decision.checks = checks;
            currentLog.stages.diet.decisions.add(decision);
        }
    }
}
```

### Opção 2: Passar Todos os Checks Juntos

Modificar `applyNetworkReachFilter()` para receber os checks existentes e mesclá-los antes de logar:

```java
// Em applyNetworkReachFilter, buscar checks existentes antes de logar
Map<String, Object> existingChecks = getExistingChecks(status.id);
existingChecks.put("network_reach", degrees);
logger.logDietPassed(status, existingChecks);
```

### Opção 3: Criar Método Específico para Atualizar Checks

Criar um novo método `updateDietChecks()` que apenas atualiza os checks de uma entrada existente:

```java
public void updateDietChecks(String postId, Map<String, Object> additionalChecks) {
    synchronized (currentLog.stages.diet.decisions) {
        for (DecisionLog.DietDecision d : currentLog.stages.diet.decisions) {
            if (d.postId.equals(postId) && "PASSED".equals(d.verdict)) {
                if (d.checks == null) {
                    d.checks = new HashMap<>();
                }
                d.checks.putAll(additionalChecks);
                return;
            }
        }
    }
}
```

## 📈 Impacto Esperado

Após a correção, os logs devem mostrar:

```json
{
  "author": "CAPETOK@mastodon.social",
  "checks": {
    "keyword_blocklist": "pass",
    "no_sensitive_media": false,
    "min_content_length": 0,
    "must_have_alt_text": false,
    "network_reach": 1  // ✅ Agora incluído
  },
  "post_id": "115617094247412960",
  "verdict": "PASSED"
}
```

## ✅ Verificações Necessárias

1. **Posts filtrados por network reach** devem aparecer com `verdict: "FILTERED"` e `reason: "network_reach"`
2. **Posts com grau desconhecido** devem mostrar `network_reach: "unknown (included)"` ou `"unknown (excluded)"`
3. **Posts próprios** devem mostrar `network_reach: "self"`
4. **Posts com grau válido** devem mostrar `network_reach: <número>` (ex: 1, 2, etc)

## ✅ Correção Implementada

**Status:** ✅ **IMPLEMENTADO**

A correção foi implementada usando a **Opção 1** (mesclar checks na entrada existente).

### Mudanças Realizadas

O método `logDietPassed()` foi modificado para:
1. Procurar uma entrada existente do mesmo post com `verdict: "PASSED"`
2. Se encontrar, mesclar os novos checks com os checks existentes
3. Se não encontrar, criar uma nova entrada normalmente

### Código Modificado

```89:125:mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedDecisionLogger.java
public void logDietPassed(Status status, Map<String, Object> checks) {
    // Agora procura entrada existente e mescla checks
    // Em vez de sempre criar nova entrada
}
```

## 🔧 Próximos Passos

1. ✅ ~~Implementar a correção (recomendada: Opção 1)~~ **CONCLUÍDO**
2. ⏳ Testar com uma receita que tenha network reach habilitado
3. ⏳ Verificar que os logs agora incluem informações completas de network reach
4. ⏳ Atualizar documentação se necessário

## 📝 Notas Adicionais

- O algoritmo de network reach está funcionando corretamente (filtrou 50% dos posts conforme esperado)
- O problema é apenas na **captura dos logs**, não na lógica de filtragem
- A correção não deve afetar o comportamento do algoritmo, apenas melhorar a visibilidade das decisões

