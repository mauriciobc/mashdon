# Análise pós-correção — Feed Audit (verificação de efetividade)

**Data:** 09/03/2026  
**Contexto:** Correções implementadas conforme [LOGCAT_FEED_AUDIT_ANALYSIS_20260309.md](LOGCAT_FEED_AUDIT_ANALYSIS_20260309.md); este doc descreve a coleta de logs e como verificar se as mudanças são efetivas.

---

## Coleta de logs (09/03/2026 15:08)

- **Comando:** `./docs/collect_feed_audit_logcat.sh 45` (captura por 45 s).
- **Resultado:** Nenhuma linha FEED_AUDIT/FeedEngine/FeedChefTimeline foi capturada.
- **Motivo:** O buffer do logcat foi limpo no início da captura e o app Feed Chef não foi utilizado durante os 45 s; portanto não houve atividade do engine para registrar.

Para obter logs úteis é necessário **usar o app** (abrir uma receita Feed Chef com janela de tempo federada/local e dar pull-to-refresh ou abrir a tela) **durante** a captura, ou fazer o dump do buffer **depois** de usar o app.

---

## Como coletar logs com a build corrigida

1. **Instalar a build** que contém as alterações (FeedEngineImpl + teste).
2. **Conectar** o dispositivo/emulador e conferir com `adb devices`.
3. **Opção A — Captura com duração (recomendado):**
   ```bash
   cd /home/mauriciobc/Documentos/Code/moshidon
   ./docs/collect_feed_audit_logcat.sh 45
   ```
   Durante os 45 s: abra o app → Feed Chef → uma receita com **scope federada (ou local)** e **time window** (ex.: 5h ou 8h) → pull-to-refresh ou deixe o full-window rodar.
4. **Opção B — Dump do buffer:**
   Use o Feed Chef como acima; depois, sem limpar o buffer:
   ```bash
   ./docs/collect_feed_audit_logcat.sh
   ```
5. O script grava em `docs/logcat_feed_audit_<timestamp>.txt` (e, na opção A, `docs/logcat_raw_<timestamp>.txt`).

---

## Critérios para verificar se as correções são efetivas

### 1. `oldestPostTimestamp` no decision log = “dentro da janela”

**O que mudou:** O valor passado a `setPantryCacheWindow` (e que vai para o decision log em `cacheWindowOldestPostTimestamp`) passou a ser o **oldest in-window** (calculado após o `removeIf` por cutoff), não mais o oldest do acumulador bruto.

**Como verificar:**

- **Decision log (JSON):** Em cada sessão o app grava um JSON em `getFilesDir()/feed_chef_logs/` (ex.: `session_<timestamp>_<recipeId>.json`).  
  - No dispositivo: *Settings → App → Moshidon → Storage* ou via `adb shell run-as ...`.  
  - Ou copiar com:  
    `adb exec-out run-as org.joinmastodon.android cat files/feed_chef_logs/<arquivo>.json` (se disponível).  
  - No objeto da sessão, em `stages.pantry` procure `cacheWindowOldestPostTimestamp`.  
- **Critério de sucesso:** Para receita com time window de 5h, `cacheWindowOldestPostTimestamp` deve ser uma data/hora **dentro das últimas 5h** (ex.: 2026-03-09 entre ~10:00 e 18:00 UTC para load ~15:00 UTC). **Não** deve ser algo como `2013-10-11T13:33:14Z`.

**Nota:** A linha de logcat `FEED_AUDIT: time-window fetch finished ... oldestPostTimestamp=...` continua mostrando o oldest do **acumulador bruto** (para debug). O valor “correto” para auditoria é o do decision log (`cacheWindowOldestPostTimestamp`).

### 2. `MAX_PAGES_PUBLIC_TIMELINE = 50`

**O que mudou:** O limite de páginas para timeline pública (federated/local) com time window foi aumentado para 50 (antes 10, depois 15), para que a janela de tempo seja coberta por cutoff (hit_cutoff) na maioria dos casos; quando parar por `max_pages`, o limite de segurança foi atingido.

**Como verificar:**

- No logcat, procure:  
  `FEED_AUDIT: time-window fetch started scope=federated maxPages=50`  
  (ou `scope=local`).
- Em cenários de muita atividade, o engine pode buscar até 50 páginas antes de parar; assim, `stoppedReason` tende a ser `hit_cutoff` com mais frequência.

### 3. Comportamento quando `stoppedReason=max_pages`

**O que mudou:** Comentário na constante e na lógica deixa explícito que, quando `stoppedReason == "max_pages"`, a janela pode não ter sido totalmente coberta pelo cutoff.

**Como verificar:**

- Nos logs (ou decision log), quando aparecer `stoppedReason=max_pages` e `completedByCutoff=false`, isso deve ser interpretado como “limite de páginas atingido antes de cruzar o cutoff”; a documentação em código está alinhada com isso.

### 4. Filtro de tempo (teste automatizado)

**O que mudou:** Foi adicionado o teste unitário `testTimeWindowFilterExcludesPostsBeforeCutoff`, que garante que nenhum post com `createdAt` anterior ao cutoff permaneça na lista final.

**Como verificar:**

- Rodar os testes unitários do módulo (ex.: `./gradlew :mastodon:testDebugUnitTest --tests "org.joinmastodon.android.algorithm.FeedEngineTest.testTimeWindowFilterExcludesPostsBeforeCutoff"` ou toda a classe). O teste deve passar.

---

## Resumo

| Correção | Onde verificar | Sucesso se |
|----------|----------------|------------|
| Oldest in-window no log | Decision log JSON: `stages.pantry.cacheWindowOldestPostTimestamp` | Data dentro da janela (ex.: últimas 5h), nunca 2013 |
| MAX_PAGES = 50 | Logcat: `time-window fetch started ... maxPages=50` | Aparece 50 (limite alto para cobrir janela por cutoff) |
| Doc. max_pages | Código / leitura de logs | `stoppedReason=max_pages` entendido como possível incompletude |
| Filtro de tempo | Teste unitário | `testTimeWindowFilterExcludesPostsBeforeCutoff` passa |

Quando houver um novo arquivo de logcat (após usar o app com a build corrigida), abra `docs/logcat_feed_audit_<timestamp>.txt` e confira as linhas acima; para o oldest “oficial”, use o decision log JSON.
