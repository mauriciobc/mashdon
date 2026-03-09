# Análise do logcat Feed Audit — 09/03/2026

**Fonte:** `docs/logcat_feed_audit_20260309_144009.txt` (dump do buffer logcat, 219 linhas).

**Receita:** `e8f8e91b-fc18-408a-ad29-b721d5001881`, scope **federated**, **time window 5h**.

---

## Resumo

| Sessão   | Hora (local) | Tipo de fetch          | totalItems | completedByCutoff | stoppedReason | oldestPostTimestamp (UTC) |
|----------|--------------|------------------------|------------|-------------------|---------------|---------------------------|
| 1 (PID 3804)  | 14:23:18 | Inicial (fast path, 1 página) | 40  | *(não logado)* | *(não logado)* | *(não logado)* |
| 1 (PID 3804)  | 14:23:19 | Background full-window | 320 | *(não logado)* | *(implícito: hit_cutoff)* | *(não logado)* |
| 2 (PID 4506)  | 14:38:36 | Inicial (fast path, 1 página) | 40  | **false** | **max_pages** | **2026-03-09T16:18:03Z** |
| 2 (PID 4506)  | 14:38:44 | Background full-window | 400 | **false** | **max_pages** | **2013-10-11T13:33:14Z** |

A primeira sessão (14:23) foi com build que ainda não logava os metadados de completude; a segunda (14:38) já inclui `completedByCutoff`, `stoppedReason`, `pagesFetched`, `oldestPostTimestamp`.

---

## Verificação do datetime do post mais antigo

### Fast path (carregamento inicial, 1 página)

- **oldestPostTimestamp:** `2026-03-09T16:18:03Z` (UTC).
- Em horário local (ex.: BRT UTC−3): **13:18**. O load foi às 14:38, então o post mais antigo da primeira página tem ~1h20 antes do load — **dentro da janela de 5h**. Coerente.

### Background full-window (até 10 páginas)

- **oldestPostTimestamp:** `2013-10-11T13:33:14Z`.
- Ou seja, o post **mais antigo** presente no conjunto de 400 posts retornados tem data de **11/10/2013**. Isso está **muito fora** da janela de 5h (e fora de 2026).
- **Conclusão:** a API da timeline pública (federated) está devolvendo posts em ordem que não é estritamente cronológica (ou há posts muito antigos na stream). O último item de cada página ainda estava dentro da janela (por isso não parou por `hit_cutoff`), mas no acumulador há pelo menos um post de 2013. O filtro por tempo (removeIf antes de exibir) deve descartar esse post; mesmo assim, o fetch **não** cobriu a janela por cutoff — parou por **max_pages** (10 páginas).
- **Completude:** `completedByCutoff=false`, `stoppedReason=max_pages` → a janela de 5h **não** foi considerada “totalmente coberta”; o limite de páginas foi atingido antes de cruzar o cutoff.

---

## Sessão 1 (14:23) — parada por cutoff

- Background: 8 páginas (0–7), depois **“time-window reached cutoff page=7 stopping”**, totalItems=320.
- Ou seja, na página 7 o último post da página já estava antes do cutoff → parada correta por **hit_cutoff** (janela coberta). Essa sessão não tinha os novos campos no log.

---

## Sessão 2 (14:38) — parada por max_pages

- Background: 10 páginas (0–9), **“time-window fetch finished … completedByCutoff=false stoppedReason=max_pages pagesFetched=10 oldestPostTimestamp=2013-10-11T13:33:14Z”**.
- Ainda havia “página seguinte” (não vazia) e não se atingiu o cutoff antes de esgotar as 10 páginas. O post mais antigo no acumulador é de 2013; o filtro de tempo na UI deve removê-lo, mas o monitoramento indica **janela não completada por cutoff**.

---

## Recomendações

1. **Conferir ordem da API:** A timeline pública pode estar ordenada por id ou por outro critério, permitindo posts muito antigos no meio das páginas. Vale checar no servidor/API.
2. **Filtro de tempo:** O código já filtra por `createdAt` antes de exibir; com isso, o post de 2013 não deve aparecer na UI, mas o **decision log** e o **oldestPostTimestamp** mostram que o conjunto bruto do fetch contém dados fora da janela.
3. **Aumentar max_pages (ou aceitar incompletude):** Para janelas de 5h com muita atividade, 10 páginas podem não bastar para “cortar” pelo tempo; pode-se aumentar `MAX_PAGES_PUBLIC_TIMELINE` ou documentar que `stoppedReason=max_pages` indica possível incompletude.
4. **Monitoramento:** Os campos `oldestPostTimestamp`, `completedByCutoff` e `stoppedReason` estão corretos no log e permitem inspecionar a qualidade do fetch (datetime do post mais antigo e se a janela foi coberta por cutoff).
