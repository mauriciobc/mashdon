# Logcat Analysis Report — Feed Chef

## 1. Sources analysed

| File | When | Content |
|------|------|--------|
| [docs/logcat_feed_chef_evidence.txt](logcat_feed_chef_evidence.txt) | 08:36–08:37 | 19 lines FEED_AUDIT: first load, cache update, pull-to-refresh, pagination |
| [docs/logcat_validation_20260309_081838.txt](logcat_validation_20260309_081838.txt) | 08:19–08:19+ | FEED_TRACE + FEED_AUDIT: multiple processFeed runs, background full-window, cancellations |
| docs/logcat_collect_*.txt | 09:34 | 20s capture: no Feed Chef activity (app not in use during capture) |

---

## 2. Analysis of existing evidence

### 2.1 logcat_feed_chef_evidence.txt (pre-fix behaviour)

**First load (08:36:31–08:36:38)**

| Time     | Event |
|----------|--------|
| 08:36:31 | `doLoadData isRefreshRequest=false paginationMaxID=null data.size=0` — initial load, empty list. |
| 08:36:31 | `processFeed recipe_id=... maxId=null count=40` — full path (no pagination). |
| 08:36:32 | `fast path: returning first 20 items` → background full-window submitted/started. |
| 08:36:32 | `onCompleteWithResult items=20 hasMore=true (wasRefreshRequest=false → will append)` — UI gets 20 items. |
| 08:36:38 | `background full-window fetch completed, pantry=398, kitchen=315` → `onTimelineCacheUpdated, items=315`. |
| 08:36:38 | **`onTimelineCacheUpdated REPLACING list: prev data.size=20 → new items=315 (full overwrite, no merge)`** — list replaced entirely. |

**Pull-to-refresh (08:37:13–08:37:15)**

| Time     | Event |
|----------|--------|
| 08:37:13 | `doLoadData isRefreshRequest=true paginationMaxID=null data.size=335` — refresh with 335 items on screen. |
| 08:37:13 | `processFeed maxId=null count=40` — same as first load (full refetch). |
| 08:37:14 | `fast path: returning first 20 items` → background full-window submitted/started. |
| 08:37:14 | `onCompleteWithResult items=20 hasMore=true (wasRefreshRequest=true → will replace then background overwrites)` — UI replaced with 20 items. |
| 08:37:14 | `doLoadData isRefreshRequest=false paginationMaxID=116199006390093181 data.size=15` — preloader triggered pagination. |
| 08:37:14 | **`background full-window fetch cancelled (interrupted)`** — scroll cancelled background task. |
| 08:37:15 | `onCompleteWithResult items=38 hasMore=true (wasRefreshRequest=false → will append)` — 38 items appended (pagination). |

**Findings**

1. Refresh uses full refetch (`maxId=null`), not “new posts only”.
2. Cache update is an explicit full replace: `REPLACING list (full overwrite, no merge)`.
3. After refresh the user sees 20 items; scroll triggers pagination and cancels the background full-window, so the 315-item cache update never applies for that session.
4. Pagination correctly appends (`maxId` set, “will append”).

---

### 2.2 logcat_validation_20260309_081838.txt

**Observed flow (excerpts)**

- **08:19:19** — processFeed start → PANTRY (federated/local time window 10h) → latch wait 30s → success, 40 items after filter → DIET → KITCHEN → fast path returns 35 items → background full-window submitted and started → again “Waiting for pantry latch” (background run).
- **08:19:25** — Pantry latch completed (background): 399 items, filter → 399; background full-window completed pantry=399, kitchen=341 → `onTimelineCacheUpdated, items=341`.
- **08:19:26** — `FeedChefTimeline: FEED_AUDIT: timeline updated from cache, 341 items` (different log format, likely older build).
- **08:19:27–28** — New processFeed (e.g. refresh) → fast path 35 items, background submitted → then “Cancelling previous processFeed task” and **“background full-window fetch cancelled (interrupted)”**.
- **08:19:28** — New PANTRY starts (paginated path?), latch completes with 40 items.
- **08:19:42** — Another processFeed start, PANTRY, 40 items.

**Findings**

1. Time-window path: first response ~0.5s (40 items), background ~6s (399 pantry → 341 kitchen).
2. Cancellation works: new processFeed cancels previous main task and background full-window.
3. One session (08:27:20) completed background full-window (pantry=398, kitchen=325) and UI got “timeline updated from cache, 325 items”.
4. Later sessions (08:33, 08:34) show “REPLACING list (full overwrite, no merge)” again — same behaviour as evidence file.
5. No “parallel pantry” / “time-window page” FEED_AUDIT lines in this file — logged with build before extra parallel-fetch logging.

---

## 3. Summary table (evidence vs desired)

| Aspect | Evidence (current logs) | Desired (post-fix) |
|--------|---------------------------|--------------------|
| Refresh semantics | Full refetch, maxId=null | REFRESH_NEWER, sinceId=top id |
| Cache update | REPLACING list (full overwrite) | MERGE+REORDER, merge with current data |
| Background cancel on scroll | Yes (cancelled interrupted) | Same (keep) |
| Parallel fetch visibility | Only FEED_TRACE latch/pantry | FEED_AUDIT parallel pantry, time-window pages, scope/hashtag |

---

## 4. How to collect logs with new FEED_AUDIT (parallel fetches)

**Option A — One-shot (you use the app, then run):**

```bash
# After opening Feed Chef, pull-to-refresh, scroll a bit:
adb logcat -d -v time 2>&1 | grep FEED_AUDIT > docs/logcat_feed_chef_$(date +%Y%m%d_%H%M%S).txt
```

**Option B — Live capture (run in terminal, use app for ~30s, then Ctrl+C):**

```bash
adb logcat -c
adb logcat -v time 2>&1 | tee docs/logcat_live.txt | grep --line-buffered FEED_AUDIT
```

**Option C — Time-limited capture (no interaction needed):**

```bash
adb logcat -c
timeout 30 adb logcat -v time 2>&1 > docs/logcat_30s.txt
grep FEED_AUDIT docs/logcat_30s.txt
```

**What to do during capture:** Open a Feed Chef recipe (federated/local with time window), wait for first 20 items, optionally pull-to-refresh, then scroll to trigger pagination.

---

## 5. Expected FEED_AUDIT sequence after fix (with new logging)

- `doLoadData requestMode=INITIAL_FAST ...` (first load)
- `processFeed ... mode=INITIAL_FAST ...`
- `FEED_AUDIT: parallel pantry started scope=federated totalTasks=1 ...`
- `FEED_AUDIT: parallel pantry submitted federated/local time-window maxPages=1 ...` (fast path) or `maxPages=10` (background)
- `FEED_AUDIT: time-window fetch started ...` → `time-window page fetch page=0 ...` → `time-window page done ...` → `time-window fetch finished totalItems=...`
- `FEED_AUDIT: parallel pantry federated/local task done items=...`
- `FEED_AUDIT: parallel pantry done scope=... completed=...`
- `onCompleteWithResult mode=INITIAL_FAST ...`
- `FEED_AUDIT: background full-window fetch started ...` (then parallel pantry again for full window)
- `onTimelineCacheUpdated mode=... MERGE+REORDER prev data.size=... incoming=...` (no “REPLACING list”)

On pull-to-refresh:

- `doLoadData requestMode=REFRESH_NEWER ... sinceID=<id>`
- `FEED_AUDIT: pantry newer started scope=... sinceId=...`
- `FEED_AUDIT: scope fetch success scope=...,sinceId items=...`
- `FEED_AUDIT: pantry newer done scopeResults=... unique=...`
- `onCompleteWithResult mode=REFRESH_NEWER ...` (no full replace)

---

## 6. Investigation: “Background full-window only happens once”

### 6.1 Observação do usuário

A receita carrega os primeiros 20 posts OK; em seguida dispara o fetch em background dos posts mais antigos (janela completa), mas **isso só acontece uma vez** (ou parece acontecer só uma vez).

### 6.2 Evidência nos logs

**Arquivo `docs/logcat_validation_20260309_081838.txt`:**

| Momento   | Evento |
|-----------|--------|
| 08:19:19  | `background full-window fetch submitted` → `started` |
| 08:19:25  | `background full-window fetch completed` (pantry=399, kitchen=341) — **única conclusão nessa sessão** |
| 08:19:28  | Novo `submitted` → `started` → **`cancelled (interrupted)`** ~30 ms depois (refresh ou scroll) |
| 08:19:43  | Novo `submitted` → `started` → **`cancelled (interrupted)`** |
| 08:19:46  | Idem: `submitted` → `cancelled (interrupted)` |
| 08:19:48  | Idem: `submitted` → `cancelled (interrupted)` |

Padrão repetido em outras sessões (08:27, 08:33, 08:36, 09:29, 09:40): **um** `completed` por abertura de receita; os demais são `submitted`/`started` e depois `cancelled (interrupted)`.

**Arquivo `docs/logcat_feed_audit_20260309_094041.txt`:** uma única sequência: submitted → started → completed (~6 s), sem nova ação do usuário; lista passa de 20 para 269 itens via MERGE+REORDER.

### 6.3 Caminhos no código

- **Quando o background é agendado:** só no **fast path inicial** (receita federated/local com `timeWindowHours`), em `FeedEngineImpl.processFeed()`:
  - `isTimeWindowFastPath = (mode == INITIAL_FAST && maxId == null && recipe.pantry.timeWindowHours != null && (federated|local))`
  - Ao final do fast path (primeiros 20 itens), chama-se `scheduleBackgroundFullWindowFetch(recipe, callback, count)`.
- **Quando o background é cancelado:**
  1. **Novo `processFeed()`** — no início: `backgroundFullWindowTask.getAndSet(null)` e `prevBg.cancel(true)`. Ou seja, **qualquer** nova requisição (refresh ou paginação com `maxId`) cancela o job em background.
  2. **`cancel()`** — chamado pelo fragment (ex.: antes do refresh) também cancela `backgroundFullWindowTask`.
- **Re-agendamento:** não existe. Ao terminar, o background chama apenas `onTimelineCacheUpdated`; nenhum código agenda um novo full-window. Ou seja, **só existe um job de “janela completa” por carga inicial**.

### 6.4 Hipóteses para a causa raiz

1. **Por design, o full-window é “uma vez por carga inicial”.**  
   O background é pensado como um único preenchimento da janela temporal após os 20 primeiros itens. Não há lógica para rodar de novo depois que termina (nem “rodar de novo para trazer ainda mais antigos”).

2. **Na prática, esse único run costuma ser cancelado.**  
   Qualquer ação que dispare novo `processFeed` (pull-to-refresh ou scroll que aciona paginação com `maxId`) cancela o job em background. Nos logs, a maior parte dos “submitted” termina em “cancelled (interrupted)”. Por isso **parece** que “só acontece uma vez”: o primeiro (e único) agendamento ou completa uma vez (se o usuário não fizer nada por ~6 s) ou é cancelado nas vezes seguintes.

3. **Refresh que parece “inicial” re-agenda, mas o job anterior já foi cancelado.**  
   Se no refresh for passado `maxId=null` e `mode=INITIAL_FAST` (ex.: fluxo antigo ou lista vazia), um **novo** background é agendado. Porém o run anterior já foi cancelado pelo próprio refresh; então continua valendo: “só um run ativo por vez” e “só completa uma vez” se não houver nova ação antes de terminar.

### 6.5 Resumo

- **“Só acontece uma vez” está correto em dois sentidos:** (A) só existe **um** job de full-window agendado por carga inicial (não há re-agendamento após conclusão); (B) na prática esse job **completa** só uma vez (ou nenhuma) por sessão, porque refresh ou scroll cancela o run.
- **Causa raiz:** agendamento único por design + cancelamento em qualquer novo `processFeed` ou em `cancel()`. Não é bug de “não agendar”; é “agendar uma vez e ser cancelado quando o usuário interage”.

Possíveis melhorias (fora do escopo desta análise): não cancelar o background ao iniciar **apenas** paginação (scroll), ou permitir que o job em background termine e faça merge com a lista atual em vez de ser descartado.

---

## 7. Conclusion

- **Evidence files** show the pre-fix behaviour: refresh = full refetch, cache update = full replace, and background full-window can be cancelled by scroll.
- **Validation file** shows cancellation and time-window pantry (FEED_TRACE) but no parallel-fetch FEED_AUDIT lines (older build).
- **Fresh capture** (logcat_collect) had no Feed Chef usage during the 20s window.
- To verify the fix and new parallel logging: use **Option B** or **Option A** while opening a recipe, refreshing, and scrolling, then inspect the saved file for the sequences in §5.
- **Background full-window:** see §6 for evidence and root-cause hypotheses (“only happens once” by design + cancellation on any new request).
