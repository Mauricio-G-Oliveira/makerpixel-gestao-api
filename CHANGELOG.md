# Changelog — Central Contábil API (makerpixel-gestao-api)

Todas as modificações e melhorias relevantes da API são registradas neste documento.

---

## [4.1.2] - 2026-11-30

### 🚀 Central Contábil API v4.1.2: Ajustes Finais Pré-Deploy, Calculadora RTC e Login Real

#### Fase 1 — Autenticação Real e Endpoint de Validação
- **Endpoint `GET /api/auth/me`:** Implementação do endpoint de checagem de sessão ativa no `AuthController` e `AuthService`, retornando o perfil e os módulos liberados do usuário autenticado via JWT.
- **Campo `modulosLiberados`:** Adição do array de módulos liberados no record `LoginResponse` para consumo pelo frontend.

#### Fase 2 — Calculadora RTC da Receita Federal & Mapeamento de Objetos
- **Endpoint Oficial de Cálculo:** Atualização da URL de cálculo para `POST /calculadora/regime-geral` com base padrão `https://piloto-cbs.tributos.gov.br/servico/calculadora-consumo/api`.
- **Endpoint de Metadados de Versão:** Integração com `GET /calculadora/dados-abertos/versao` (`versaoApp`, `versaoDb`, `dataVersaoDb`, `descricaoVersaoDb`), eliminando valores inventados ou estáticos. Retorno `OFFLINE` quando inacessível sem fallback local.
- **Mapeamento Tolerante em `objetos[]`:** Mapeamento da estrutura de retorno oficial por item (`nObj`, `tribCalc.IBSCBS.gIBSCBS` com `vBC`, `gCBS`, `gIBSUF`, `gIBSMun`, `memoriaCalculo`) com resolução case-insensitive de chaves.
- **Validação de Vigência Temporal:** Rejeição explícita com mensagem clara para operações a partir de 2027 (ano que exige alíquotas nominais da Receita Federal).
- **Rastreabilidade da Versão Regulatória:** Gravação de `versaoDb` em `reforma_lote`, `reforma_item` e `auditoria_pendente` para histórico das regras fiscais aplicadas.
- **Testes Unitários com MockRestServiceServer:** Suíte cobrindo leitura de versão, resposta `objetos`, recusa de 2027 e fail-closed em indisponibilidade.

#### Fase 4 — Documentação e Badges
- **Status da Integração SIEG:** Atualizado para "Em preparação" no README da API.
- **Links Relativos:** Remoção de links absolutos locais nas documentações.
- **Versão do Projeto:** Atualização da versão no `pom.xml` para `4.1.2`.

---

## [4.1.1] - 2026-11-26

### 🛡️ Central Contábil API v4.1.1: Correções Pré-Deploy, Resiliência RTC e Segurança

#### Segurança Crítica de Endpoints Internos
- **Fail-Closed nos Agendamentos Cron:** Endpoints `/interno/*` rejeitam requisições sem segredo com HTTP 401. Remoção de autenticação via query param (`?secret=`), aceitando exclusivamente cabeçalho `X-Notasync-Cron-Secret`.
- **Comparação em Tempo Constante:** Utilização de `MessageDigest.isEqual` para prevenção contra timing attacks na validação do segredo.
- **Auditoria de Startup:** Verificação automática da configuração de `NOTASYNC_CRON_SECRET` com log de alerta seguro em produção sem expor o segredo.

#### Resiliência da Calculadora RTC
- **Tratamento de Indisponibilidade:** Implementação de `CalculadoraRtcIndisponivelException` e status `OFFLINE` quando a calculadora oficial não responder e `rtc.fallback-local=false`.
- **Eliminação de Versão Fictícia:** Migration Flyway V12 (`V12__remover_default_versao_calculadora.sql`) removendo defaults estáticos das tabelas `reforma_lote` e `reforma_item`.

#### Concorrência e Transação Atômica do Worker
- **Fila Concorrente com `SKIP LOCKED`:** Busca de pendências utilizando `SELECT ... FOR UPDATE SKIP LOCKED` e transição imediata para `PROCESSANDO`.
- **Transação Curta por Documento:** Remoção de `@Transactional` global; chamadas HTTP à Calculadora RTC executadas estritamente fora da transação de banco. Persistência de resultados em transação isolada (`REQUIRES_NEW`).
- **Limpeza de Pendências Travadas:** Mecanismo automático de reset para `PENDENTE` de itens em `PROCESSANDO` há mais de 15 minutos.
- **Lock Distribuído na Ação Manual:** `pg_try_advisory_lock` no botão "Conferir pendentes agora" por escritório, retornando HTTP 409 em concorrência.
- **Controle de Limites do Plano:** Respeito aos limites mensais de auditoria contratados (1.000 / 5.000 / 20.000 notas).

#### Transparência da Integração SIEG
- **Feature Flag `sieg.habilitada`:** Desativada por padrão (`false`).
- **Status Honesto:** Registro de status `EM_PREPARACAO` no cofre, sem testes de conexão fictícios enquanto aguarda documentação oficial.

#### Isolamento e Storage
- **XML Exclusivo no Storage Privado:** Coluna `conteudo_xml` mantida nula para economizar volume no PostgreSQL ao salvar no storage Supabase.
- **Documentação de RLS:** Criação de `AUDITORIA_RLS.md` detalhando honestamente o isolamento multi-tenant atual e o roadmap v4.2.

---

## [4.1.0] - 2026-11-25

### 🚀 Central Contábil API v4.1: Auditoria Contínua & Hub de Fontes de Documentos

#### Hub Unificado de Documentos Fiscais Multi-Fonte
- **Tabela `documento_fiscal`:** Ingestão centralizada de documentos fiscais com chave de acesso única por escritório (`uk_doc_fiscal_escritorio_chave`).
- **Deduplicação Inteligente:** Mesma chave vinda de múltiplas fontes (`NOTASYNC_SEF`, `SIEG`, `UPLOAD`) compõe um único registro com lista agregada de origens.
- **Tratamento de Cancelamentos:** Eventos de cancelamento posteriores atualizam a situação do documento existente sem duplicar registros.
- **Padrão Strategy (`FonteDocumentos`):** Implementações modulares e desacopladas `NotaSyncSefFonte`, `UploadFonte` e `SiegFonte`.

#### Auditoria Contínua e Idempotente de IBS/CBS
- **Fila `auditoria_pendente`:** Desacoplamento total entre o download/ingestão de documentos e a execução do cálculo tributário.
- **Worker Resiliente (`AuditoriaContinuaWorkerService`):** Processamento em segundo plano consumindo a fila em lotes, com retentativas e backoff exponencial em caso de indisponibilidade da Calculadora RTC.
- **Idempotência por Chave + Versão:** Documentos já auditados na mesma versão ativa da Calculadora RTC são preservados sem re-cálculo desnecessário.
- **Sincronização com Em Dia:** Geração/atualização automática da tarefa *"Revisar divergências IBS/CBS – empresa X – mês Y"* sem duplicidades se houver pendências fiscais.
- **Reconferência sob Demanda:** Endpoint para reprocessar todo o mês de uma empresa quando houver atualização das regras tributárias da LC 214/2025.

#### Integração SIEG (NF-e 55 & CT-e 57)
- **Cofre Seguro de Credenciais:** Chaves de API de terceiros armazenadas com criptografia de envelope AES-256-GCM (`sieg_config`).
- **Endpoints Seguros (`/api/v1/integracoes/sieg`):** Consulta mascarada (exibindo apenas os últimos 4 dígitos e data), salvamento no cofre, teste de conexão e remoção.
- **Logs Sanitizados:** Logs estritamente sem chaves, XMLs brutos ou dados pessoais.

#### Infraestrutura, Banco e Deploy
- **Migration Flyway V11 (`V11__auditoria_continua.sql`):** Criação das tabelas `documento_fiscal`, `auditoria_pendente`, `sieg_config`, índices de performance, políticas de isolamento RLS e purga de resquícios de módulos legados.
- **Pipeline Render Orquestrado (`render.yaml`):** Agendamento coordenado em sequência com Postgres advisory lock: NotaSync (04:00) → SIEG (04:30) → Auditoria Contínua (05:00) → Em Dia (06:00).

---

## [4.0.0] - 2026-11-24

### 🚀 Central Contábil API v4: Produto Enxuto, Em Dia Reescrito, Cron Agendado, LGPD e Deploy

#### Limpeza de Módulos Descontinuados
- **Remoção de Entidades e Endpoints:** Exclusão de controladores, serviços e repositórios de conciliação bancária legada, limites de faturamento e módulos legados.
- **Migration Flyway V9:** Criação de `V9__remover_tabelas_descontinuadas.sql` para remoção segura das tabelas obsoletas no banco Supabase Postgres.

#### Melhorias no NotaSync & Reforma Tributária
- **Cofre Seguro de Certificados A1:** Criptografia de envelope AES-256-GCM.
- **Exportação de Planilhas via API:** Adicionado endpoint `GET /api/v1/notasync/empresas/{cnpj}/mes/{anoMes}/excel` para geração e download de planilha estruturada de notas do mês diretamente pelo servidor.
- **Auditoria IBS/CBS (LC 214/2025):** Integração com a Calculadora RTC como microsserviço privado.

#### Novo Módulo Em Dia (Reescrito do Zero)
- **Migration Flyway V10:** Criação de `V10__emdia_novo_modulo.sql` com as tabelas `emdia_modelo_tarefa`, `emdia_tarefa`, `emdia_anotacao` e colunas estendidas em `empresa` (`tipo`, `tem_funcionario`, responsáveis por setor).
- **Geração Idempotente de Tarefas:** Endpoint `POST /api/v1/emdia/gerar-mes` com regras de aplicação por regime tributário e exigência de funcionário.
- **Tarefas Automáticas Preventivas:** Deduplicação inteligente de eventos:
  - SAT 8002: *Vincular contador no SAT – empresa X*;
  - Certificado A1 vencendo em até 30 dias: *Renovar Certificado Digital A1*;
  - Divergência da Reforma: *Revisar divergências IBS/CBS – mês Y*.
- **Endpoint Agendado para Cron:** Adicionado `POST /interno/emdia/gerar-mes-cron` protegido pelo cabeçalho `X-Notasync-Cron-Secret` para geração autônoma de rotinas mensais.

#### Garantias LGPD (Artigos 17 e 18)
- **Portabilidade de Dados (`GET /api/v1/escritorio/lgpd/exportar-dados`):** Exporta arquivo compactado ZIP contendo todos os dados do escritório (empresas, tarefas, usuários, metadados de certificados e notas) em formato JSON.
- **Direito ao Esquecimento (`POST /api/v1/escritorio/lgpd/excluir-escritorio`):** Exclusão permanente de todo o acervo do escritório, com dupla confirmação exigindo o CNPJ cadastrado.

#### Deploy em Produção (Render & Supabase)
- **Render Blueprint (`render.yaml`):** Especificação completa para deploy automatizado da API Java 21 Web Service, Calculadora RTC Private Service e Cron Jobs periódicos.
- **Health Check (`/health` e `/api/health`):** Rota pública retornando status 200 UP e versão da API para monitoramento gratuito via UptimeRobot.
- **CORS Configurável:** Restrição estrita para origens de produção (`https://app.makerpixeltech.com.br`).
