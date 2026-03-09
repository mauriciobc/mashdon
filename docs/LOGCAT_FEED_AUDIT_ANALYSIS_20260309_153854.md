# Análise do logcat Feed Audit — 09/03/2026 15:39 (pós-correção)

**Fonte:** `docs/logcat_feed_audit_20260309_153854.txt` (109 linhas, captura 45 s).

**Receita:** `e8f8e91b-fc18-408a-ad29-b721d5001881`, scope **federated**, **time window 5h**.

---

## Resumo

| Fase | Hora (local) | maxPages | totalItems (bruto) | completedByCutoff | stoppedReason | oldestPostTimestamp (logcat) | Após filtro |
|------|---------------|----------|--------------------|--------------------|---------------|------------------------------|-------------|
| Fast path | 15:39:04 | 1 | 40 | false | max_pages | 2026-03-09T16:13:18Z | 40 posts |
| Background full-window | 15:39:04–15:39:13 | **15** | 600 | false | max_pages | 2012-07-01T13:48:31Z (bruto) | **422** posts |

---

## Verificação das correções

### 1. MAX_PAGES_PUBLIC_TIMELINE = 15 — efetivo

- Log: `time-window fetch started scope=federated maxPages=15 pageSize=40`.
- O background full-window buscou **15 páginas** (0–14), totalizando 600 itens brutos. Antes (com 10 páginas) seriam no máximo 400. A alteração está ativa.

### 2. Oldest no logcat vs decision log

- A linha **time-window fetch finished** no logcat continua exibindo o oldest do **acumulador bruto** (para debug): `oldestPostTimestamp=2012-07-01T13:48:31Z`. Isso é esperado: a API federada devolve posts fora de ordem e o bruto pode conter posts muito antigos.
- O valor que vai para o **decision log** (JSON em `feed_chef_logs/`) é o **oldest in-window**, calculado após o `removeIf` por cutoff. Ou seja, no JSON, `cacheWindowOldestPostTimestamp` deve refletir o post mais antigo **dentro da janela de 5h**, não 2012. Para confirmar, é preciso inspecionar o arquivo de sessão em `getFilesDir()/feed_chef_logs/`.

### 3. Filtro de tempo e UI

- **Pantry time window (federated/local): 5h, posts after filter: 40** (fast path).
- No background, o último update notificado foi **422 itens** (“background full-window page update, notifying cache items=422”). Esse 422 é após filtro por cutoff + diet + kitchen; ou seja, a UI recebe apenas posts dentro da janela. Posts de 2012 são descartados pelo `removeIf` e não aparecem na timeline.

### 4. Completude

- **completedByCutoff=false**, **stoppedReason=max_pages**, **pagesFetched=15**: o limite de 15 páginas foi atingido antes de cruzar o cutoff. A janela de 5h não foi “fechada” por tempo; mesmo com 5 páginas a mais que antes, em horários de muita atividade 15 páginas ainda podem não bastar. O comportamento está documentado no código.

---

## Conclusão

- **MAX_PAGES=15:** em uso; o engine buscou 15 páginas no background.
- **Filtro de tempo:** ativo; 422 itens in-window enviados à UI; o logcat “oldestPostTimestamp=2012” refere-se ao bruto (debug).
- **Decision log:** deve conter `cacheWindowOldestPostTimestamp` com data **dentro da janela** (não 2012); para validar, conferir o JSON da sessão em `feed_chef_logs/`.
