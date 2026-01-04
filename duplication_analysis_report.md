# Análise de Duplicação de Posts - Receita "Teste recipe"

**Data:** 2026-01-04  
**Receita ID:** `3ef2f651-3869-4eeb-8c22-08220484e823`

---

## 📊 Resumo Executivo

### ✅ Boas Notícias
- **Nenhuma duplicação dentro da mesma sessão**: Cada post aparece apenas uma vez por sessão (ordered/displayed)
- **Deduplicação funcionando**: A lógica de deduplicação está funcionando corretamente dentro de cada refresh

### ⚠️ Problema Identificado
- **Posts aparecendo em múltiplas sessões (refreshs)**: Alguns posts aparecem repetidamente em diferentes refreshs/paginações
- **43 posts únicos aparecem em 44 sessões diferentes**: Isso significa que os mesmos posts estão sendo retornados em quase todos os refreshs

---

## 🔍 Análise Detalhada

### Estatísticas
- **Total de sessões:** 44
- **Posts únicos:** 43
- **Posts que aparecem em múltiplas sessões:** 43 (100%)

### Posts Mais Frequentes
| Post ID | Sessões | Taxa de Presença |
|---------|---------|------------------|
| `115838228613542917` | 37 sessões | **84.1%** |
| `115838316106029269` | 34 sessões | 77.3% |
| `115838335619687097` | 34 sessões | 77.3% |
| `115838334300584924` | 34 sessões | 77.3% |
| `115838198541864706` | 33 sessões | 75.0% |

**⚠️ Observação Crítica:** 
- O post mais frequente aparece em **37 de 44 sessões (84.1%)**
- Isso significa que em **84% dos refreshs**, o usuário vê os mesmos posts
- **33 dos 43 posts** aparecem em múltiplas sessões (77% dos posts)
- Cada sessão tem 2 eventos (ordered + displayed), por isso a contagem anterior mostrava 74 eventos

---

## 🔎 Causas Prováveis

### 1. **Falta de Deduplicação Entre Refreshs**
O método `deduplicateFeed()` deduplica apenas contra `getData()`, mas:
- Em pull-to-refresh, `getData()` pode ser limpo antes de adicionar novos posts
- Posts podem ser adicionados novamente se não houver persistência entre refreshs

### 2. **More Like This Retornando Mesmos Posts**
A busca "More Like This" pode estar retornando os mesmos posts em cada refresh porque:
- As hashtags/keywords não mudam
- A busca API retorna resultados similares
- Não há cache ou filtro contra posts já mostrados

### 3. **Paginação Não Funcionando Corretamente**
Se a paginação não está avançando (`maxID` não está sendo atualizado), os mesmos posts serão retornados em cada refresh.

### 4. **Posts com Score Alto Sempre no Topo**
Posts com score alto (ex: `115838198541864706` com score 6.795) sempre aparecem no topo, fazendo com que sejam mostrados em todos os refreshs.

---

## 🛠️ Recomendações de Correção

### 1. **Melhorar Deduplicação Entre Refreshs**
```java
// Em FeedChefTimelineFragment.onCompleteWithResult()
// Adicionar cache persistente de posts já mostrados
private Set<String> allSeenPostIds = new HashSet<>();

// Antes de adicionar novos posts
for (Status s : newItems) {
    if (!allSeenPostIds.contains(s.id)) {
        allSeenPostIds.add(s.id);
        // Adicionar ao feed
    }
}
```

### 2. **Adicionar Filtro de "Já Vistos" no More Like This**
```java
// Em FeedEngineImpl.fetchMoreLikeThisSearch()
// Excluir posts que já foram mostrados anteriormente
// Passar lista de IDs já vistos como parâmetro
```

### 3. **Implementar Cache de Posts Recentes**
Manter um cache dos últimos N posts mostrados (ex: últimos 100) e excluí-los de novas buscas.

### 4. **Melhorar Paginação**
Garantir que `maxID` está sendo atualizado corretamente e que a paginação está avançando.

### 5. **Adicionar Opção "Ocultar Posts Já Vistos"**
Permitir que o usuário escolha se quer ver posts que já foram mostrados anteriormente.

---

## 📈 Impacto

### Para o Usuário
- **Experiência negativa**: Ver os mesmos posts repetidamente
- **Falta de novidade**: Feed parece "travado" com os mesmos conteúdos
- **Engajamento reduzido**: Usuário pode parar de usar o feed

### Para o Sistema
- **Performance**: Processamento desnecessário dos mesmos posts
- **API calls**: Buscas retornando resultados duplicados
- **Armazenamento**: Logs maiores com dados repetidos

---

## ✅ Conclusão

A duplicação **não é um bug técnico** (não há posts duplicados na mesma lista), mas sim um **problema de UX**: os mesmos posts aparecem em múltiplos refreshs porque:

1. Não há deduplicação persistente entre refreshs
2. More Like This retorna resultados similares
3. Posts com score alto sempre aparecem no topo

**Ação recomendada:** Implementar cache de posts já mostrados e filtrar esses posts de novas buscas/paginações.
