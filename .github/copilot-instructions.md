# Moshidon AI coding guide

## Visao geral
- App Android em Java; codigo principal em `mastodon/src/main/java/org/joinmastodon/android/`.
- UI usa fragments em `fragments/` (ex.: `FeedChefTimelineFragment`, `FeedChefBuilderFragment`).
- Camada de API em `api/` com `MastodonAPIRequest` + `MastodonAPIController` (OkHttp/Gson).
- Modelos em `model/` (ex.: `FeedRecipe` define o schema de receitas do Feed Chef).

## Padroes da API
- Requests herdam de `MastodonAPIRequest` e sao executados com `exec(accountId)` ou `execNoAuth(domain)`.
- `MastodonAPIController` centraliza OkHttp/Gson e o postprocess acontece em `MastodonAPIRequest.validateAndPostprocessResponse`.

## Feed Chef (pipeline)
- Orquestracao em `algorithm/FeedEngineImpl` com etapas PANTRY -> DIET -> KITCHEN.
- PANTRY: `PantryFetcher` junta timeline + hashtags + "More Like This" e faz dedupe.
- DIET: filtros em `DietFilter` (keyword blocklist, hard filters, sentimento).
- KITCHEN: ranking em `KitchenRanker` (modifiers, heat filter, clustering, sorting).
- Extensao de janela usa cache hibrido: `LocalPostRepository.getHybridPosts` + `CacheController`.

## "More Like This"
- Palavras-chave/hashtags ficam em `FeedRecipe.KitchenConfig` (`activeFocusKeywords/Hashtags`).
- Busca usa `GetSearchResults` e reordena por similaridade em `PantryFetcher`.

## Persistencia e logs
- Receitas salvas por conta em `FeedRecipeStorage` (SharedPreferences + Gson).
- `FeedRecipe.migrate()` normaliza schema ao ler.
- Logs de decisoes via `FeedDecisionLogger`/`DecisionLog` em arquivos JSON `feed_chef_logs/`.

## Fluxos de execucao
- `FeedChefTimelineFragment` chama `FeedEngine.processFeed` e lida com updates incrementais.
- Jobs em background via `BackgroundJobCoordinator` (ex.: `TimelineRefreshWorker`).

## Build
- README: `./gradlew assembleRelease` (requer JDK 21+).
- `mastodon/build.gradle` fixa toolchain Java 17 e `source/targetCompatibility` 17.
