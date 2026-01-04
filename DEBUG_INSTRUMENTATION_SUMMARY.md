# Instrumentação de Debug - Problema de Trending

## Hipóteses a Testar

### Hipótese A: Deadlock no Executor (Thread Pool) ⭐ MAIS PROVÁVEL
**Descrição**: O executor tem apenas 1 thread. `processFeed()` está executando nessa thread e chama `trendFuture.get()` que bloqueia esperando `fetchServerTrends()` completar. Mas `fetchServerTrends()` também precisa da mesma thread para executar, criando deadlock.

**Evidência Esperada**:
- `startServerTrendFetch` é chamado
- `fetchServerTrends` NÃO é executado (não entra na função)
- `trendFuture.get()` espera indefinidamente (timeout após 15s)

### Hipótese B: Requisições de API Nunca Completam
**Descrição**: As requisições `GetTrendingHashtags` e `GetTrendingStatuses` são enviadas mas os callbacks `onSuccess`/`onError` nunca são chamados, deixando o `CountDownLatch` bloqueado.

**Evidência Esperada**:
- `fetchServerTrends` é executado
- Requisições são enviadas (via `exec()`)
- Callbacks nunca são chamados
- `latch.await()` espera até timeout

### Hipótese C: Latch Timeout Mas Future Não Retorna
**Descrição**: O `latch.await(15, TimeUnit.SECONDS)` dá timeout (retorna false), mas por algum motivo a função `fetchServerTrends()` não retorna imediatamente.

**Evidência Esperada**:
- `fetchServerTrends` é executado
- `latch.await()` dá timeout (retorna false após 15s)
- Mas a função continua executando

### Hipótese D: Executor Thread Bloqueada
**Descrição**: A thread do executor está ocupada com outra tarefa, impedindo `fetchServerTrends()` de executar.

**Evidência Esperada**:
- `startServerTrendFetch` é chamado
- `fetchServerTrends` NÃO é executado imediatamente

### Hipótese E: Future É Null
**Descrição**: `startServerTrendFetch()` retorna `null`, mas o código tenta fazer `trendFuture.get()` sem verificar.

**Evidência Esperada**:
- `startServerTrendFetch` retorna `null`
- Código tenta `trendFuture.get()` sem verificar null

## Logs Instrumentados

Logs foram adicionados nos seguintes pontos:
1. `startServerTrendFetch()` - entrada, se retorna null/cached/fresh Future
2. `fetchServerTrends()` - entrada (para confirmar execução)
3. `GetTrendingHashtags` - envio (exec), onSuccess, onError, countDown
4. `GetTrendingStatuses` - envio (exec), onSuccess, onError, countDown
5. `latch.await()` - antes e depois (com resultado)
6. `trendFuture.get()` - antes, após sucesso, após exceção

## Arquivo de Log

Todos os logs serão escritos em: `/home/mauriciobc/Documentos/Code/moshidon/.cursor/debug.log`

Formato: NDJSON (uma linha JSON por evento)
