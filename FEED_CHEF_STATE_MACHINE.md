# Feed Chef / Algorithmic Timelines - State Machine Diagram

## Diagrama Visual ASCII

```
┌─────────────────────────────────────────────────────────────────────────┐
│                    FEED CHEF STATE MACHINE                              │
└─────────────────────────────────────────────────────────────────────────┘

    [*] (Fragment Created)
     │
     ▼
  ┌───────┐
  │ IDLE  │ ◄────────────────────────────────────────────────────┐
  └───┬───┘                                                      │
      │                                                           │
      ├─ onAttach() →                                            │
      │                                                           │
      ▼                                                           │
  ┌───────────────┐                                              │
  │ INITIALIZING  │                                              │
  │ - Load Recipe │                                              │
  │ - Init Engine │                                              │
  │ - Preload     │                                              │
  └───────┬───────┘                                              │
          │                                                       │
          ▼                                                       │
      ┌────────┐                                                 │
      │LOADING │                                                 │
      └───┬────┘                                                 │
          │                                                       │
          ├─ processFeed() →                                     │
          │                                                       │
          ▼                                                       │
  ╔═══════════════════════════════════════════════════════╗     │
  ║         STAGE 1: PANTRY (Fetch & Aggregate)           ║     │
  ╠═══════════════════════════════════════════════════════╣     │
  ║                                                        ║     │
  ║  ┌──────────────┐  ┌──────────────┐  ┌─────────────┐ ║     │
  ║  │Fetch Scope   │  │Fetch Hashtags│  │Fetch More   │ ║     │
  ║  │(Home/Local/  │  │(max 3)       │  │Like This    │ ║     │
  ║  │Federated/    │  │              │  │(if active)  │ ║     │
  ║  │List)         │  │              │  │             │ ║     │
  ║  └──────┬───────┘  └──────┬───────┘  └──────┬──────┘ ║     │
  ║         │                  │                  │        ║     │
  ║         └──────────────────┴──────────────────┘        ║     │
  ║                        │                               ║     │
  ║                        ▼                               ║     │
  ║                 ┌──────────────┐                      ║     │
  ║                 │ Deduplicate  │                      ║     │
  ║                 │ & Merge      │                      ║     │
  ║                 └──────────────┘                      ║     │
  ╚═══════════════════════════════════════════════════════╝     │
          │                                                       │
          ▼                                                       │
  ╔═══════════════════════════════════════════════════════╗     │
  ║          STAGE 2: DIET (Hard Filtering)              ║     │
  ╠═══════════════════════════════════════════════════════╣     │
  ║                                                        ║     │
  ║  ┌──────────────┐                                       ║     │
  ║  │Check Keywords│ ───┐                                 ║     │
  ║  │(Blocklist)   │    │                                 ║     │
  ║  └──────────────┘    │ All filtered?                  ║     │
  ║                      ▼                                 ║     │
  ║           ┌──────────────────┐                        ║     │
  ║           │ FALLBACK RELAXED │                        ║     │
  ║           │ (Retry w/ relaxed)│                       ║     │
  ║           └──────────────────┘                        ║     │
  ║                      │                                 ║     │
  ║         OK ──────────┘                                 ║     │
  ║          │                                             ║     │
  ║          ▼                                             ║     │
  ║  ┌──────────────┐                                     ║     │
  ║  │Check Hard    │                                     ║     │
  ║  │Filters       │                                     ║     │
  ║  │(Alt-text,    │                                     ║     │
  ║  │ Media, Len)  │                                     ║     │
  ║  └──────┬───────┘                                     ║     │
  ║         │                                             ║     │
  ║         ▼                                             ║     │
  ║  ┌──────────────┐                                     ║     │
  ║  │Network Reach │ (Optional)                          ║     │
  ║  │Filter        │                                     ║     │
  ║  └──────────────┘                                     ║     │
  ╚═══════════════════════════════════════════════════════╝     │
          │                                                       │
          ▼                                                       │
  ╔═══════════════════════════════════════════════════════╗     │
  ║        STAGE 3: KITCHEN (Scoring & Ranking)          ║     │
  ╠═══════════════════════════════════════════════════════╣     │
  ║                                                        ║     │
  ║  ┌──────────────┐                                       ║     │
  ║  │Calculate Base│                                       ║     │
  ║  │Scores        │                                       ║     │
  ║  │(Engagement)  │                                       ║     │
  ║  └──────┬───────┘                                       ║     │
  ║         │                                             ║     │
  ║         ▼                                             ║     │
  ║  ┌──────────────┐                                     ║     │
  ║  │Apply         │                                     ║     │
  ║  │Modifiers     │                                     ║     │
  ║  │- Freshness   │                                     ║     │
  ║  │- Connection  │                                     ║     │
  ║  │- Trending    │                                     ║     │
  ║  └──────┬───────┘                                     ║     │
  ║         │                                             ║     │
  ║         ▼                                             ║     │
  ║  ┌──────────────┐                                     ║     │
  ║  │Sort by Score │                                     ║     │
  ║  │(Descending)  │                                     ║     │
  ║  └──────┬───────┘                                     ║     │
  ║         │                                             ║     │
  ║         ▼                                             ║     │
  ║  ┌──────────────┐                                     ║     │
  ║  │Apply Heat     │ (Optional)                         ║     │
  ║  │Filter (P50/   │                                    ║     │
  ║  │P75/P90)       │                                    ║     │
  ║  └──────────────┘                                     ║     │
  ╚═══════════════════════════════════════════════════════╝     │
          │                                                       │
          ▼                                                       │
      ┌────────┐                                                 │
      │MERGING │                                                 │
      │Results │                                                 │
      └───┬────┘                                                 │
          │                                                       │
          ▼                                                       │
      ┌────────┐                                                 │
      │SORTING │                                                 │
      │FINAL   │                                                 │
      └───┬────┘                                                 │
          │                                                       │
          ▼                                                       │
      ┌──────────┐                                               │
      │RENDERING │                                               │
      │(DiffUtil)│                                               │
      └───┬──────┘                                               │
          │                                                       │
          ▼                                                       │
      ┌──────────┐                                               │
      │DISPLAYED │ ──────────────────────────────────────────────┘
      └────┬─────┘
           │
           ├─ onRefresh() / Swipe →
           │
           ▼
      ┌───────────┐
      │REFRESHING │ ──┐
      │(Debounce) │   │
      └─────┬─────┘   │
            │         │
            │ <───────┘ (refreshInProgress flag)
            │
            └─→ Back to PROCESSING_PANTRY
           
      ┌──────────┐
      │DISPLAYED │ ── User scrolls to end →
      └────┬─────┘
           │
           ▼
      ┌──────────┐
      │PAGINATING│ ──→ Back to PROCESSING_PANTRY (with maxId)
      └──────────┘

      ┌──────────┐
      │DISPLAYED │ ── User clicks "More Like This" →
      └────┬─────┘
           │
           ▼
  ╔═══════════════════════════════════════════╗
  ║    MORE LIKE THIS ACTIVE                  ║
  ╠═══════════════════════════════════════════╣
  ║                                           ║
  ║  Extract Keywords (TF-IDF) ──────┐       ║
  ║  Extract Hashtags (top 3) ───────┤       ║
  ║                                   │       ║
  ║                                   ▼       ║
  ║                          Save Recipe      ║
  ║                                   │       ║
  ║                                   ▼       ║
  ║                          → REFRESHING     ║
  ╚═══════════════════════════════════════════╝

      ┌──────────┐
      │DISPLAYED │ ── Error →
      └────┬─────┘
           │
           ▼
      ┌───────┐     ┌─────────┐
      │ ERROR │ ───→│ RETRYING│ ──→ Back to PROCESSING_PANTRY
      └───────┘     └─────────┘
           │
           └─→ Back to IDLE

      ┌──────────┐
      │DISPLAYED │ ── onDestroy() →
      └────┬─────┘
           │
           ▼
      ┌──────────┐
      │ SHUTDOWN │
      │- Cancel  │
      │- Cleanup │
      │- Release │
      └─────┬────┘
            │
            ▼
           [*]

┌─────────────────────────────────────────────────────────────────────────┐
│ LEGEND:                                                                 │
│   ╔═══╗ = Composite State (containing sub-states)                      │
│   ┌───┐ = Simple State                                                 │
│   ──── = Normal Transition                                             │
│   ──→ = Conditional Transition                                         │
│   [*] = Initial/Final State                                            │
└─────────────────────────────────────────────────────────────────────────┘
```

## Diagrama de Máquina de Estados

Este documento descreve a máquina de estados do sistema Feed Chef e das linhas do tempo algorítmicas, incluindo o fluxo completo desde a inicialização até o processamento e renderização.

```mermaid
stateDiagram-v2
    [*] --> IDLE: Fragment Created
    
    IDLE --> INITIALIZING: onAttach() called
    INITIALIZING --> LOADING: Engine initialized
    
    LOADING --> PROCESSING_PANTRY: processFeed() called
    
    state PROCESSING_PANTRY {
        [*] --> FETCHING_SCOPE
        [*] --> FETCHING_HASHTAGS
        [*] --> FETCHING_MORE_LIKE_THIS
        [*] --> FETCHING_EXTENDED
        
        FETCHING_SCOPE --> DEDUPLICATING: Scope fetched
        FETCHING_HASHTAGS --> DEDUPLICATING: Hashtags fetched
        FETCHING_MORE_LIKE_THIS --> DEDUPLICATING: Search completed
        FETCHING_EXTENDED --> DEDUPLICATING: Extended fetch done
        
        DEDUPLICATING --> [*]: Pantry complete
    }
    
    PROCESSING_PANTRY --> PROCESSING_DIET: Pantry stage complete
    PROCESSING_PANTRY --> ERROR: Fetch failed
    
    state PROCESSING_DIET {
        [*] --> CHECKING_KEYWORDS
        CHECKING_KEYWORDS --> CHECKING_HARD_FILTERS: Keywords OK
        CHECKING_KEYWORDS --> FALLBACK_RELAXED: All filtered out
        CHECKING_HARD_FILTERS --> CHECKING_NETWORK_REACH: Filters OK
        CHECKING_HARD_FILTERS --> FALLBACK_RELAXED: All filtered out
        CHECKING_NETWORK_REACH --> [*]: Diet complete
        FALLBACK_RELAXED --> [*]: Fallback applied
    }
    
    PROCESSING_DIET --> PROCESSING_KITCHEN: Diet stage complete
    PROCESSING_DIET --> ERROR: Filter error
    
    state PROCESSING_KITCHEN {
        [*] --> CALCULATING_SCORES
        CALCULATING_SCORES --> APPLYING_MODIFIERS: Scores calculated
        APPLYING_MODIFIERS --> SORTING: Modifiers applied
        SORTING --> APPLYING_HEAT_FILTER: Sorted
        APPLYING_HEAT_FILTER --> [*]: Kitchen complete
    }
    
    PROCESSING_KITCHEN --> MERGING: Kitchen stage complete
    PROCESSING_KITCHEN --> ERROR: Ranking error
    
    MERGING --> SORTING_FINAL: Results merged
    SORTING_FINAL --> RENDERING: Final sort done
    
    RENDERING --> DISPLAYED: UI updated
    DISPLAYED --> IDLE: Load complete
    
    IDLE --> REFRESHING: onRefresh() / swipe
    REFRESHING --> CHECKING_DEBOUNCE: Refresh triggered
    
    CHECKING_DEBOUNCE --> REFRESHING: Debounce OK
    CHECKING_DEBOUNCE --> IDLE: Debounced (< 1s)
    
    REFRESHING --> PROCESSING_PANTRY: Fetching new posts
    REFRESHING --> IDLE: Cancel/canceled
    
    DISPLAYED --> PAGINATING: User scrolls to end
    PAGINATING --> PROCESSING_PANTRY: Load more (maxId)
    PAGINATING --> IDLE: No more items
    
    DISPLAYED --> MORE_LIKE_THIS_ACTIVE: User clicks "More Like This"
    
    state MORE_LIKE_THIS_ACTIVE {
        [*] --> EXTRACTING_KEYWORDS
        EXTRACTING_KEYWORDS --> EXTRACTING_HASHTAGS: Keywords done
        EXTRACTING_HASHTAGS --> SAVING_RECIPE: Hashtags done
        SAVING_RECIPE --> REFRESHING: Recipe saved
        SAVING_RECIPE --> ERROR: Save failed
    }
    
    MORE_LIKE_THIS_ACTIVE --> REFRESHING: Recipe updated
    MORE_LIKE_THIS_ACTIVE --> IDLE: Cancelled
    
    ERROR --> IDLE: Error handled
    ERROR --> RETRYING: Retry available
    
    RETRYING --> PROCESSING_PANTRY: Retry attempt
    RETRYING --> ERROR: Max retries
    
    IDLE --> SHUTDOWN: onDestroy() / onDestroyView()
    REFRESHING --> SHUTDOWN: Fragment destroyed
    PROCESSING_PANTRY --> SHUTDOWN: Fragment destroyed
    PROCESSING_DIET --> SHUTDOWN: Fragment destroyed
    PROCESSING_KITCHEN --> SHUTDOWN: Fragment destroyed
    RENDERING --> SHUTDOWN: Fragment destroyed
    DISPLAYED --> SHUTDOWN: Fragment destroyed
    
    SHUTDOWN --> [*]: Cleanup complete
    
    note right of IDLE
        Estado inicial quando o fragment
        é criado mas ainda não foi
        inicializado
    end note
    
    note right of LOADING
        Carregamento inicial de dados
        (isFirstLoad = true)
    end note
    
    note right of PROCESSING_PANTRY
        Stage 1: Busca posts de múltiplas
        fontes (scope, hashtags, cache,
        "More Like This") em paralelo
    end note
    
    note right of PROCESSING_DIET
        Stage 2: Aplica filtros hard
        (keywords, alt-text, media) e
        network reach. Fallback se todos
        filtrados.
    end note
    
    note right of PROCESSING_KITCHEN
        Stage 3: Calcula scores, aplica
        modificadores (freshness, connection,
        trending) e ordena por relevância
    end note
    
    note right of REFRESHING
        Atualização manual (pull-to-refresh)
        com debounce (1s) e deduplicação
        de requests
    end note
    
    note right of MORE_LIKE_THIS_ACTIVE
        Estado especial quando usuário
        ativa "More Like This": extrai
        keywords via TF-IDF e hashtags,
        salva no recipe, e recarrega feed
    end note
```

## Fluxo de Processamento Principal

### 1. Inicialização (IDLE → LOADING)
- Fragment criado (`onCreate()`)
- Engine inicializado (`onAttach()` → `ensureEngineInitialized()`)
- Recipe carregado do storage
- Preload de network reach iniciado

### 2. Carregamento Inicial (LOADING → PROCESSING_PANTRY)
- `doLoadData()` chamado com `offset=0`
- `isFirstLoad=true` detectado
- `performInitialLoadWithBackgroundFetch()` executado
- `processFeed()` chamado com `maxId=null`

### 3. Pipeline de Processamento

#### Stage PANTRY (Busca)
- **Estado:** `PROCESSING_PANTRY`
- Busca paralela de múltiplas fontes:
  - Scope (home/local/federated/list) com paginação
  - Hashtags (até 3) com retry logic
  - Extended fetch (cache-first ou API pagination)
  - "More Like This" search (se ativo)
- Deduplicação por ID de conteúdo
- Merge ordenado: More Like This → Hashtags → Scope

#### Stage DIET (Filtragem)
- **Estado:** `PROCESSING_DIET`
- Filtros aplicados sequencialmente:
  1. Keyword blocklist (regex pré-compilado)
  2. Hard filters (alt-text, media, content length)
  3. Network reach filter (opcional)
- Fallback automático se todos filtrados (relaxa keyword blocklist)
- Logging de decisões para debug

#### Stage KITCHEN (Ranking)
- **Estado:** `PROCESSING_KITCHEN`
- Cálculo de scores base (engagement: favorites × 1 + reblogs × 2.5 + replies × 1.5)
- Aplicação de modificadores:
  - Freshness decay (multiplicador por idade)
  - Connection bonus (+50 se mutual)
  - Trending bonus (baseado em trending hashtags/statuses)
- Heat filter (P50/P75/P90 percentil) se configurado
- Sort final por score (desc) com tie-breakers

### 4. Merge e Renderização (MERGING → DISPLAYED)
- Merge de resultados novos com existentes
- Deduplicação final por contentId
- Sort global por score acumulado
- DiffUtil para atualização granular da UI
- Logging de ordem final (TimelineOrderLogger)
- Atualização de cache de posts vistos

### 5. Estados Especiais

#### REFRESHING
- Triggered por `onRefresh()` (pull-to-refresh)
- Debounce de 1 segundo para prevenir spam
- `refreshInProgress` flag para deduplicação
- Cancela requests anteriores antes de iniciar novo
- Busca posts novos desde `minId` (primeiro item atual)
- Merge com dados existentes e re-ordenação

#### PAGINATING
- Triggered quando usuário scrolla até o fim
- Usa `maxId` (ID do post mais antigo) para próxima página
- Busca posts mais antigos
- Append aos dados existentes
- Mantém ordenação e scores acumulados

#### MORE_LIKE_THIS_ACTIVE
- Ativado quando usuário clica "More Like This" em um post
- Extração de keywords via TF-IDF em background thread
- Extração de hashtags dos tags do post (top 3)
- Atualização do recipe com keywords/hashtags ativos
- Persistência no storage
- Refresh automático do feed com novo foco

#### ERROR
- Captura exceções em qualquer estágio
- Logging de erros com contexto
- Retry automático para erros retryáveis (5xx, 429, network)
- Toast para usuário em caso de erro fatal
- Fallback para estado seguro (IDLE ou dados existentes)

#### SHUTDOWN
- Triggered em `onDestroy()` / `onDestroyView()`
- Shutdown do engine (`engine.shutdown()`)
- Cancelamento de todas as operações pendentes
- Shutdown de executors para prevenir memory leaks
- Reset de flags de coordenação

## Transições Importantes

### Prevenção de Race Conditions
- `refreshInProgress` flag previne refreshs simultâneos
- `currentRefreshRequestId` para ignorar resultados stale
- `AtomicBoolean taskCancelled` para cancelamento thread-safe
- `ConcurrentHashMap` para caches compartilhados

### Otimizações de Performance
- Caching de trends (5 min TTL) para evitar rate limiting
- Caching de scores entre carregamentos
- Pre-compilação de regex patterns (keyword blocklist)
- IDF cache com LRU eviction
- "More Like This" cache (30s TTL)

### Extended Mode (Two-Pass)
- **Pass 1 (Fast):** Busca padrão, emite imediatamente
- **Pass 2 (Background):** Busca estendida (cache ou API), substitui resultados
- Ativado quando `fetchHoursBack > 0` e `maxId == null`

## Estados de Dados

### Variáveis de Estado Principais
- `data`: Lista atual de Status exibidos
- `displayItems`: Lista de StatusDisplayItem para RecyclerView
- `accumulatedScores`: Map de scores acumulados (persistente entre loads)
- `hotPostIds`: Set de IDs de posts "hot" (score > P90)
- `allSeenPostIds`: Cache de todos os IDs vistos (prevent duplicates)
- `activeFocusKeywords`: Keywords ativos para "More Like This"
- `moreLikeThisSourceStatusId`: ID do post origem do "More Like This"
- `isEngineShutdown`: Flag para prevenir operações após shutdown

## Callbacks e Eventos

### FeedEngineCallback
- `onStageComplete(Stage, List<Status>)`: Chamado após cada estágio (PANTRY, DIET, KITCHEN)
- `onCompleteWithResult(FeedResult)`: Chamado com resultado final completo
- `onError(Exception)`: Chamado em caso de erro

### Fragment Lifecycle
- `onCreate()`: Inicializa flags e configura refresh
- `onAttach()`: Carrega recipe e inicializa engine
- `onViewCreated()`: Configura UI e listeners
- `onShown()`: Auto-load se necessário
- `onHidden()`: Pausa operações se necessário
- `onDestroy()` / `onDestroyView()`: Cleanup completo

## Observações de Design

1. **Thread Safety:** Uso extensivo de estruturas thread-safe (`ConcurrentHashMap`, `AtomicBoolean`, `AtomicReference`) para coordenação entre threads

2. **Background Processing:** Pipeline completo roda em background thread via `ExecutorService` para manter UI responsiva (60fps)

3. **Deduplicação Multi-Camada:**
   - Por ID de status (deduplicação simples)
   - Por contentId (reblog.id ou id) para prevenir reblogs duplicados
   - Cache persistente de todos os posts vistos

4. **Graceful Degradation:** Fallbacks em múltiplos níveis (diet filters, network errors, ranking errors)

5. **Observabilidade:** Logging detalhado em cada estágio para debug e analytics (TimelineOrderLogger)

6. **Performance:** Múltiplas otimizações (caching, pre-compilation, LRU eviction, DiffUtil) para garantir experiência fluida
