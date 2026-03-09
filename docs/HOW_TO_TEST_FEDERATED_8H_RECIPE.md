# Como testar a receita "Federada 8h – Relevante"

A receita está em `recipe_federated_8h_relevant.json`. Você pode testá-la de duas formas no app.

---

## 1. Importar via deep link (recomendado)

Com o emulador (ou dispositivo) ligado e o app instalado:

```bash
cd /home/mauriciobc/Documentos/Code/moshidon

# Codificar o JSON em Base64 URL-safe (sem padding) e abrir no app
B64=$(base64 -w0 recipe_federated_8h_relevant.json | sed 's/+/-/g; s/\//_/g' | tr -d '=')
adb shell am start -a android.intent.action.VIEW -d "moshidon://feedchef?recipe=$B64"
```

O app abre a tela de importação perguntando se deseja importar a receita. Toque em **Importar** (ou o equivalente). Depois:

1. Vá em **Editar timelines** (menu de timelines do account).
2. Toque em **+** (Adicionar) → **Feed Chef**.
3. Na lista de receitas, localize **"Federada 8h – Relevante"**.
4. Toque em **Abrir** para ver o feed algorítmico.

Para **adicionar a receita às suas timelines** (para aparecer na barra de abas):

- Na mesma lista, toque em **Adicionar às timelines**. A receita passa a aparecer como uma aba (ex.: "Federada 8h – Relevante").

---

## 2. Criar a receita manualmente no Builder

Se preferir não usar o deep link:

1. **Abrir o Feed Chef**  
   Editar timelines → **+** → **Feed Chef**.

2. **Nova receita**  
   Toque no FAB **+** para criar uma nova receita.

3. **Aba Pantry (Ingredientes)**  
   - **Escopo:** Federada  
   - **Time window (hours):** digite `8` (campo opcional; vazio = sem limite de tempo).  
   - Hashtags: deixe em branco (federada pura).

4. **Aba Diet (Filtros)**  
   Deixe os filtros padrão (sem exigencias extras).

5. **Aba Kitchen (Cozinha)**  
   - **Ordenação:** Algorítmica (score)  
   - **Freshness:** ativado, decay ~480 min (8h)  
   - **Diversidade:** por autor, max por grupo 2–3  
   - Opcional: **Trending** com janela 8h.

6. **Salvar** e depois **Abrir** para ver o feed.

**Nota:** Na aba Pantry do Builder existe o campo **"Time window (hours)"**; digite `8` para limitar às últimas 8 horas (para scope federada ou local o engine filtra por data após o fetch).

---

## O que conferir no teste

- Os posts vêm da **timeline federada** (não da home).
- Só aparecem posts das **últimas 8 horas** (datas recentes).
- A ordem é por **relevância** (score), não estritamente cronológica.
- Diversidade por autor (não só um único autor no topo).

Se algo não bater (ex.: muitos posts antigos ou só home), vale checar se a build instalada inclui as alterações do `FeedEngineImpl` (cache window só para home + filtro por tempo para federated/local).

---

## Monitorar completude da janela

Para saber se o fetch da timeline federada (ou local) com janela de tempo **trouxe todos os posts** da janela (ou parou por limite de páginas/erro), use os **decision logs** e o **logcat**.

### Decision logs (JSON)

Cada sessão do Feed Chef grava um JSON em `getFilesDir()/feed_chef_logs/` (nome do tipo `session_<timestamp>_<recipeId>.json`). No dispositivo/emulador:

```bash
adb pull /data/data/org.joinmastodon.android.moshidon/files/feed_chef_logs/ ./feed_chef_logs/
```

(Se o pacote for outro, ajuste o caminho.)

Dentro do JSON, em `stages.pantry`:

- **`cache_window_complete`** (boolean): `true` = parada porque o post mais antigo da página já estava **antes** do limite da janela (janela coberta). `false` ou ausente = parada por outro motivo (limite de páginas, página vazia, erro).
- **`cache_window_stopped_reason`** (string): motivo da parada:
  - `"hit_cutoff"` = atingiu o limite da janela (completude desejada).
  - `"max_pages"` = atingiu o limite de páginas (pode haver mais posts na janela que não foram buscados).
  - `"empty_page"` = API devolveu página vazia (fim natural).
  - `"timeout"` ou `"error"` = falha ou timeout na requisição.
- **`cache_window_pages_fetched`**: quantas páginas foram buscadas.
- **`cache_window_oldest_post_timestamp`**: timestamp do post mais antigo retornado (ISO-8601).

Para a receita federada 8h: filtre os arquivos pelo `recipe_id` da receita e verifique se `cache_window_complete === true` (ou `cache_window_stopped_reason === "hit_cutoff"`) para sessões em que a janela deve estar coberta.

### Logcat (FEED_AUDIT)

Em build DEBUG, o engine emite linhas com tag `FeedEngine` e texto `FEED_AUDIT: time-window fetch finished` contendo `completedByCutoff`, `stoppedReason`, `pagesFetched` e `oldestPostTimestamp`. Exemplo de coleta:

```bash
adb logcat -v time 2>&1 | grep FEED_AUDIT
```

Scripts como `docs/collect_feed_audit_logcat.sh` podem ser usados para capturar e analisar essas linhas.
