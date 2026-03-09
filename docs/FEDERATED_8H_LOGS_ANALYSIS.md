# Análise de logs — janela de 8h na timeline federada (Test Recipe)

**Data:** 8–9 mar 2026  
**Objetivo:** Garantir que os logs mostrem a coleta da janela de 8h para a receita Federada 8h (timeline federada).

---

## 1. Confirmação: janela de 8h

A receita de teste é a **Federada 8h** (`recipe_federated_8h_relevant.json`), com `time_window_hours: 8`. Nenhuma alteração de código é necessária em relação a “10h”; a lógica já usa a janela definida na receita (8h).

---

## 2. Logs atuais analisados

### 2.1 Logcat (feed_chef_logcat.txt e docs/logcat_post_fix_filtered.txt)

- **Timeline federada em uso:** requests para `https://ursal.zone/api/v1/timelines/public?limit=40` (e com `max_id` na paginação). Isso confirma que o Pantry está buscando da timeline **pública/federada**, não da home.
- **Pantry:** mensagens do tipo `PANTRY: fetched=40, deduped=40, filtered=40, duration=...ms` e `FEED_TRACE: Pantry latch wait completed. Success: true`.
- **Ausente nos logs atuais:** não há linha do tipo `Pantry time window (federated/local): 8h, posts after filter: N`. Essa linha passa a existir apenas na build que inclui a alteração em `FeedEngineImpl` (registro da janela para federated/local).

### 2.2 JSON de decisão (recipe_decisions_latest.json e dispositivo)

- **recipe_decisions_latest.json** (recipe_id `9b7a9b4b-...`): o objeto `stages.pantry` contém apenas `deduplicated_count`, `duration_ms`, `fetched_count`, `hashtag_filtered_count`. **Não há** `time_window_hours` nem `cache_window_*`.
- **Dispositivo** (session_1773020443228_bbae658b-62c2-47c5-bf58-68db9ddee4e6.json): `stages.pantry` contém `deduplicated_count: 394`, `fetched_count: 400`, `duration_ms: 6751`, `pantry_latch_completed: true`, `pantry_has_more: true`, etc. **Não há** `time_window_hours`.

Conclusão: na build atual, para receitas **federated/local** a janela de tempo (8h) é aplicada no código (paginação até o cutoff e `removeIf` por `createdAt`), mas **não é registrada** no decision log nem no logcat. Por isso, nos logs atuais não é possível “garantir” a janela de 8h apenas inspecionando os arquivos.

---

## 3. Alteração feita no código

Em `FeedEngineImpl`, no path em que o scope é **federated** ou **local** e há `time_window_hours`:

1. **Decision log:** passamos a chamar `logger.setPantryCacheWindow(config.timeWindowHours, null, null, null, null)` após o filtro por tempo. Com isso, o JSON de decisão passa a ter `stages.pantry.time_window_hours` (ex.: `8`) também para federated/local.
2. **Logcat:** adicionado `logWithTrace("Pantry time window (federated/local): " + config.timeWindowHours + "h, posts after filter: " + unique.size())`, para aparecer em debug (tag `FeedEngine`).

Assim, após **instalar uma build que contenha essa alteração** e usar a receita Federada 8h, os logs passam a refletir a janela de 8h.

---

## 4. Como verificar após o rebuild

1. **Build e instalação**
   - Gerar e instalar o APK debug com o código atual (incluindo a alteração acima).

2. **Abrir a receita Federada 8h**
   - Importar `recipe_federated_8h_relevant.json` (deep link ou manualmente no Builder com scope Federada e time window 8h) e abrir o feed.

3. **Conferir no logcat**
   ```bash
   adb logcat -s FeedEngine:D
   ```
   - Procurar linha: `FEED_TRACE: Pantry time window (federated/local): 8h, posts after filter: N`.

4. **Conferir no JSON de decisão**
   - Caminho no app: `files/feed_chef_logs/session_*_<recipe_id>.json`.
   - Em `stages.pantry` deve aparecer `"time_window_hours": 8`. Os campos `cache_window_*` podem ser `null` (federated não usa post cache).

5. **Puxar um JSON do dispositivo (opcional)**
   ```bash
   adb shell "run-as org.joinmastodon.android.moshidon.debug cat files/feed_chef_logs/session_*_<recipe_id>.json" | grep -A 20 '"pantry"'
   ```
   - Substituir `<recipe_id>` pelo ID da receita Federada 8h (ex.: do nome do arquivo após usar a receita).

---

## 5. Resumo

| O quê | Estado nos logs atuais | Após rebuild com a alteração |
|-------|------------------------|------------------------------|
| Timeline federada (public) | ✅ Visível (timelines/public) | ✅ Igual |
| Janela 8h no JSON (pantry) | ❌ Ausente (`time_window_hours`) | ✅ `stages.pantry.time_window_hours: 8` |
| Janela 8h no logcat | ❌ Ausente | ✅ Linha "Pantry time window (federated/local): 8h, ..." |

A lógica da janela de 8h para a Test Recipe (federated) já está no código; os logs atuais não a mostram porque o registro no logger era só no path de **home** (cache). Com a alteração, os logs passam a garantir que a janela de 8h está sendo usada na timeline federada.
