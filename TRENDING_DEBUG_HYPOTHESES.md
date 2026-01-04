# Hipóteses para Investigação do Problema de Trending

## Hipóteses Geradas

### Hipótese A: Deadlock no Executor (Thread Pool)
**Descrição**: O executor tem apenas 1 thread (`ThreadPoolExecutor(1, 1)`). A tarefa `processFeed()` está executando na thread 1 e espera `trendFuture.get()`, mas `fetchServerTrends()` também precisa da mesma thread 1 para executar, criando um deadlock.

**Evidência Esperada nos Logs**:
- `startServerTrendFetch` é chamado
- `fetchServerTrends` NÃO é executado (não entra na função)
- `trendFuture.get()` espera indefinidamente (timeout após 15s)

**Código Relevante**:
- `executor = new ThreadPoolExecutor(1, 1, ...)` - apenas 1 thread
- `processFeed()` executa no executor
- `fetchServerTrends()` também é submetido ao mesmo executor
- `trendFuture.get()` bloqueia esperando a Future completar

### Hipótese B: Requisições de API Nunca Completam (Callbacks Nunca Chamados)
**Descrição**: As requisições `GetTrendingHashtags` e `GetTrendingStatuses` são enviadas mas os callbacks `onSuccess`/`onError` nunca são chamados, deixando o `CountDownLatch` bloqueado.

**Evidência Esperada nos Logs**:
- `fetchServerTrends` é executado
- Requisições são enviadas (via `exec()`)
- Callbacks nunca são chamados
- `latch.await()` espera indefinidamente (timeout após 15s)
- `trendFuture.get()` também dá timeout porque `fetchServerTrends()` não retorna

### Hipótese C: Latch Timeout Mas Future Não Retorna
**Descrição**: O `latch.await(15, TimeUnit.SECONDS)` dá timeout (retorna false), mas por algum motivo a função `fetchServerTrends()` não retorna imediatamente, causando timeout também no `trendFuture.get()`.

**Evidência Esperada nos Logs**:
- `fetchServerTrends` é executado
- `latch.await()` dá timeout (retorna false após 15s)
- Mas a função continua executando por mais tempo
- `trendFuture.get()` também dá timeout

### Hipótese D: Executor Thread Está Bloqueada por Outra Tarefa
**Descrição**: A thread do executor está ocupada com outra tarefa (não relacionada a trending), impedindo `fetchServerTrends()` de executar.

**Evidência Esperada nos Logs**:
- `startServerTrendFetch` é chamado
- `fetchServerTrends` NÃO é executado imediatamente
- Há outras tarefas no executor antes desta
- `trendFuture.get()` espera até timeout

### Hipótese E: Future É Null Mas Código Tenta Fazer .get()
**Descrição**: `startServerTrendFetch()` retorna `null` (quando `needsTrends == false`), mas o código tenta fazer `trendFuture.get()` sem verificar se é null primeiro, causando NullPointerException (que pode ser capturada e tratada como timeout?).

**Evidência Esperada nos Logs**:
- `startServerTrendFetch` retorna `null`
- Código tenta `trendFuture.get()` sem verificar null
- Exception é lançada
