# Plano Detalhado de Atualização do Java - Moshidon

## 📋 Visão Geral

Este documento apresenta um plano completo e sistemático para atualizar o codebase do Moshidon da versão atual **Java 17** para a **versão mais recente suportada** (Java 21 LTS ou superior, conforme compatibilidade do Android Gradle Plugin).

**Branch de trabalho:** `upgrade/java-latest`  
**Data de criação:** 2024  
**Versão atual:** Java 17  
**Versão alvo:** Java 21 LTS (ou superior, se suportado)

---

## 🎯 Objetivos

1. **Modernizar a base de código** para aproveitar melhorias de performance e segurança
2. **Garantir compatibilidade** com as versões mais recentes do Android e ferramentas de build
3. **Melhorar a manutenibilidade** através de recursos modernos da linguagem
4. **Manter estabilidade** durante a transição, sem quebrar funcionalidades existentes

---

## 📊 Análise do Estado Atual

### Configuração Atual

| Componente | Versão Atual | Localização |
|------------|--------------|------------|
| **Java Language Version** | 17 | `mastodon/build.gradle:7` |
| **Source Compatibility** | Java 17 | `mastodon/build.gradle:131` |
| **Target Compatibility** | Java 17 | `mastodon/build.gradle:132` |
| **Gradle** | 8.14.1 | `gradle/wrapper/gradle-wrapper.properties:4` |
| **Android Gradle Plugin** | 8.13.2 | `build.gradle:2` |
| **Compile SDK** | 34 | `mastodon/build.gradle:12` |
| **Target SDK** | 34 | `mastodon/build.gradle:18` |
| **CI/CD JDK** | 17 | `.github/workflows/nightly-builds.yml:40` |

### Dependências Críticas

As seguintes dependências precisam ser verificadas para compatibilidade:

- `androidx.annotation:annotation:1.6.0`
- `com.squareup.okhttp3:okhttp:3.14.9`
- `me.grishka.litex:*` (várias versões)
- `me.grishka.appkit:appkit:1.2.16`
- `com.google.code.gson:gson:2.9.0`
- `org.jsoup:jsoup:1.14.3`
- `com.android.tools:desugar_jdk_libs:2.0.3`
- `org.unifiedpush.android:connector:3.0.7`

---

## 🔍 Fase 1: Pesquisa e Validação de Compatibilidade

### 1.1 Verificar Suporte do Android Gradle Plugin

**Tarefas:**
- [ ] Consultar documentação oficial do AGP 8.13.2 sobre versões Java suportadas
- [ ] Verificar se há versão mais recente do AGP que suporte Java 21+
- [ ] Testar build local com Java 21 para identificar incompatibilidades imediatas

**Ferramentas:**
- Documentação Android: https://developer.android.com/build
- Release notes do AGP
- Teste local: `./gradlew clean build --warning-mode all`

**Critérios de Sucesso:**
- Confirmar que AGP 8.13.2 suporta Java 21 (ou identificar versão mínima necessária)
- Documentar limitações conhecidas

### 1.2 Verificar Compatibilidade de Dependências

**Tarefas:**
- [ ] Executar `./gradlew dependencies` para mapear árvore completa de dependências
- [ ] Verificar versões mínimas de cada dependência que suportam Java 21
- [ ] Identificar dependências que precisam ser atualizadas
- [ ] Verificar se há breaking changes nas atualizações necessárias

**Ferramentas:**
```bash
./gradlew dependencies > dependencies-report.txt
./gradlew dependencyUpdates
```

**Critérios de Sucesso:**
- Lista completa de dependências que precisam atualização
- Plano de atualização de versões com ordem de prioridade

### 1.3 Análise de Código com jdeps

**Tarefas:**
- [ ] Compilar o projeto com Java 17
- [ ] Executar `jdeps` para identificar uso de APIs internas ou deprecated
- [ ] Verificar uso de APIs removidas em Java 21
- [ ] Identificar padrões de código que podem se beneficiar de recursos do Java 21

**Ferramentas:**
```bash
jdeps --multi-release 21 --class-path <classpath> mastodon/build/intermediates/classes/
```

**Critérios de Sucesso:**
- Relatório de APIs problemáticas
- Lista de refatorações necessárias

---

## 🛠️ Fase 2: Preparação do Ambiente

### 2.1 Atualizar Ferramentas de Build

**Tarefas:**
- [ ] Verificar se Gradle 8.14.1 suporta Java 21 (provavelmente sim, mas validar)
- [ ] Considerar atualização para Gradle 8.10+ se necessário
- [ ] Atualizar Android Gradle Plugin se versão mais recente suportar melhor Java 21

**Arquivos a modificar:**
- `gradle/wrapper/gradle-wrapper.properties`
- `build.gradle` (versão do AGP)

**Critérios de Sucesso:**
- Build tools atualizados e compatíveis
- Build limpo executando com sucesso

### 2.2 Configurar Ambiente de Desenvolvimento Local

**Tarefas:**
- [ ] Instalar JDK 21 no ambiente de desenvolvimento
- [ ] Configurar `JAVA_HOME` para apontar para JDK 21
- [ ] Verificar que Android Studio suporta Java 21
- [ ] Atualizar configurações do projeto no Android Studio

**Critérios de Sucesso:**
- Ambiente local configurado e testado
- Build local funcionando com Java 21

---

## 📝 Fase 3: Atualização de Configurações

### 3.1 Atualizar build.gradle do Módulo Principal

**Arquivo:** `mastodon/build.gradle`

**Mudanças necessárias:**

```gradle
java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)  // Atualizar de 17 para 21
    }
}

android {
    // ... outras configurações ...
    
    compileOptions {
        sourceCompatibility JavaVersion.VERSION_21  // Atualizar de VERSION_17
        targetCompatibility JavaVersion.VERSION_21  // Atualizar de VERSION_17
        coreLibraryDesugaringEnabled true
    }
}
```

**Tarefas:**
- [ ] Atualizar `JavaLanguageVersion.of(17)` para `JavaLanguageVersion.of(21)`
- [ ] Atualizar `sourceCompatibility` para `JavaVersion.VERSION_21`
- [ ] Atualizar `targetCompatibility` para `JavaVersion.VERSION_21`
- [ ] Verificar se `coreLibraryDesugaringEnabled` ainda é necessário (pode não ser com Java 21)

**Critérios de Sucesso:**
- Configurações atualizadas
- Build executando sem erros de configuração

### 3.2 Atualizar Workflow do GitHub Actions

**Arquivo:** `.github/workflows/nightly-builds.yml`

**Mudanças necessárias:**

```yaml
- name: set up JDK 21
  uses: actions/setup-java@v4  # Atualizar de v3 para v4
  with:
    java-version: '21'  # Atualizar de '17' para '21'
    distribution: 'corretto'
    cache: gradle
```

**Tarefas:**
- [ ] Atualizar versão do JDK de 17 para 21
- [ ] Considerar atualizar `actions/setup-java` para v4 (mais recente)
- [ ] Testar workflow em branch separada antes de merge

**Critérios de Sucesso:**
- Workflow atualizado
- Build CI/CD executando com sucesso

### 3.3 Atualizar Documentação

**Arquivo:** `README.md`

**Mudanças necessárias:**

Atualizar a linha 90:
```markdown
As this app is using Java 21 features, you need JDK 21 or newer to build it.
```

**Tarefas:**
- [ ] Atualizar referência de Java 17 para Java 21 no README
- [ ] Verificar outras documentações que mencionem versão do Java

**Critérios de Sucesso:**
- Documentação atualizada e precisa

---

## 🔄 Fase 4: Atualização de Dependências

### 4.1 Priorização de Atualizações

**Ordem de prioridade:**

1. **Críticas (podem quebrar build):**
   - AndroidX libraries
   - Android Gradle Plugin (se necessário)
   - Desugar JDK Libs

2. **Importantes (melhorias de compatibilidade):**
   - OkHttp
   - Gson
   - Jsoup

3. **Opcionais (melhorias incrementais):**
   - Bibliotecas de UI (litex, appkit)
   - Bibliotecas de teste

### 4.2 Processo de Atualização

**Para cada dependência:**

1. Verificar changelog da nova versão
2. Verificar breaking changes
3. Atualizar versão no `build.gradle`
4. Executar build e testes
5. Verificar comportamento em runtime
6. Documentar mudanças necessárias no código

**Tarefas:**
- [ ] Atualizar `com.android.tools:desugar_jdk_libs` para versão compatível com Java 21
- [ ] Verificar e atualizar bibliotecas AndroidX para versões mais recentes
- [ ] Atualizar outras dependências conforme necessário
- [ ] Resolver conflitos de dependências

**Critérios de Sucesso:**
- Todas as dependências atualizadas e compatíveis
- Sem conflitos de dependências
- Build executando com sucesso

---

## 🧹 Fase 5: Refatoração de Código

### 5.1 Remover APIs Deprecated

**Tarefas:**
- [ ] Identificar uso de APIs deprecated através de warnings do compilador
- [ ] Substituir por alternativas modernas
- [ ] Testar funcionalidade após cada substituição

**Exemplos comuns:**
- Substituir `new Date()` por `Instant` ou `LocalDateTime`
- Atualizar uso de `StringBuffer` para `StringBuilder` (se ainda houver)
- Modernizar uso de Collections

### 5.2 Aproveitar Recursos do Java 21

**Recursos disponíveis no Java 21:**

1. **Records** (desde Java 14, mas pode ser usado mais amplamente)
   - Simplificar classes de dados
   - Melhorar imutabilidade

2. **Pattern Matching** (desde Java 16)
   - Simplificar `instanceof` checks
   - Melhorar legibilidade

3. **Text Blocks** (desde Java 15)
   - Melhorar strings multi-linha

4. **Sealed Classes** (desde Java 17)
   - Melhorar hierarquias de classes

5. **Virtual Threads** (Java 21)
   - Potencial para melhorias de performance em operações assíncronas

**Tarefas:**
- [ ] Identificar oportunidades de usar Records
- [ ] Aplicar Pattern Matching onde apropriado
- [ ] Considerar Virtual Threads para operações de rede (se aplicável)
- [ ] Refatorar gradualmente, mantendo compatibilidade

**Critérios de Sucesso:**
- Código modernizado onde faz sentido
- Sem regressões funcionais
- Melhorias de legibilidade e manutenibilidade

### 5.3 Resolver Problemas de Compilação

**Tarefas:**
- [ ] Compilar projeto e identificar todos os erros
- [ ] Categorizar erros (sintaxe, APIs removidas, incompatibilidades)
- [ ] Resolver erros um por um
- [ ] Documentar soluções para referência futura

**Critérios de Sucesso:**
- Projeto compilando sem erros
- Todos os warnings documentados e justificados

---

## 🧪 Fase 6: Testes e Validação

### 6.1 Testes Unitários

**Tarefas:**
- [ ] Executar todos os testes unitários: `./gradlew test`
- [ ] Verificar cobertura de testes
- [ ] Corrigir testes quebrados
- [ ] Adicionar testes para novas funcionalidades (se aplicável)

**Critérios de Sucesso:**
- 100% dos testes passando
- Cobertura mantida ou melhorada

### 6.2 Testes de Integração

**Tarefas:**
- [ ] Executar testes de integração: `./gradlew connectedAndroidTest`
- [ ] Testar em diferentes dispositivos/emuladores
- [ ] Verificar comportamento em diferentes versões do Android (minSdk 23+)

**Critérios de Sucesso:**
- Todos os testes de integração passando
- Comportamento consistente em diferentes dispositivos

### 6.3 Testes Manuais

**Tarefas:**
- [ ] Instalar APK de debug em dispositivo físico
- [ ] Testar funcionalidades principais:
  - [ ] Login/autenticação
  - [ ] Timeline/feed
  - [ ] Postagem de conteúdo
  - [ ] Interações (like, boost, reply)
  - [ ] Navegação
  - [ ] Configurações
- [ ] Verificar performance e responsividade
- [ ] Testar em diferentes cenários de uso

**Critérios de Sucesso:**
- Todas as funcionalidades principais funcionando
- Performance igual ou melhor que antes
- Sem crashes ou erros visíveis

### 6.4 Testes de Performance

**Tarefas:**
- [ ] Comparar tempo de build antes e depois
- [ ] Verificar uso de memória durante execução
- [ ] Testar startup time do app
- [ ] Verificar se há melhorias de performance com Java 21

**Ferramentas:**
- Android Profiler
- Gradle build scans
- Benchmarking tools

**Critérios de Sucesso:**
- Performance mantida ou melhorada
- Build time aceitável

---

## 🚀 Fase 7: Deploy e Monitoramento

### 7.1 Preparação para Merge

**Tarefas:**
- [ ] Revisar todas as mudanças: `git diff master`
- [ ] Criar commit descritivo com todas as mudanças
- [ ] Atualizar CHANGELOG (se existir)
- [ ] Criar Pull Request com descrição detalhada

**Template de PR:**
```markdown
## Atualização para Java 21

### Mudanças Principais
- Atualizado de Java 17 para Java 21
- Atualizadas dependências para compatibilidade
- Refatorações de código para usar recursos modernos

### Testes Realizados
- [x] Build local
- [x] Testes unitários
- [x] Testes de integração
- [x] Testes manuais
- [x] CI/CD

### Breaking Changes
- Nenhum (ou listar se houver)

### Notas
- [Adicionar observações relevantes]
```

### 7.2 Merge e Deploy

**Tarefas:**
- [ ] Code review (se aplicável)
- [ ] Merge para branch master
- [ ] Monitorar build do CI/CD
- [ ] Verificar deploy de nightly build

**Critérios de Sucesso:**
- Merge realizado com sucesso
- CI/CD executando sem erros
- Nightly build gerado corretamente

### 7.3 Monitoramento Pós-Deploy

**Tarefas:**
- [ ] Monitorar logs de erro (se houver sistema de logging)
- [ ] Coletar feedback de usuários beta (se aplicável)
- [ ] Verificar métricas de performance
- [ ] Documentar problemas encontrados

**Período de monitoramento:** 1-2 semanas após deploy

**Critérios de Sucesso:**
- Sem aumento significativo de erros
- Feedback positivo ou neutro
- Performance estável

---

## 📚 Recursos e Referências

### Documentação Oficial

- [Java 21 Release Notes](https://openjdk.org/projects/jdk/21/)
- [Android Gradle Plugin Compatibility](https://developer.android.com/build/releases/gradle-plugin)
- [Gradle Java Toolchains](https://docs.gradle.org/current/userguide/toolchains.html)
- [Java Migration Guide](https://docs.oracle.com/en/java/javase/21/migrate/)

### Ferramentas Úteis

- **jdeps**: Análise de dependências Java
- **jdeprscan**: Scanner de APIs deprecated
- **Gradle Dependency Updates Plugin**: Verificar atualizações
- **Android Lint**: Identificar problemas de compatibilidade

### Comandos Úteis

```bash
# Verificar versão do Java
java -version

# Compilar e testar
./gradlew clean build test

# Verificar dependências
./gradlew dependencies

# Análise de dependências Java
jdeps --multi-release 21 mastodon/build/intermediates/classes/

# Verificar APIs deprecated
jdeprscan --release 21 mastodon/build/intermediates/classes/
```

---

## ⚠️ Riscos e Mitigações

### Riscos Identificados

1. **Incompatibilidade de Dependências**
   - **Risco:** Alguma dependência pode não suportar Java 21
   - **Mitigação:** Testar cada dependência individualmente, ter plano de rollback

2. **Breaking Changes em APIs**
   - **Risco:** Uso de APIs removidas ou alteradas
   - **Mitigação:** Análise prévia com jdeps, refatoração gradual

3. **Problemas de Performance**
   - **Risco:** Degradação de performance (improvável, mas possível)
   - **Mitigação:** Benchmarks antes/depois, monitoramento contínuo

4. **Problemas em Runtime**
   - **Risco:** Comportamento diferente em produção
   - **Mitigação:** Testes extensivos, deploy gradual

### Plano de Rollback

Se problemas críticos forem encontrados:

1. Reverter merge para branch anterior
2. Documentar problemas encontrados
3. Criar issues para resolver problemas específicos
4. Replanejar abordagem

---

## ✅ Checklist Final

Antes de considerar a atualização completa:

- [ ] Todas as fases anteriores concluídas
- [ ] Build executando sem erros
- [ ] Todos os testes passando
- [ ] Testes manuais realizados e aprovados
- [ ] Documentação atualizada
- [ ] CI/CD funcionando
- [ ] Code review aprovado (se aplicável)
- [ ] Plano de rollback preparado
- [ ] Equipe notificada (se aplicável)

---

## 📅 Timeline Estimado

| Fase | Duração Estimada | Dependências |
|------|------------------|--------------|
| Fase 1: Pesquisa | 2-4 horas | - |
| Fase 2: Preparação | 1-2 horas | Fase 1 |
| Fase 3: Configurações | 1 hora | Fase 2 |
| Fase 4: Dependências | 2-4 horas | Fase 3 |
| Fase 5: Refatoração | 4-8 horas | Fase 4 |
| Fase 6: Testes | 4-6 horas | Fase 5 |
| Fase 7: Deploy | 1-2 horas | Fase 6 |
| **Total** | **15-27 horas** | - |

*Nota: Timeline pode variar baseado em complexidade encontrada e problemas inesperados.*

---

## 🎓 Lições Aprendidas

*Esta seção será preenchida após a conclusão da atualização com insights e aprendizados do processo.*

---

## 📝 Notas Adicionais

- Este plano é um documento vivo e deve ser atualizado conforme o progresso
- Priorizar estabilidade sobre velocidade
- Testar extensivamente antes de merge
- Documentar todas as decisões importantes

---

**Última atualização:** [Data será preenchida durante execução]  
**Status:** 🟡 Em Planejamento  
**Responsável:** [Preencher conforme necessário]

