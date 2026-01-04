# Investigação de Timeout no Fetch de Trending

## Resumo
O fetch para trending está dando timeout. Este documento registra a investigação detalhada dos logs e do código.

## Ambiente de Teste
- **Emulador**: Pixel_9
- **Versão do App**: Debug (org.joinmastodon.android.moshidon.debug)
- **Data da Investigação**: 2026-01-04

## Configuração Atual de Timeouts

### MastodonAPIController
- **Connect Timeout**: 60 segundos
- **Write Timeout**: 60 segundos  
- **Read Timeout**: 60 segundos (padrão)

### GetTrendingStatuses
- **Endpoint**: `/api/v1/trends/statuses`
- **Timeout Customizado**: Nenhum (usa o padrão de 60s)
- **Método**: GET
- **Localização**: `mastodon/src/main/java/org/joinmastodon/android/api/requests/trends/GetTrendingStatuses.java`

### Comparação com Outras Requisições
- **SearchFragment**: Usa `setTimeout(180000)` (3 minutos) para buscas que podem demorar
- **BaseStatusListFragment** (tradução): Usa `setTimeout(60000)` (1 minuto)

## Código Relevante

### GetTrendingStatuses.java
```java
public class GetTrendingStatuses extends MastodonAPIRequest<List<Status>>{
	public GetTrendingStatuses(int offset, int limit){
		super(HttpMethod.GET, "/trends/statuses", new TypeToken<>(){});
		if(limit>0)
			addQueryParameter("limit", ""+limit);
		if(offset>0)
			addQueryParameter("offset", ""+offset);
	}
}
```

### DiscoverPostsFragment.java (doLoadData)
```java
protected void doLoadData(int offset, int count){
	currentRequest=new GetTrendingStatuses(offset==0 ? 0 : realOffset, count)
			.setCallback(new SimpleCallback<>(this){
				@Override
				public void onSuccess(List<Status> result){
					if(getActivity()==null) return;
					realOffset+=result.size();
					AccountSessionManager.get(accountID).filterStatuses(result, getFilterContext());
					onDataLoaded(result, !result.isEmpty());
					bannerHelper.onBannerBecameVisible();
				}
			}).exec(accountID);
}
```

**Observação**: Não há tratamento explícito de erro/onError no callback. O tratamento de erro deve estar na classe base.

### MastodonAPIController.java (Timeout Logic)
```java
OkHttpClient client=req.timeout>0
	? httpClient.newBuilder().readTimeout(req.timeout, TimeUnit.MILLISECONDS).build()
	: httpClient;
```

Como `GetTrendingStatuses` não configura timeout customizado (`req.timeout == 0`), usa o padrão de 60 segundos.

## Análise do Problema

### Possíveis Causas
1. **Servidor lento**: O endpoint `/trends/statuses` pode estar demorando mais de 60s para processar
2. **Timeout muito curto**: 60s pode não ser suficiente para trending que requer cálculos complexos
3. **Problema de rede**: Conexão instável no emulador
4. **Rate limiting**: Servidor pode estar limitando requisições

### Evidências Necessárias (a serem coletadas dos logs)
- Tempo exato do timeout
- Tipo de exceção (SocketTimeoutException?)
- URL completa da requisição
- Headers da requisição
- Stack trace completo

## Logs Capturados

O logcat está configurado para capturar:
- `MastodonAPIController:*` (nível DEBUG)
- `GetTrendingStatuses:*`
- `DiscoverPostsFragment:*`
- `StatusListFragment:*`
- `BaseStatusListFragment:*`
- Todos os erros (`*:E`)

**Arquivo de log**: `trending_timeout_investigation.log`

## Próximos Passos

1. ✅ Iniciar emulador Pixel_9
2. ✅ Instalar e iniciar versão debug
3. ✅ Configurar captura de logs
4. ⏳ Navegar até a tela de Trending (Discover > Posts tab)
5. ⏳ Aguardar timeout e capturar logs
6. ⏳ Analisar logs detalhados
7. ⏳ Implementar correção (se necessário)

## Como Reproduzir

1. Abrir o app no emulador
2. Navegar para a aba "Discover" (lupa)
3. Selecionar a primeira tab "Posts" (trending posts)
4. Aguardar - o timeout deve ocorrer após ~60 segundos
5. Verificar logs em `trending_timeout_investigation.log`

## Possíveis Soluções

### Solução 1: Aumentar Timeout (Temporária)
Adicionar timeout customizado no `GetTrendingStatuses` similar ao SearchFragment:
```java
new GetTrendingStatuses(offset, count)
	.setTimeout(120000) // 2 minutos
	.setCallback(...)
```

### Solução 2: Implementar Retry Logic
Adicionar lógica de retry com backoff exponencial.

### Solução 3: Cache/Offline Support
Implementar cache dos resultados de trending.

### Solução 4: Tratamento de Erro Melhorado
Adicionar callback `onError` no `DiscoverPostsFragment` para exibir mensagem amigável ao usuário.

## Notas Adicionais

- O endpoint `/trends/statuses` pode ser computacionalmente caro no servidor
- Algumas instâncias podem ter limites de rate limiting mais rígidos
- O problema pode ser específico da instância mastodon.social
