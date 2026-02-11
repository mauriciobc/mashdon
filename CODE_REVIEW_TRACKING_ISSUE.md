# Relatório de Análise: Tracking de Engagement Antes da API Call

## 📋 Resumo do Problema

O tracking de engagement para "More Like This" está sendo registrado **antes** da chamada da API ser completada, o que significa que tentativas falhadas também são contabilizadas nos analytics. Isso polui os dados com "falsos positivos" e compromete a qualidade das métricas.

## 🔍 Evidências Coletadas

### 1. Código Problemático Identificado

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/ui/displayitems/FooterStatusDisplayItem.java`

#### Problema 1: Tracking de Favorite (linhas 443-446)

```443:446:mastodon/src/main/java/org/joinmastodon/android/ui/displayitems/FooterStatusDisplayItem.java
// Track engagement for "More Like This" analytics (only when favoriting, not unfavoriting)
if (!status.favourited) {
	trackMoreLikeThisEngagement("favorite");
}
```

O tracking acontece **antes** da chamada `setFavorited` (linha 448). O callback de sucesso está nas linhas 448-454.

#### Problema 2: Tracking de Reblog (linhas 334-337)

```334:337:mastodon/src/main/java/org/joinmastodon/android/ui/displayitems/FooterStatusDisplayItem.java
// Track engagement for "More Like This" analytics (only when boosting, not unboosting)
if (!status.reblogged) {
	trackMoreLikeThisEngagement("reblog");
}
```

O mesmo padrão existe para reblog - tracking antes da chamada `setReblogged` (linha 339). O callback está na linha 343 (`boostConsumer`).

### 2. Comportamento do StatusInteractionController

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/api/StatusInteractionController.java`

```64:80:mastodon/src/main/java/org/joinmastodon/android/api/StatusInteractionController.java
@Override
public void onSuccess(Status result){
	runningFavoriteRequests.remove(status.id);
	result.favouritesCount = Math.max(0, status.favouritesCount + (favorited ? 1 : -1));
	cb.accept(result);
	// ...
}

@Override
public void onError(ErrorResponse error){
	runningFavoriteRequests.remove(status.id);
	error.showToast(MastodonApp.context);
	status.favourited=!favorited;
	cb.accept(status);
	// ...
}
```

**Observações importantes:**
- O callback `cb.accept()` é chamado tanto em **sucesso** quanto em **erro**
- Em caso de sucesso, o callback recebe `result` (Status atualizado pela API)
- Em caso de erro, o callback recebe `status` (com o campo revertido: `status.favourited=!favorited`)
- **Não há distinção explícita** entre sucesso e erro no callback Consumer

### 3. Impacto nos Analytics

**Arquivo:** `mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java`

```107:119:mastodon/src/main/java/org/joinmastodon/android/algorithm/MoreLikeThisAnalytics.java
public synchronized void trackEngagement(String statusId, String type) {
	if (sourceStatusId != null && statusId != null) {
		// Ensure engaged posts are counted as impressed
		if (!statusId.equals(sourceStatusId)) {
			impressedStatusIds.add(statusId);
		}
		engagedStatusIds.add(statusId);
		
		if (BuildConfig.DEBUG) {
			Log.d(TAG, "Engagement: " + type + " on " + truncateId(statusId));
		}
	}
}
```

O método `trackEngagement` adiciona o status ID ao conjunto de engajamentos, que é usado para calcular métricas como:
- Taxa de engagement (`engagementRate`)
- Total de engajamentos na sessão
- Logs finais de sessão

**Consequência:** Se uma tentativa de favorite/reblog falhar, o tracking ainda será registrado, inflando artificialmente as métricas de engagement.

### 4. Padrões Similares no Código

**Não foram encontrados outros locais** com tracking de "reply" para MoreLikeThis. A documentação menciona tracking de "reply", mas não foi encontrada implementação ativa.

## ⚠️ Avaliação de Impacto

### Severidade: **MÉDIA**

**Razões:**
- ✅ Não afeta funcionalidade core da aplicação
- ✅ Não causa crashes ou erros visíveis ao usuário
- ⚠️ Afeta qualidade dos dados de analytics
- ⚠️ Pode levar a decisões incorretas baseadas em métricas infladas
- ⚠️ Impacta a precisão do algoritmo "More Like This" ao longo do tempo

### Escopo do Problema

- **Arquivos afetados:** 1 arquivo (`FooterStatusDisplayItem.java`)
- **Métodos afetados:** 2 métodos (`onFavoriteClick`, `onBoostClick`)
- **Tipos de tracking afetados:** "favorite" e "reblog"
- **Impacto:** Todas as sessões de "More Like This" ativas

### Cenários de Falha

1. **Conexão interrompida:** Usuário clica em favorite, conexão cai, API falha, mas tracking já foi registrado
2. **Erro do servidor:** Servidor retorna 500/503, favorite não é salvo, mas analytics registram engagement
3. **Rate limiting:** Servidor retorna 429 (too many requests), ação é negada, mas tracking conta como sucesso
4. **Validação falha:** Servidor rejeita a ação por algum motivo, mas analytics já foram registrados

## ✅ Recomendação: **CORRIGIR**

### Justificativa

1. **Qualidade dos dados:** Analytics devem refletir ações reais, não tentativas
2. **Tomada de decisão:** Métricas incorretas podem levar a otimizações incorretas do algoritmo
3. **Simplicidade da correção:** A mudança é relativamente simples e de baixo risco
4. **Consistência:** Alinha o tracking com o padrão "otimistic UI update + callback confirmation"

### Abordagem de Correção

**Estratégia:** Mover o tracking para dentro do callback, verificando se a operação foi bem-sucedida através do status retornado.

**Para Favorite:**
- Remover tracking das linhas 443-446
- Adicionar tracking no callback (após linha 452)
- Verificar `r.favourited` para confirmar sucesso (quando estávamos favoritando, `r.favourited` deve ser `true`)

**Para Reblog:**
- Remover tracking das linhas 334-337
- Adicionar tracking no `boostConsumer` (após linha 344)
- Verificar `r.reblogged` para confirmar sucesso (quando estávamos fazendo boost, `r.reblogged` deve ser `true`)

**Desafio Técnico:**
- O callback recebe o Status atualizado, mas não há indicação explícita se foi sucesso ou erro
- Solução: Verificar se o campo booleano (`favourited`/`reblogged`) corresponde ao valor esperado
- Precisamos capturar o estado "esperado" antes da chamada para comparar no callback

## 🔧 Solução Proposta

### Exemplo de Implementação (Favorite)

```java
private void onFavoriteClick(View v){
	if(item.status.preview) return;
	applyInteraction(v, status -> {
		if(status == null)
			return;
		favorite.setSelected(!status.favourited);
		vibrateForAction(favorite, !status.favourited);
		
		// Capture expected state before API call
		boolean willBeFavorited = !status.favourited;
		
		AccountSessionManager.getInstance().getAccount(item.accountID).getStatusInteractionController().setFavorited(status, willBeFavorited, r->{
			// Only track if operation was successful (check actual state matches expected)
			if (willBeFavorited && r.favourited) {
				trackMoreLikeThisEngagement("favorite");
			}
			
			if (status.favourited && !GlobalUserPreferences.reduceMotion && !GlobalUserPreferences.likeIcon) {
				v.startAnimation(spin);
			}
			UiUtils.opacityIn(v);
			bindText(favorites, r.favouritesCount);
		});
	});
}
```

### Padrão Similar para Reblog

O mesmo padrão deve ser aplicado ao método `onBoostClick` e ao callback `boostConsumer`.

## 📊 Riscos da Correção

### Riscos Baixos
- ✅ Mudança localizada, não afeta outras funcionalidades
- ✅ Lógica de verificação é simples e direta
- ✅ Não altera a assinatura de métodos públicos

### Considerações
- ⚠️ Testar cenários de erro para garantir que tracking não acontece em falhas
- ⚠️ Verificar que o comportamento otimistic UI ainda funciona corretamente
- ⚠️ Confirmar que não há outros lugares que dependem do timing atual do tracking

## 📝 Conclusão

O problema é **real e válido**. O tracking de engagement está sendo registrado prematuramente, o que compromete a qualidade dos dados de analytics. A correção é **recomendada** e deve ser implementada para ambos os casos (favorite e reblog).

A solução proposta é **segura, simples e alinhada com boas práticas** de tracking de analytics (sempre após confirmação de sucesso).

---

**Data da Análise:** 2025-01-04  
**Analisado por:** Claude (Code Review Assistant)  
**Status:** Aguardando decisão do usuário
