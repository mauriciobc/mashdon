# 📊 Guia de Avaliação de Funcionalidades de Timeline

Este guia explica como avaliar e analisar as diferentes funcionalidades de timeline implementadas no Moshidon.

## 🎯 O que são Timeline Features?

Timeline features são diferentes formas de visualizar e organizar posts no Mastodon. O Moshidon implementa vários tipos de timeline, cada um com suas características e algoritmos específicos.

## 📋 Tipos de Timeline Disponíveis

### 1. **HOME** - Timeline Pessoal
- **Descrição**: Mostra posts das pessoas que você segue
- **Algoritmo**: Cronológico (padrão do Mastodon)
- **Fragment**: `HomeTimelineFragment`
- **API**: `GetHomeTimeline`
- **Características**:
  - Filtra posts baseado nas preferências do usuário
  - Suporta carregamento de novos posts
  - Cache local para performance

### 2. **LOCAL** - Timeline Local
- **Descrição**: Posts públicos do seu servidor local
- **Algoritmo**: Cronológico
- **Fragment**: `LocalTimelineFragment`
- **API**: `GetPublicTimeline` (local=true)
- **Características**:
  - Apenas posts do servidor atual
  - Filtro de contexto: PUBLIC

### 3. **FEDERATED** - Timeline Federada
- **Descrição**: Posts públicos de todos os servidores federados
- **Algoritmo**: Cronológico
- **Fragment**: `FederatedTimelineFragment`
- **API**: `GetPublicTimeline` (local=false)
- **Características**:
  - Posts de toda a fediversa
  - Volume muito maior de posts
  - Filtro de contexto: PUBLIC

### 4. **ALGORITHMIC** - Timeline Algorítmica
- **Descrição**: Timeline home ordenada por engajamento
- **Algoritmo**: `EngagementTimelineAlgorithm`
- **Fragment**: `AlgorithmicTimelineFragment`
- **Fórmula de Score**:
  ```
  Score = (Reblogs × 2) + Favourites + Replies
  ```
- **Características**:
  - Ordena por engajamento (não cronológico)
  - Posts mais engajados aparecem primeiro
  - Baseado na timeline HOME

### 5. **HASHTAG** - Timeline de Hashtag
- **Descrição**: Posts de uma hashtag específica
- **Algoritmo**: Cronológico
- **Fragment**: `HashtagTimelineFragment`
- **API**: `GetHashtagTimeline`
- **Características**:
  - Suporta hashtags múltiplas (any, all, none)
  - Pode filtrar por local apenas
  - Filtro de contexto: PUBLIC

### 6. **LIST** - Timeline de Lista
- **Descrição**: Posts de uma lista customizada de usuários
- **Algoritmo**: Cronológico
- **Fragment**: `ListTimelineFragment`
- **API**: `GetListTimeline`
- **Características**:
  - Listas exclusivas ou inclusivas
  - Filtro de contexto: HOME

### 7. **BUBBLE** - Bubble Timeline
- **Descrição**: Timeline especial do Akkoma/Pleroma
- **Algoritmo**: Específico do servidor
- **Fragment**: `BubbleTimelineFragment`
- **API**: `GetBubbleTimeline`
- **Características**:
  - Disponível apenas em instâncias Akkoma/Pleroma
  - Mostra posts de "bolhas" de usuários

### 8. **CUSTOM_LOCAL_TIMELINE** - Timeline Local Customizada
- **Descrição**: Timeline local de outro servidor
- **Algoritmo**: Cronológico
- **Fragment**: `CustomLocalTimelineFragment`
- **API**: `GetPublicTimeline` (domínio específico)
- **Características**:
  - Permite ver timeline local de outros servidores
  - Único no Moshidon

### 9. **BOOKMARKS** - Bookmarks
- **Descrição**: Posts que você salvou
- **Algoritmo**: Cronológico (mais recente primeiro)
- **Fragment**: `BookmarkedStatusListFragment`
- **Características**:
  - Apenas seus próprios bookmarks
  - Filtro de contexto: HOME

### 10. **FAVORITES** - Favoritos
- **Descrição**: Posts que você favoritou
- **Algoritmo**: Cronológico (mais recente primeiro)
- **Fragment**: `FavoritedStatusListFragment`
- **Características**:
  - Apenas seus próprios favoritos
  - Filtro de contexto: HOME

### 11. **POST_NOTIFICATIONS** - Notificações de Posts
- **Descrição**: Notificações relacionadas a posts (mentions, replies)
- **Algoritmo**: Cronológico
- **Fragment**: `NotificationsListFragment`
- **Características**:
  - Filtra apenas notificações de posts
  - Diferente de notificações gerais

### 12. **FEED_CHEF** - Receitas Customizadas
- **Descrição**: Timelines customizadas com filtros e algoritmos avançados
- **Algoritmo**: Configurável (Pantry/Diet/Kitchen)
- **Fragment**: `FeedChefTimelineFragment`
- **Características**:
  - Sistema completo de receitas
  - Filtros avançados
  - Algoritmos customizáveis
  - **Já possui sistema de avaliação**: `evaluate_recipes.py`

## 🔍 Métricas para Avaliação

### 1. **Performance**
- **Tempo de carregamento**: Quanto tempo leva para carregar a primeira página
- **Taxa de atualização**: Frequência de novos posts
- **Uso de cache**: Eficiência do cache local
- **Chamadas de API**: Número de requisições necessárias

### 2. **Qualidade do Conteúdo**
- **Relevância**: Quão relevantes são os posts para o usuário
- **Diversidade**: Variedade de autores e tópicos
- **Engajamento**: Taxa de interação dos posts
- **Freshness**: Novidade dos posts

### 3. **Algoritmo (para ALGORITHMIC)**
- **Precisão do score**: Quão bem o algoritmo identifica posts relevantes
- **Distribuição de scores**: Variância dos scores calculados
- **Tendências**: Se favorece certos tipos de conteúdo

### 4. **Funcionalidade**
- **Filtros aplicados**: Eficácia dos filtros de conteúdo
- **Paginação**: Funcionamento do scroll infinito
- **Atualizações**: Carregamento de novos posts
- **Erros**: Taxa de erros e falhas

## 🛠️ Ferramentas de Avaliação

### Script Python: `evaluate_timelines.py`

O script `evaluate_timelines.py` permite avaliar diferentes aspectos das timelines:

```bash
# Lista todas as timelines disponíveis
python3 evaluate_timelines.py --list

# Avalia uma timeline específica
python3 evaluate_timelines.py --type HOME --account-id <account_id>

# Compara múltiplas timelines
python3 evaluate_timelines.py --compare HOME ALGORITHMIC --account-id <account_id>

# Avalia com dados reais da API
python3 evaluate_timelines.py --type ALGORITHMIC --use-api --config config.json

# Gera relatório detalhado
python3 evaluate_timelines.py --type ALGORITHMIC --html-detailed --account-id <account_id>
```

### Métricas Coletadas

O script coleta as seguintes métricas:

1. **Métricas de Performance**:
   - Tempo médio de carregamento
   - Número de posts por requisição
   - Taxa de cache hit
   - Número de chamadas de API

2. **Métricas de Conteúdo**:
   - Distribuição de engajamento
   - Diversidade de autores
   - Idade média dos posts
   - Taxa de posts com mídia

3. **Métricas de Algoritmo** (ALGORITHMIC):
   - Distribuição de scores
   - Correlação score-engajamento
   - Percentis de score
   - Eficácia do algoritmo

4. **Métricas de Qualidade**:
   - Taxa de posts válidos
   - Taxa de posts filtrados
   - Qualidade média dos posts
   - Relevância estimada

## 📊 Como Interpretar os Resultados

### Timeline HOME
- **Bom**: Carrega rápido, posts relevantes, boa diversidade
- **Ruim**: Lenta, posts antigos, pouca diversidade

### Timeline ALGORITHMIC
- **Bom**: Scores bem distribuídos, posts relevantes no topo, boa correlação score-engajamento
- **Ruim**: Scores muito concentrados, posts irrelevantes no topo, baixa correlação

### Timeline FEDERATED
- **Bom**: Alta diversidade, posts recentes, bom volume
- **Ruim**: Muito spam, posts muito antigos, baixa qualidade

### Timeline LOCAL
- **Bom**: Posts relevantes localmente, boa qualidade, comunidade ativa
- **Ruim**: Poucos posts, baixa atividade, baixa qualidade

## 🎯 Casos de Uso de Avaliação

### 1. Comparar HOME vs ALGORITHMIC
```bash
python3 evaluate_timelines.py --compare HOME ALGORITHMIC \
  --use-api --config config.json \
  --html-detailed
```

Isso gera um relatório comparando:
- Qual timeline mostra posts mais relevantes
- Qual tem melhor engajamento
- Qual é mais rápida
- Qual tem melhor diversidade

### 2. Avaliar Performance de uma Timeline
```bash
python3 evaluate_timelines.py --type FEDERATED \
  --use-api --config config.json \
  --metrics performance
```

### 3. Analisar Algoritmo de Engajamento
```bash
python3 evaluate_timelines.py --type ALGORITHMIC \
  --use-api --config config.json \
  --analyze-algorithm
```

Isso analisa:
- Distribuição de scores
- Eficácia do algoritmo
- Sugestões de melhoria

### 4. Avaliar Qualidade de Conteúdo
```bash
python3 evaluate_timelines.py --type HASHTAG \
  --hashtag science \
  --use-api --config config.json \
  --metrics quality
```

## 🔧 Configuração

### Arquivo de Configuração (`config.json`)

```json
{
  "mastodon": {
    "instance_url": "https://sua-instancia.social",
    "access_token": "seu-token-aqui"
  },
  "evaluation": {
    "sample_size": 100,
    "timeout_seconds": 30,
    "cache_enabled": true
  }
}
```

### Variáveis de Ambiente

```bash
export MASTODON_INSTANCE_URL="https://sua-instancia.social"
export MASTODON_ACCESS_TOKEN="seu-token-aqui"
```

## 📈 Exemplos de Relatórios

### Relatório de Performance
```
Timeline: ALGORITHMIC
Tempo médio de carregamento: 1.2s
Posts por requisição: 20
Taxa de cache hit: 45%
Chamadas de API: 3
```

### Relatório de Algoritmo
```
Timeline: ALGORITHMIC
Score médio: 12.5
Score mediano: 8.0
Score P90: 25.0
Correlação score-engajamento: 0.78
```

### Relatório de Qualidade
```
Timeline: FEDERATED
Posts válidos: 95%
Posts filtrados: 5%
Qualidade média: 0.72
Diversidade de autores: 0.85
```

## 🚀 Próximos Passos

1. **Execute avaliações regulares**: Compare timelines periodicamente
2. **Monitore métricas**: Acompanhe mudanças ao longo do tempo
3. **Otimize algoritmos**: Use os dados para melhorar algoritmos
4. **Teste melhorias**: Avalie antes e depois de mudanças

## 📚 Referências

- [README_RECIPES.md](README_RECIPES.md) - Avaliação de receitas Feed Chef
- [Feature.md](Feature.md) - Documentação de features
- [evaluate_recipes.py](evaluate_recipes.py) - Script de avaliação de receitas
- [mastodon/src/main/java/org/joinmastodon/android/model/TimelineDefinition.java](mastodon/src/main/java/org/joinmastodon/android/model/TimelineDefinition.java) - Definição de timelines

