# Status da Investigação - Timeout no Trending

## ✅ Preparação Completa

### Ambiente Configurado
- ✅ **Emulador Pixel_9**: Iniciado e conectado
- ✅ **App Debug**: Instalado e rodando (org.joinmastodon.android.moshidon.debug)
- ✅ **Logcat**: Configurado e pronto para captura detalhada
- ✅ **Análise de Código**: Completa

### Arquivos Criados
- `TRENDING_TIMEOUT_INVESTIGATION.md` - Documentação completa da investigação
- `trending_timeout_investigation.log` - Logs capturados (será preenchido durante teste)

## 📊 Descobertas da Análise de Código

### Configuração Atual
1. **Timeout Padrão**: 60 segundos (connect, write, read)
2. **GetTrendingStatuses**: NÃO tem timeout customizado (usa padrão de 60s)
3. **Endpoint**: `/api/v1/trends/statuses`
4. **Comparação**: SearchFragment usa 180s (3 minutos) para buscas

### Código Relevante
- **GetTrendingStatuses.java**: Classe simples, sem timeout customizado
- **DiscoverPostsFragment.java**: Usa SimpleCallback, não tem tratamento de erro explícito
- **MastodonAPIController.java**: Timeout aplicado apenas se `req.timeout > 0`

## 🎯 Próximo Passo: Reproduzir o Problema

### Instruções para Teste

1. **Navegar até Trending**:
   - Abra o app no emulador (já está rodando)
   - Toque na aba "Discover" (ícone de lupa na barra inferior)
   - Selecione a primeira tab "Posts" (Trending Posts)

2. **Aguardar Timeout**:
   - O timeout deve ocorrer após aproximadamente 60 segundos
   - Observe o comportamento na UI

3. **Verificar Logs**:
   - Os logs serão capturados automaticamente em `trending_timeout_investigation.log`
   - O logcat está filtrando:
     - `MastodonAPIController:*` (DEBUG)
     - `GetTrendingStatuses:*`
     - `DiscoverPostsFragment:*`
     - `StatusListFragment:*`
     - `BaseStatusListFragment:*`
     - Todos os erros (`*:E`)

### Comandos Úteis

```bash
# Ver logs em tempo real
tail -f trending_timeout_investigation.log

# Ver últimas linhas do log
tail -100 trending_timeout_investigation.log

# Procurar por timeout/erro
grep -i "timeout\|error\|failed" trending_timeout_investigation.log

# Ver logs do logcat diretamente
adb logcat -v time "*:S" "MastodonAPIController:D" "*:E" | grep -i trending
```

## 🔍 O Que Procurar nos Logs

Quando o timeout ocorrer, os logs devem conter:

1. **Requisição Enviada**:
   ```
   MastodonAPIController: Sending request: Request{method=GET, url=https://[domain]/api/v1/trends/statuses...}
   ```

2. **Timeout/Erro** (após ~60s):
   ```
   MastodonAPIController: Request{...} failed
   java.net.SocketTimeoutException: timeout
   ```

3. **Callback de Erro**:
   - Stack trace completo
   - Tipo de exceção
   - Mensagem de erro

## 💡 Possíveis Soluções (Após Análise dos Logs)

### Solução 1: Aumentar Timeout
Se o servidor está demorando mais de 60s:
```java
new GetTrendingStatuses(offset, count)
    .setTimeout(120000) // 2 minutos
    .setCallback(...)
```

### Solução 2: Adicionar Tratamento de Erro
Adicionar callback `onError` no `DiscoverPostsFragment` para melhor UX.

### Solução 3: Implementar Retry
Adicionar lógica de retry com backoff.

### Solução 4: Cache
Implementar cache dos resultados de trending.

## 📝 Notas

- O app está rodando (PID: 4102)
- Logcat está ativo e capturando logs
- Buffer de logcat foi limpo, pronto para captura limpa
- Documentação completa em `TRENDING_TIMEOUT_INVESTIGATION.md`

## 🚀 Pronto para Teste!

Tudo está configurado. Agora é só navegar até a tela de Trending no app e os logs serão capturados automaticamente.
