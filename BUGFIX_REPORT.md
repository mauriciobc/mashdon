# Relatório de Correções de Bugs - Logcat Review

**Data:** 2026-01-06  
**Aplicativo:** org.joinmastodon.android.moshidon.debug

## Problemas Identificados e Corrigidos

### 1. ✅ CORRIGIDO: Long Monitor Contention no SynonymDatabase

**Problema:**
- **Erro:** `Long monitor contention with owner SynonymDatabaseLoader (...) for 5.903s`
- **Localização:** `org.joinmastodon.android.algorithm.SynonymDatabase.java:137`
- **Descrição:** O lock `LOCK` estava sendo mantido durante toda a operação de I/O (leitura do arquivo JSON), bloqueando outras threads que tentavam acessar `getSynonyms()` durante o carregamento.

**Solução Implementada:**
- Refatoração do método `loadFromResources()` para realizar I/O **fora do lock**
- Uso de estruturas temporárias durante o carregamento
- Atualização atômica das estruturas compartilhadas apenas no final (operação rápida)
- Adição do método auxiliar `parseLanguageBlockToMap()` para processamento assíncrono

**Arquivo Modificado:**
- `mastodon/src/main/java/org/joinmastodon/android/algorithm/SynonymDatabase.java`

**Benefícios:**
- Elimina bloqueio de threads durante carregamento
- Permite acesso concorrente a `getSynonyms()` mesmo durante carregamento inicial
- Melhora significativa na responsividade do app durante inicialização

---

### 2. ✅ CORRIGIDO: API 409 Conflict em `/api/v1/markers`

**Problema:**
- **Erro:** `Response{protocol=h2, code=409, message=, url=https://ursal.zone/api/v1/markers} received error: {"error":"Conflict during update, please try again"}`
- **Descrição:** O servidor retorna 409 quando há conflito de versão (outro cliente atualizou o marker). O código atual não tratava este erro especificamente, apenas resetava o estado e tentava novamente no próximo scroll.

**Solução Implementada:**
- Tratamento específico para erro HTTP 409
- Implementação de retry automático com backoff exponencial (500ms, 1000ms, 2000ms)
- Limite máximo de 2 retries para evitar loops infinitos
- Aplicado em todos os locais que usam `SaveMarkers`

**Arquivos Modificados:**
- `mastodon/src/main/java/org/joinmastodon/android/fragments/HomeTimelineFragment.java`
- `mastodon/src/main/java/org/joinmastodon/android/fragments/NotificationsFragment.java`
- `mastodon/src/main/java/org/joinmastodon/android/fragments/NotificationsListFragment.java`

**Benefícios:**
- Reduz falhas em atualizações de markers quando há concorrência
- Melhora experiência do usuário ao lidar automaticamente com conflitos de versão
- Resiliência melhorada em cenários multi-dispositivo

---

### 3. ℹ️ DOCUMENTADO: Erro FrameInsert

**Problema:**
- **Erro:** `FrameInsert open fail: No such file or directory`
- **Descrição:** Este erro parece ser interno do sistema Android, não relacionado ao código da aplicação. O "FrameInsert" é um componente do sistema de renderização do Android (provavelmente relacionado ao SurfaceFlinger ou compositor gráfico).

**Ação:**
- Documentado como problema do sistema Android/MIUI
- Não requer ação do código da aplicação
- Pode ser ignorado a menos que cause problemas visíveis na UI

---

### 4. ℹ️ DOCUMENTADO: IllegalStateException no ImageCache

**Problema:**
- **Erro:** `java.lang.IllegalStateException: Another thread has this file open -- should never happen (Explain with AI) at me.grishka.appkit.imageloader.ImageCache.get(ImageCache.java:335)`
- **Descrição:** Erro de concorrência na biblioteca externa `me.grishka.appkit.imageloader.ImageCache`. Este é um bug conhecido na biblioteca de terceiros.

**Ação:**
- Documentado como problema da biblioteca externa
- O código da aplicação já trata este erro adequadamente (não causa crash)
- Para correção definitiva, seria necessário:
  1. Reportar bug ao mantenedor da biblioteca `me.grishka.appkit`
  2. Ou considerar criar um fork e corrigir a sincronização no `ImageCache.get()`

**Uso na Aplicação:**
- O `ImageCache` é usado em múltiplos locais:
  - `PhotoViewer.java` - para compartilhar/salvar imagens
  - `SettingsAboutAppFragment.java` - para limpar cache
  - `AudioPlayerService.java` - para avatares
  - `PushNotificationReceiver.java` - para ícones de notificação

**Observação:** O erro não está causando crashes críticos, mas pode resultar em falhas ocasionais no carregamento de imagens.

---

## Problemas Menores (Não Críticos)

### Warnings de Permissão MIUI
- Vários avisos sobre `pkgName: org.joinmastodon.android.moshidon.debug has no permission`
- `Access denied finding property "vendor.display.enable_optimal_refresh_rate"`
- **Ação:** Específicos do sistema MIUI, não afetam funcionalidade core do app
- Podem ser ignorados ou tratados com checks de permissão mais robustos no futuro

### QueueBuffer Timeout
- `QueueBuffer time out on org.joinmastodon.android.moshidon.debug/org.joinmastodon.MainActivity, count=1, avg=8 ms, max=8 ms`
- **Ação:** Performance warning menor. 8ms está dentro de limites aceitáveis (16ms para 60fps)
- Monitorar se valores aumentarem significativamente

### Erros RTMode System Server (MIUI)
- **Erro:** Vários erros relacionados a `RTMode` e `System Server` nos logs
- **Descrição:** RTMode é um componente interno do sistema MIUI (Xiaomi) responsável por gerenciar recursos em tempo real e renderização. Esses erros são **específicos do sistema operacional**, não do código da aplicação.

**Análise:**
- ✅ **Nenhuma referência a RTMode encontrada no código** do aplicativo
- ✅ O app usa apenas serviços padrão do Android (`WindowManager`, `NotificationManager`, `AudioManager`, etc.) via `getSystemService()`
- ⚠️ Erros relacionados a permissões ou sobrecarga de recursos do sistema MIUI

**Causas Possíveis:**
1. **Permissões Insuficientes:** MIUI pode estar bloqueando acesso a certos serviços do sistema
2. **Sobrecarga de Recursos:** Uso intenso de recursos do sistema pode causar erros internos no RTMode
3. **Conflitos com Temas/Módulos:** Customizações do MIUI podem interferir

**Ação Recomendada:**
- **Não requer correção no código do app** - são erros do sistema operacional
- Se causar problemas visíveis (crash, travamentos):
  1. Verificar permissões do app nas configurações do MIUI
  2. Desabilitar otimizações de bateria para o app
  3. Limpar cache do sistema
  4. Considerar atualizar MIUI (versões mais recentes podem ter correções)
- **Monitoramento:** Observar se os erros estão associados a problemas funcionais reais

**Nota:** Como não há código no app referenciando RTMode, não há ação técnica possível no lado do aplicativo. Esses são avisos do sistema que podem ser ignorados a menos que causem problemas funcionais observáveis.

---

## Resumo

### Bugs Corrigidos: 2
1. ✅ Long Monitor Contention no SynonymDatabase
2. ✅ API 409 Conflict handling

### Problemas Documentados: 3
1. ℹ️ FrameInsert (sistema Android)
2. ℹ️ ImageCache IllegalStateException (biblioteca externa)
3. ℹ️ RTMode System Server (sistema MIUI)

### Impacto
- **Performance:** Melhorias significativas na inicialização e responsividade
- **Estabilidade:** Melhor handling de conflitos de API
- **UX:** Menos falhas silenciosas em operações de sincronização

---

## Próximos Passos Recomendados

1. **ImageCache:**
   - Considerar criar wrapper com retry logic para operações de cache
   - Ou contribuir correção para biblioteca upstream

2. **Monitoramento:**
   - Adicionar métricas para rastrear frequência de erros 409
   - Monitorar tempo de carregamento do SynonymDatabase

3. **Testes:**
   - Adicionar testes de concorrência para SynonymDatabase
   - Testar cenários de conflito de markers (multi-dispositivo)
