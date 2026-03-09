# Análise do logcat – "Too many requests" (2026-03-09)

**Arquivo:** `logcat_too_many_requests_20260309_190950.txt`

## Resumo

1. **Nenhum HTTP 429 da API Mastodon** aparece neste log. Não há linhas `W/FeedEngine` com "rate limited (429/503)" nem erro de busca.
2. O texto **"Too many"** que aparece no log é do **sistema Android**, não do app:
   - `ActivityManager: Too many transaction errors, throttling freezer binder callback`
   - Isso ocorre **depois** que o app morreu; o sistema tenta falar com o processo e recebe erros de binder (DeadObjectException), então entra em throttling. Não é rate limit da API.
3. **App morreu às 18:29:02:**
   - `ActivityTaskManager: Force removing ActivityRecord{...org.joinmastodon.android.moshidon.debug/...MainActivity}: app died, no saved state`
   - Em seguida: `WindowManager: android.os.DeadObjectException`
   - Possíveis causas: OOM, crash nativo, ANR ou kill pelo sistema. Este trecho de log não mostra stack trace do app.
4. **Sessão às 18:53 (pid 5227):** App rodando de novo; FeedEngine, FeedChef e MoreLikeThis aparecem normalmente (processFeed, pantry, botão "More like this" visível no FeedChefTimelineFragment). Nenhum 429 nessa janela.

## Conclusão

- Se o que você viu na tela foi a **mensagem "Too many requests"** (Toast), ela vem da nossa camada quando a API devolve 429. Esse evento **não está** neste log (pode ter ocorrido em outro momento ou o filtro não capturou a linha).
- Se o que você viu foi o **app fechando/travando**, isso combina com o "app died" às 18:29. Seria outro tipo de problema (estabilidade/crash), não necessariamente rate limit.

## Recomendações para próxima coleta

1. **Reproduzir o cenário que gera "Too many requests":**  
   Abrir "More like this" em um post (ou fazer várias buscas seguidas), deixar o log rodando **nesse momento** e parar logo depois de ver o Toast ou o erro.

2. **Reduzir ruído** – filtrar só pelo processo do app, por exemplo:
   ```bash
   adb logcat -v time -s FeedEngine:W FeedEngine:E MastodonAPIRequest:W MoreLikeThis:W AndroidRuntime:E
   ```
   Ou, se souber o PID do app ao reproduzir:
   ```bash
   adb logcat -v time --pid=<PID>
   ```

3. **Procurar no log filtrado por:**
   - `FeedEngine` + "rate limited" ou "429"
   - `MastodonAPIRequest` ou `MastodonErrorResponse` com status 429
   - Qualquer linha contendo "Too many requests" (mensagem do servidor)

4. As alterações já feitas no código (escalonamento das buscas + log do corpo do erro em 429/503) devem ajudar tanto a **reduzir** 429 quanto a **identificar** no próximo logcat qual busca foi limitada.
