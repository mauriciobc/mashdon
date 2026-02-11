# Instruções para Teste do TimeBonus Adaptativo

## Pré-requisitos

1. ✅ App recompilado com as mudanças do TimeBonus adaptativo
2. ✅ Recipe "Fed Trendy" configurada com `fetchHoursBack = 12`
3. ✅ Toggle "Considerar Idade" ativado na recipe (opcional, mas recomendado)

## Passos para Teste

### 1. Preparar Captura de Logs

Execute o script de captura em um terminal:

```bash
./capture_timebonus_test.sh
```

O script irá:
- Limpar logs antigos
- Capturar logs em tempo real
- Filtrar logs relevantes (TimeBonus, KITCHEN, Extended fetch, Smart Decay)

### 2. Atualizar Timeline no App

No dispositivo:
1. Abra o app
2. Navegue até a timeline da recipe "Fed Trendy"
3. Faça **pull-to-refresh** para forçar atualização
4. Aguarde 10-15 segundos para o processamento completo

### 3. Parar Captura

No terminal onde o script está rodando:
- Pressione `Ctrl+C` para parar a captura

### 4. Analisar Resultados

Execute o script de análise:

```bash
./analyze_timebonus_results.sh
```

O script irá mostrar:
- ✅ Se TimeBonus adaptativo foi aplicado
- ✅ Se Smart Decay foi detectado
- 📊 Janela temporal coberta
- 📊 Distribuição de idade dos posts
- 📊 Estatísticas de TimeBonus (min, max, média)
- ✅ Status do Extended fetch

## Resultados Esperados

### Com TimeBonus Adaptativo (fetchHoursBack = 12)

**TimeBonus:**
- Mínimo: ~0.45 (posts de 10h)
- Máximo: ~5.0 (posts recentes)
- Média: ~1.5-2.0

**Janela Temporal:**
- Cobertura: 8-12 horas (67-100% do desejado)
- Post mais antigo: 6-12 horas
- Gap: 0-4 horas não cobertas

**Distribuição de Idade:**
- < 30min: ~60-70%
- 30min-1h: ~5-10%
- 1-2h: ~10-15%
- 2-6h: ~10-15%
- 6-12h: ~5-10%

### Comparação com Antes

| Métrica | Antes | Esperado Agora |
|---------|-------|----------------|
| **Janela Coberta** | 2h (16.7%) | 8-12h (67-100%) |
| **TimeBonus Máximo** | 20.0 | 5.0 |
| **Posts 6-12h** | 0% | 5-10% |
| **Posts < 30min** | 91.9% | 60-70% |

## Troubleshooting

### TimeBonus adaptativo não detectado

**Possíveis causas:**
- Recipe não tem `fetchHoursBack > 4`
- App não foi recompilado
- Logs não foram capturados

**Solução:**
- Verificar configuração da recipe
- Recompilar app
- Verificar se logs estão sendo capturados

### Smart Decay não detectado

**Possíveis causas:**
- Toggle "Considerar Idade" não está ativado
- Recipe não foi salva após ativar toggle

**Solução:**
- Abrir FeedChefBuilder
- Ir para aba "Kitchen"
- Ativar toggle "Considerar Idade"
- Salvar recipe
- Atualizar timeline novamente

### Janela temporal ainda pequena

**Possíveis causas:**
- TimeBonus adaptativo não foi aplicado
- Smart Decay não está ativo
- Extended fetch não está funcionando

**Solução:**
- Verificar logs de TimeBonus adaptativo
- Verificar se Smart Decay está ativo
- Verificar logs de Extended fetch

## Logs Importantes

### TimeBonus Adaptativo
```
TimeBonus adaptativo: fetchHoursBack=12, usando maxBonus=5.0 (reduzido para janela longa)
```

### Smart Decay
```
Smart Decay: Adjusted freshness to 1080 minutes (18.0 hours) based on window of 12 hours
```

### Extended Fetch
```
Extended fetch (API) completed: 600 posts in 15 pages, scope=federated, hours=12
```

### KITCHEN base_score
```
KITCHEN base_score: id=... ageHours=6.5 timeBonus=0.71 interactionScore=10.0 ...
```

## Próximos Passos Após Teste

1. ✅ Validar que TimeBonus adaptativo está funcionando
2. ✅ Confirmar aumento da janela temporal
3. ✅ Verificar distribuição de idade melhorada
4. ✅ Documentar resultados no relatório de validação
