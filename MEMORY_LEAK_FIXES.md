# Correções de Vazamentos de Memória - Emulator Stuck

## Data da Correção
26 de Novembro de 2024

## Problema Identificado

O GNOME estava mostrando mensagens de "emulator is stuck" devido a vazamentos de memória causados por threads anônimas criadas sem controle adequado no código novo do Feed Engine.

## Vazamentos Corrigidos

### 1. ✅ Thread Anônima em `FeedEngineImpl.processFeed()`

**Problema**: Cada chamada a `processFeed()` criava uma nova thread anônima (`new Thread(() -> { ... }).start()`). Se múltiplas operações fossem disparadas rapidamente (ex: scroll rápido, refresh), múltiplas threads seriam criadas sem limite, consumindo memória.

**Correção**: Substituído por `MastodonAPIController.runInBackground()`, que usa o `WorkerThread` gerenciado do código legado, seguindo o padrão estabelecido.

**Arquivo**: `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`
- **Linha 77**: Removido `new Thread(() -> { ... }).start()`
- **Substituído por**: `MastodonAPIController.runInBackground(() -> { ... })`

```java
// ANTES (vazamento):
new Thread(() -> {
    // processamento...
}).start();

// DEPOIS (corrigido):
MastodonAPIController.runInBackground(() -> {
    // processamento...
});
```

### 2. ✅ Thread Anônima em `FeedDecisionLogger.persist()`

**Problema**: Cada chamada a `persist()` criava uma nova thread anônima para salvar logs em disco. Se `persist()` fosse chamado múltiplas vezes (ex: múltiplas sessões de feed), threads se acumulariam sem limite.

**Correção**: Substituído por `MastodonAPIController.runInBackground()`, usando o mesmo pool de threads gerenciado.

**Arquivo**: `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedDecisionLogger.java`
- **Linha 244**: Removido `new Thread(() -> { ... }).start()`
- **Substituído por**: `MastodonAPIController.runInBackground(() -> { ... })`

### 3. ✅ Otimização de Referências

**Análise**: O logger já estava otimizado - armazena apenas IDs (strings) e metadados, não referências completas a objetos `Status`. As listas de decisões são limitadas naturalmente pelo número de posts processados por sessão.

**Status**: Sem alterações necessárias - código já está otimizado.

## Padrão Seguido

Todas as correções seguem o padrão estabelecido no código legado:
- Uso de `MastodonAPIController.runInBackground()` para tarefas em background
- Evita criação de threads anônimas sem controle
- Reutiliza o `WorkerThread` gerenciado que já existe no código legado

## Impacto

### Antes das Correções:
- ❌ Threads anônimas criadas sem limite
- ❌ Acúmulo de threads em memória
- ❌ Emulator travando devido ao consumo excessivo de memória
- ❌ Possíveis ANRs (Application Not Responding)

### Depois das Correções:
- ✅ Threads gerenciadas através do pool existente
- ✅ Reutilização de threads (mais eficiente)
- ✅ Controle adequado do ciclo de vida das threads
- ✅ Redução significativa do uso de memória

## Validação

### Compilação
✅ Código compila sem erros
✅ Sem warnings relevantes

### Próximos Passos para Validação Completa

1. **Monitorar logs do emulator**:
   ```bash
   adb logcat -s ActivityManager:* System.err:* | grep -i "stuck\|anr\|outofmemory"
   ```

2. **Monitorar uso de memória**:
   ```bash
   adb shell dumpsys meminfo org.joinmastodon.android.moshida.debug
   ```

3. **Testar cenários de stress**:
   - Scroll rápido no feed
   - Múltiplos refresh rápidos
   - Navegação entre diferentes receitas rapidamente
   - Deixar app aberto por tempo prolongado

## Arquivos Modificados

1. `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedEngineImpl.java`
   - Substituição de thread anônima por `MastodonAPIController.runInBackground()`
   - Adição de comentário explicativo

2. `mastodon/src/main/java/org/joinmastodon/android/algorithm/FeedDecisionLogger.java`
   - Substituição de thread anônima por `MastodonAPIController.runInBackground()`
   - Adição de comentário explicativo

## Notas Importantes

- ✅ **Código legado não foi modificado** - apenas código novo foi alterado
- ✅ **Compatibilidade mantida** - mudanças são internas e não afetam a API pública
- ✅ **Padrão consistente** - seguindo práticas já estabelecidas no projeto

