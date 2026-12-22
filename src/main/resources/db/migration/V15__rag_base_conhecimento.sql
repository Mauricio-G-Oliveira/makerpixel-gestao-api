-- ==============================================================================
-- Central Contábil v4.1 - Migration V15: Assistente RAG Custo Zero (Etapa 1)
-- ==============================================================================
-- Etapa 1 (custo zero): recuperação textual em português (FTS) + código exato +
-- sinônimos fiscais, com citação obrigatória de Fonte e Referência.
-- Extensão vector e coluna embedding (768) ficam preparadas (NULL) para fase futura.

CREATE EXTENSION IF NOT EXISTS vector;

-- 1. Cota mensal de perguntas IA/RAG por plano
ALTER TABLE plano
    ADD COLUMN IF NOT EXISTS limite_perguntas_ia_mes INT NOT NULL DEFAULT 100;

UPDATE plano SET limite_perguntas_ia_mes = 100  WHERE id = 'plano-essencial';
UPDATE plano SET limite_perguntas_ia_mes = 400  WHERE id = 'plano-escritorio';
UPDATE plano SET limite_perguntas_ia_mes = 1500 WHERE id = 'plano-escritorio-plus';

-- 2. Documentos e trechos da base de conhecimento (multi-tenant opcional)
CREATE TABLE IF NOT EXISTS conhecimento_documento (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    escritorio_id UUID NULL REFERENCES escritorio(id) ON DELETE CASCADE,
    titulo VARCHAR(255) NOT NULL,
    categoria VARCHAR(50) NOT NULL,
    fonte VARCHAR(255) NOT NULL,
    ativo BOOLEAN NOT NULL DEFAULT TRUE,
    criado_em TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_conhecimento_doc_categoria CHECK (
        categoria IN ('REFORMA_RTC', 'SEF_SC_NOTASYNC', 'AJUDA_SISTEMA', 'ESCRITORIO_INTERNO')
    ),
    CONSTRAINT chk_conhecimento_doc_fonte CHECK (char_length(trim(fonte)) > 0)
);

CREATE INDEX IF NOT EXISTS idx_conhecimento_doc_escritorio ON conhecimento_documento(escritorio_id);
CREATE INDEX IF NOT EXISTS idx_conhecimento_doc_categoria ON conhecimento_documento(categoria);

CREATE TABLE IF NOT EXISTS conhecimento_trecho (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    documento_id UUID NOT NULL REFERENCES conhecimento_documento(id) ON DELETE CASCADE,
    escritorio_id UUID NULL REFERENCES escritorio(id) ON DELETE CASCADE,
    ordem INT NOT NULL DEFAULT 1,
    referencia VARCHAR(150) NOT NULL,
    conteudo TEXT NOT NULL,
    resposta_pronta TEXT NULL,
    embedding vector(768) NULL,
    busca_fts tsvector GENERATED ALWAYS AS (
        to_tsvector('portuguese', coalesce(referencia, '') || ' ' || coalesce(conteudo, ''))
    ) STORED,
    criado_em TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_conhecimento_trecho_ref CHECK (char_length(trim(referencia)) > 0),
    CONSTRAINT uk_conhecimento_trecho_doc_ordem UNIQUE (documento_id, ordem)
);

CREATE INDEX IF NOT EXISTS idx_conhecimento_trecho_fts ON conhecimento_trecho USING GIN (busca_fts);
CREATE INDEX IF NOT EXISTS idx_conhecimento_trecho_escritorio ON conhecimento_trecho(escritorio_id);
CREATE INDEX IF NOT EXISTS idx_conhecimento_trecho_doc ON conhecimento_trecho(documento_id);

-- 3. Dicionário de sinônimos fiscais
CREATE TABLE IF NOT EXISTS sinonimo_fiscal (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    termo_usuario VARCHAR(120) NOT NULL,
    termo_base VARCHAR(120) NOT NULL,
    criado_em TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_sinonimo_fiscal UNIQUE (termo_usuario, termo_base)
);

-- 4. Controle mensal de uso por escritório
CREATE TABLE IF NOT EXISTS ia_uso_mensal (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    escritorio_id UUID NOT NULL REFERENCES escritorio(id) ON DELETE CASCADE,
    ano_mes VARCHAR(7) NOT NULL,
    perguntas_realizadas INT NOT NULL DEFAULT 0,
    atualizado_em TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW(),
    CONSTRAINT uk_ia_uso_escritorio_mes UNIQUE (escritorio_id, ano_mes)
);

-- ==============================================================================
-- Sinônimos Fiscais (termo_usuario -> termo_base)
-- ==============================================================================
INSERT INTO sinonimo_fiscal (termo_usuario, termo_base) VALUES
    ('nota cancelada', 'cancelamento'),
    ('certificado vencido', 'validade certificado A1'),
    ('certificado expirado', 'validade certificado A1'),
    ('vinculo sat', '8002'),
    ('contador nao vinculado', '8002'),
    ('pendente de vinculo', '8002'),
    ('sem vinculo', '8002'),
    ('consumo indevido', '110 656 657'),
    ('limite de consultas', '657 656 110'),
    ('excesso de requisicoes', '657'),
    ('sef fora do ar', '108 109'),
    ('empresa sem notas', '117'),
    ('certificado revogado', '284'),
    ('certificado invalido', '280'),
    ('cesta basica', '200003 Anexo I'),
    ('hortifruti', '200014 Anexo XV'),
    ('medicamentos', '200032 Art. 133'),
    ('insumos agropecuarios', '200038 Anexo IX'),
    ('diferimento', 'CST 515'),
    ('aliquota zero', '200003 200014'),
    ('planilha xml', 'XML para Excel'),
    ('obrigacao mensal', 'Em Dia')
ON CONFLICT DO NOTHING;

-- ==============================================================================
-- Documentos da Base Oficial Inicial (sempre com Fonte obrigatória)
-- ==============================================================================
INSERT INTO conhecimento_documento (id, escritorio_id, titulo, categoria, fonte, ativo) VALUES
    ('10000000-0000-0000-0000-000000000001', NULL, 'FAQ Oficial — Central de Ajuda Central Contábil (37 Perguntas)', 'AJUDA_SISTEMA', 'Central de Ajuda Central Contábil (faq.js)', TRUE),
    ('10000000-0000-0000-0000-000000000002', NULL, 'Catálogo Técnico de Retornos e Erros SEF/SC (cStat)', 'SEF_SC_NOTASYNC', 'Boletim Técnico SEF/SC 2026/003 (notasync.mjs)', TRUE),
    ('10000000-0000-0000-0000-000000000003', NULL, 'Manuais Rápidos dos Módulos Central Contábil', 'AJUDA_SISTEMA', 'Manual Operacional Central Contábil', TRUE),
    ('10000000-0000-0000-0000-000000000004', NULL, 'Reforma Tributária IBS/CBS — Regras Conferidas no Projeto (LC 214/2025)', 'REFORMA_RTC', 'LC 214/2025 & Calculadora RTC Receita Federal', TRUE)
ON CONFLICT (id) DO NOTHING;

-- ==============================================================================
-- 1) 37 Perguntas Oficiais do FAQ da Ajuda (extraídas integralmente de faq.js)
-- ==============================================================================
INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) VALUES
    ('20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001', NULL, 1, 'FAQ pp-o-que-preciso',
     'O que preciso para começar a usar o sistema? comecar inicio requisitos certificado cnpj configuracao',
     'Você precisa apenas de duas coisas: o arquivo do certificado digital A1 (.pfx ou .p12) do contador ou do escritório com a senha dele, e a lista de CNPJs das empresas clientes (em arquivo CSV ou digitados na hora). Depois de enviar o certificado e importar os CNPJs, o sistema já consegue iniciar as buscas.'),
    ('20000000-0000-0000-0000-000000000002', '10000000-0000-0000-0000-000000000001', NULL, 2, 'FAQ pp-subir-certificado',
     'Como subir o certificado digital A1 pela primeira vez? subir enviar upload pfx p12 a1 assistente termo',
     'Abra o NotaSync no menu lateral e clique em "Assistente Primeiros Passos" (ou em "Configurar via Assistente" no cartão do certificado). Leia e aceite o Termo de Custódia, escolha o arquivo .pfx ou .p12 (limite de 50 KB) e digite a senha do certificado.'),
    ('20000000-0000-0000-0000-000000000003', '10000000-0000-0000-0000-000000000001', NULL, 3, 'FAQ pp-importar-empresas',
     'Como importar as empresas e qual é o modelo do CSV? importar csv planilha empresas modelo clientes cnpj',
     'No NotaSync, acesse a aba "Empresas Monitoradas" e clique em "+ Adicionar / Importar CSV". Você pode subir um arquivo .csv ou colar uma lista com CNPJ e razão social separados por ponto e vírgula, por exemplo: cnpj;razao_social e 11.222.333/0001-81;Mercado Modelo Ltda. O sistema confere o dígito verificador do CNPJ, evita duplicidades e respeita o limite do seu plano.'),
    ('20000000-0000-0000-0000-000000000004', '10000000-0000-0000-0000-000000000001', NULL, 4, 'FAQ pp-tempo-notas',
     'Quanto tempo leva até as primeiras notas aparecerem? tempo demora aparecer primeira busca sincronizacao lote',
     'Logo após configurar o certificado e as empresas, a primeira sincronização consulta os lotes disponíveis na SEF/SC e traz as notas em poucos instantes. Em empresas sem vínculo ativo de contabilista no SAT, as notas só passam a chegar depois que o vínculo for feito no portal da Fazenda.'),
    ('20000000-0000-0000-0000-000000000005', '10000000-0000-0000-0000-000000000001', NULL, 5, 'FAQ cert-so-contador',
     'Por que o sistema pede só o certificado do contador e não o de cada cliente? contador clientes unico contabilista procuracao sat',
     'A SEF/SC possui um serviço próprio para escritórios de contabilidade: usando apenas o certificado do contador (e-CPF ou e-CNPJ), o sistema consegue baixar os documentos de todas as empresas que estiverem vinculadas a ele no cadastro do SAT. Assim você não precisa pedir nem guardar dezenas de certificados de clientes.'),
    ('20000000-0000-0000-0000-000000000006', '10000000-0000-0000-0000-000000000001', NULL, 6, 'FAQ cert-a1-vs-a3',
     'Qual a diferença entre certificado A1 e A3? O A3 funciona aqui? a1 a3 token cartao smartcard pfx nuvem',
     'O certificado A1 é um arquivo digital (.pfx ou .p12) instalado por arquivo, por isso funciona nas buscas automáticas em nuvem a qualquer hora do dia. Já o certificado A3 fica dentro de um token USB ou cartão com leitora presa ao computador local e exige digitação física de PIN, por isso o A3 não funciona para buscas em nuvem.'),
    ('20000000-0000-0000-0000-000000000007', '10000000-0000-0000-0000-000000000001', NULL, 7, 'FAQ cert-onde-fica',
     'Onde o certificado fica guardado e como ele é protegido? cofre seguranca criptografia aes guardado protecao mascara',
     'O arquivo do certificado A1 é cifrado antes de ser gravado no Cofre Seguro do servidor (usando criptografia em envelope AES-256-GCM com chave exclusiva por certificado). Ele não fica salvo na memória do seu navegador e na tela o documento do titular aparece sempre mascarado.'),
    ('20000000-0000-0000-0000-000000000008', '10000000-0000-0000-0000-000000000001', NULL, 8, 'FAQ cert-quem-ve-senha',
     'Quem consegue ver a senha do meu certificado? senha privacidade sigilo suporte visualizar ver',
     'Ninguém. Quando você digita a senha no envio, ela vai pela conexão segura (HTTPS) direto para o cofre cifrado no servidor e é apagada da memória da tela logo em seguida. Nem a equipe de suporte nem outros usuários do escritório conseguem visualizar a senha depois de salva.'),
    ('20000000-0000-0000-0000-000000000009', '10000000-0000-0000-0000-000000000001', NULL, 9, 'FAQ cert-vencimento',
     'O que acontece quando o certificado A1 vence? validade certificado A1 vence vencimento vencido expirado 30 dias 15 dias 7 dias parou',
     'O cartão do certificado no NotaSync mostra avisos visuais com 30, 15 e 7 dias antes da data de vencimento (e o Em Dia também pode gerar lembrete). Se o certificado chegar a vencer sem troca, a busca automática para em todas as empresas até você clicar em "Trocar Certificado" e enviar o novo arquivo válido.'),
    ('20000000-0000-0000-0000-000000000010', '10000000-0000-0000-0000-000000000001', NULL, 10, 'FAQ sat-vinculo-pendente',
     'O que é o vínculo no SAT e como resolver Pendente de vínculo cStat 8002? 8002 cstat 8002 sat vinculo pendente contabilista sem vinculo',
     'O aviso "Pendente de vínculo" (cStat 8002) acontece quando a SEF/SC responde que o seu escritório ainda não consta como contabilista vinculado àquele CNPJ. Para resolver: acesse o portal SAT da SEF/SC, confirme ou solicite o vínculo de contabilista com a empresa e depois aguarde o próximo ciclo do NotaSync.'),
    ('20000000-0000-0000-0000-000000000011', '10000000-0000-0000-0000-000000000001', NULL, 11, 'FAQ notasync-horario-busca',
     'Em quais horários a busca automática do NotaSync roda? horario hora automatica ciclo quando frequencia agendamento',
     'O robô executa ciclos automáticos ao longo do dia (nos horários agendados a cada 2 horas no servidor) respeitando as janelas da SEF/SC. Quando uma empresa não tem notas novas (retorno 117), a próxima consulta automática dela é programada para 12 horas depois, evitando excesso de requisições.'),
    ('20000000-0000-0000-0000-000000000012', '10000000-0000-0000-0000-000000000001', NULL, 12, 'FAQ notasync-buscar-agora',
     'Posso clicar em Buscar agora toda hora? buscar agora manual demora intervalo aguardar travado',
     'Use o botão "Buscar agora" apenas quando precisar muito conferir uma nota recém-emitida fora da janela normal. A SEF/SC bloqueia temporariamente consultas repetidas em intervalos curtos; por isso o próprio sistema trava novas buscas manuais até passar o tempo mínimo de espera.'),
    ('20000000-0000-0000-0000-000000000013', '10000000-0000-0000-0000-000000000001', NULL, 13, 'FAQ notasync-cancelamentos',
     'Como o NotaSync trata notas canceladas? cancelada cancelamento evento 110111 110112 duplicada',
     'Quando um cliente cancela uma NFC-e na Fazenda (eventos 110111 ou 110112), o NotaSync lê o evento, encontra a nota pela chave de acesso de 44 dígitos e atualiza a situação dela para CANCELADA, evitando registros duplicados ou soma indevida no faturamento monitorado.'),
    ('20000000-0000-0000-0000-000000000014', '10000000-0000-0000-0000-000000000001', NULL, 14, 'FAQ notasync-zip-importacao',
     'Como baixar o ZIP do mês e importar no sistema contábil? zip baixar download xml importar sistema contabil dominio',
     'No topo do NotaSync, clique em "Baixar ZIP do Mês" para pegar os XMLs da carteira inteira, ou filtre uma empresa específica e clique em "ZIP desta Empresa". Depois de baixar o arquivo .zip, basta extrair ou importar diretamente no importador fiscal do seu sistema contábil — ou enviar para as abas XML para Excel e Auditor IBS/CBS aqui dentro.'),
    ('20000000-0000-0000-0000-000000000015', '10000000-0000-0000-0000-000000000001', NULL, 15, 'FAQ notasync-retencao-13-meses',
     'Por quanto tempo os arquivos XML ficam guardados? tempo guardado retencao 13 meses antigo retroativo meses',
     'Os XMLs sincronizados ficam guardados no armazenamento seguro do sistema pelo período de 13 meses para consulta, auditoria e novo download em ZIP. Já na SEF/SC, a janela para buscar notas retroativas pela primeira vez é apenas o mês atual e os 2 meses anteriores.'),
    ('20000000-0000-0000-0000-000000000016', '10000000-0000-0000-0000-000000000001', NULL, 16, 'FAQ notasync-matriz-filial',
     'Matriz e filial usam o mesmo cadastro ou têm inscrição estadual diferente? matriz filial ie inscricao estadual estabelecimento cnpj',
     'Cada estabelecimento (matriz e cada filial) tem seu próprio CNPJ (raiz igual, final diferente) e sua própria Inscrição Estadual. Por isso, importe o CNPJ da matriz e os CNPJs das filiais separadamente na lista de empresas e verifique o vínculo de cada um no SAT.'),
    ('20000000-0000-0000-0000-000000000017', '10000000-0000-0000-0000-000000000001', NULL, 17, 'FAQ erro-656-limite',
     'O que é rejeição 656, 657 ou 110 limite de consultas na SEF? 656 657 110 consumo indevido limite bloqueio espera requisicoes',
     'Esses avisos indicam que houve muitas consultas em sequência para o mesmo CNPJ (consumo indevido / excesso de requisições). Você não precisa mexer em nada: o NotaSync espera sozinho o tempo pedido pela SEF/SC (1 hora no aviso 110 ou até 24 horas no bloqueio 657) antes de tentar buscar novamente.'),
    ('20000000-0000-0000-0000-000000000018', '10000000-0000-0000-0000-000000000001', NULL, 18, 'FAQ erro-sef-fora-do-ar',
     'Apareceu que a SEF/SC está fora do ar código 108 ou 109. O que fazer? 108 109 fora do ar instabilidade manutencao sef nsu',
     'Os retornos 108 e 109 mostram que o serviço da Secretaria da Fazenda de SC está em manutenção ou instável no momento. Não há perda de notas: o robô aguarda a normalização e retoma a busca do ponto exato onde parou (último NSU confirmado).'),
    ('20000000-0000-0000-0000-000000000019', '10000000-0000-0000-0000-000000000001', NULL, 19, 'FAQ erro-empresa-sem-notas',
     'Por que uma empresa aparece sem notas no período cStat 117? 117 sem notas vazio nao veio nota nenhuma nota periodo',
     'O retorno 117 não é erro: significa que o sistema consultou a SEF/SC corretamente e não havia nenhuma nota nova emitida para aquele CNPJ naquele intervalo. Se você sabe que houve emissão, confirme se o CNPJ está correto, se é NFC-e modelo 65 e se a emissão não ocorreu fora da janela permitida.'),
    ('20000000-0000-0000-0000-000000000020', '10000000-0000-0000-0000-000000000001', NULL, 20, 'FAQ erro-certificado-invalido',
     'Deu erro de certificado inválido ou senha errada códigos 280, 281 ou 284. Como resolver? 280 281 284 certificado invalido senha errada incorreta revogado',
     'Confira se o arquivo selecionado tem extensão .pfx ou .p12, pertence ao padrão ICP-Brasil, não está vencido (281) nem revogado (284) e se a senha digitada não tem espaços extras ou maiúsculas trocadas. Para corrigir, clique em "Trocar Certificado" no cartão do NotaSync e envie novamente.'),
    ('20000000-0000-0000-0000-000000000021', '10000000-0000-0000-0000-000000000001', NULL, 21, 'FAQ ibs-o-que-confere',
     'O que o Auditor IBS/CBS confere em cada nota fiscal? confere audita grupo cst cclasstrib ncm aliquota reducao conta',
     'Para cada item da nota, o auditor verifica: 1) se o XML trouxe as tags do grupo IBS/CBS exigidas pela NT 2025.002; 2) se o CST e o cClassTrib estão compatíveis com o NCM do produto conforme a tabela da LC 214/2025; 3) se houve redução legal de alíquota prevista para aquele item; e 4) se a conta de CBS, IBS Estadual e IBS Municipal fecha dentro da tolerância.'),
    ('20000000-0000-0000-0000-000000000022', '10000000-0000-0000-0000-000000000001', NULL, 22, 'FAQ ibs-status-auditoria',
     'O que significam os resultados da auditoria OK, Divergência, Enquadramento e Sem Grupo? confere diverge nao calculado ok divergencia enquadramento sem grupo semaforo',
     '• OK (Conforme): valores destacados e enquadramento batem com a regra.\n• Divergência de Valor: o imposto calculado no XML difere do valor de referência.\n• Enquadramento Inválido: o CST ou cClassTrib usado na nota não combina com o NCM/regra do item.\n• Sem Grupo IBS/CBS: o ERP emitiu a nota sem as tags da Reforma Tributária.\n• Erro de Cálculo (Não calculado): faltam dados válidos de base de cálculo ou a calculadora não pôde retornar o item.'),
    ('20000000-0000-0000-0000-000000000023', '10000000-0000-0000-0000-000000000001', NULL, 23, 'FAQ ibs-calculadora-receita',
     'Como funciona a calculadora da Receita Federal e a versão das regras? calculadora receita federal rtc piloto versao regras versaodb reconferir',
     'Na auditoria em nuvem, o sistema envia os dados da operação (NCM, CST, cClassTrib, base de cálculo, município e UF) para a Calculadora RTC da Receita Federal — que é um serviço público em piloto da LC 214/2025. Cada conferência salva a versão da tabela de regras aplicada (versaoDb), permitindo reconferir o mês inteiro caso a Receita atualize alguma alíquota.'),
    ('20000000-0000-0000-0000-000000000024', '10000000-0000-0000-0000-000000000001', NULL, 24, 'FAQ ibs-ncm-errado',
     'E se o NCM estiver errado no cadastro de produtos do cliente? ncm errado cadastro produto tabela propria anexo cesta basica',
     'O auditor analisa a nota pelo NCM que veio gravado dentro do XML. Se o cadastro do produto do cliente estiver com um NCM errado, a conferência pode apontar um enquadramento diferente do real. Por isso, diante de alertas frequentes em um produto, vale revisar o NCM no cadastro do cliente ou subir uma tabela própria de referência na aba de conferência.'),
    ('20000000-0000-0000-0000-000000000025', '10000000-0000-0000-0000-000000000001', NULL, 25, 'FAQ ibs-quem-corrige',
     'Se uma nota der divergência, quem corrige a nota? corrige corrigir emissor erp parecer cliente carta de correcao',
     'O Auditor IBS/CBS apenas aponta onde está o erro e gera um comparativo lado a lado com parecer técnico pronto para você copiar e mandar ao cliente. A correção da parametrização fiscal e eventual emissão de carta de correção ou nota substituta devem ser feitas pelo emissor diretamente no ERP ou emissor de notas da empresa.'),
    ('20000000-0000-0000-0000-000000000026', '10000000-0000-0000-0000-000000000001', NULL, 26, 'FAQ ibs-regra-2027',
     'O cálculo já serve para notas com data a partir de 2027? 2027 2026 aliquotas nominais transicao teste futuro',
     'Em 2026 vigoram as alíquotas de teste do período de transição da LC 214/2025 (CBS 0,90% e IBS UF 0,10%). A partir de 2027, a Receita Federal exige o envio de alíquotas nominais na operação; até que essas alíquotas definitivas sejam implementadas, o sistema recusa cálculos datados de 2027 em diante com aviso claro.'),
    ('20000000-0000-0000-0000-000000000027', '10000000-0000-0000-0000-000000000001', NULL, 27, 'FAQ emdia-cadastrar-obrigacao',
     'Como cadastrar uma obrigação mensal no módulo Em Dia? cadastrar obrigacao modelo tarefa gerar mes mensal em dia',
     'Entre em "Em Dia" e abra a aba "Modelos de Tarefa". Clique para criar um novo modelo informando o nome da obrigação (ex.: DAS, PGDAS-D, DCTFWeb), o setor responsável (Fiscal, Contábil, DP ou Geral), o dia de vencimento e para quais empresas ela vale. Depois clique em "Gerar Mês" no topo — você pode clicar quantas vezes quiser que o sistema nunca duplica tarefas já criadas.'),
    ('20000000-0000-0000-0000-000000000028', '10000000-0000-0000-0000-000000000001', NULL, 28, 'FAQ emdia-regimes',
     'Como funcionam os filtros por regime tributário nas obrigações? regime simples presumido real mei aplica filtro',
     'Ao configurar um modelo de tarefa, você marca se aquela obrigação se aplica a Simples Nacional, Lucro Presumido, Lucro Real e/ou MEI. Quando você gera o mês, o sistema cria a tarefa automaticamente apenas para as empresas cujo regime bate com o modelo.'),
    ('20000000-0000-0000-0000-000000000029', '10000000-0000-0000-0000-000000000001', NULL, 29, 'FAQ emdia-exige-funcionario',
     'Para que serve a marcação Exige funcionário? exige funcionario empregados folha dp dctfweb fgts',
     'Quando você ativa "Exige funcionário" em obrigações trabalhistas ou previdenciárias (como FGTS Digital ou DCTFWeb com folha), o Em Dia só cria a tarefa para empresas que tenham empregados registrados, poupando a equipe de fechar guias para empresas sem movimento de folha.'),
    ('20000000-0000-0000-0000-000000000030', '10000000-0000-0000-0000-000000000001', NULL, 30, 'FAQ emdia-status',
     'Como funcionam os status e os prazos no prazo, atrasada, aguardando cliente? status no prazo atrasada aguardando cliente concluida a fazer prazos',
     'Cada tarefa pode ser marcada como "A Fazer", "Em Andamento", "Aguardando Cliente", "Concluída" ou "Não se Aplica". Na aba "Minhas Tarefas", o sistema organiza os itens automaticamente em "Tarefas Atrasadas" (prazo vencido e não concluída), "Para Hoje" e "Esta Semana" para ninguém perder o vencimento.'),
    ('20000000-0000-0000-0000-000000000031', '10000000-0000-0000-0000-000000000001', NULL, 31, 'FAQ conta-criar-usuario',
     'Como criar um usuário para minha equipe e liberar só alguns módulos? usuario equipe criar modulos permissao acesso restrito',
     'No menu Administração, abra "Usuários" e clique em "+ Novo Usuário". Informe nome, e-mail e escolha o perfil "Usuário comum". Em seguida, marque apenas as caixas dos módulos que aquela pessoa deve acessar (NotaSync, Reforma, DANFSe, XML para Excel ou Em Dia). O sistema gera uma senha provisória para o primeiro login.'),
    ('20000000-0000-0000-0000-000000000032', '10000000-0000-0000-0000-000000000001', NULL, 32, 'FAQ conta-esqueci-senha',
     'Esqueci minha senha ou preciso redefinir a senha de alguém da equipe. Como faço? esqueci senha redefinir provisoria trocar login cadeado',
     'Se você já está logado e quer trocar a própria senha, clique no ícone de cadeado no canto inferior esquerdo do menu lateral. Se esqueceu a senha ou precisa ajudar alguém da equipe, um administrador do escritório deve abrir a tela "Usuários" e clicar em gerar uma nova senha provisória (que será trocada no próximo acesso). Caso o administrador tenha perdido o acesso, chame o suporte.'),
    ('20000000-0000-0000-0000-000000000033', '10000000-0000-0000-0000-000000000001', NULL, 33, 'FAQ lgpd-exportar-dados',
     'Como exportar todos os dados do meu escritório LGPD? exportar lgpd portabilidade dados zip privacidade backup',
     'Na tela "Usuários" (seção de Privacidade e LGPD), clique no botão para exportar os dados do escritório. O sistema gera um arquivo ZIP contendo os registros cadastrais, empresas, usuários e logs do seu escritório conforme a LGPD.'),
    ('20000000-0000-0000-0000-000000000034', '10000000-0000-0000-0000-000000000001', NULL, 34, 'FAQ lgpd-excluir-conta',
     'Como excluir a conta do escritório definitivamente? excluir apagar esquecimento encerrar conta lgpd deletar',
     'Na tela "Usuários", dentro da área de Privacidade e LGPD, existe a opção para exclusão definitiva do escritório. Por segurança, o sistema exige marcar a declaração de ciência e digitar o CNPJ do escritório para confirmar — essa ação apaga os dados de forma irreversível.'),
    ('20000000-0000-0000-0000-000000000035', '10000000-0000-0000-0000-000000000001', NULL, 35, 'FAQ lgpd-cancelamento',
     'O que acontece com os meus dados se eu cancelar a assinatura? cancelar assinatura suspender encerramento dados acesso',
     'Quando a conta é suspensa ou encerrada, os usuários perdem acesso ao painel e o robô interrompe novas coletas. Recomendamos baixar antes o ZIP dos XMLs no NotaSync e usar o botão de exportação de dados da LGPD na tela de Usuários para guardar toda a base em seu computador. Se solicitar o expurgo definitivo pela LGPD, todos os registros são removidos.'),
    ('20000000-0000-0000-0000-000000000036', '10000000-0000-0000-0000-000000000001', NULL, 36, 'FAQ planos-limites',
     'Quais são os limites de empresas, usuários e armazenamento por plano? plano planos limite empresas usuarios armazenamento essencial plus upgrade',
     '• Plano Essencial: até 20 empresas, 2 usuários, 5 GB de armazenamento e 100 consultas IA/mês.\n• Plano Escritório: até 60 empresas, 5 usuários, 20 GB de armazenamento e 400 consultas IA/mês.\n• Plano Escritório+: até 180 empresas, 15 usuários, 100 GB de armazenamento e 1.500 consultas IA/mês.'),
    ('20000000-0000-0000-0000-000000000037', '10000000-0000-0000-0000-000000000001', NULL, 37, 'FAQ suporte-atendimento',
     'Como falar com o suporte e qual o horário de atendimento? suporte whatsapp ajuda contato horario atendimento falar duvida',
     'Você pode chamar o suporte pelo botão "Suporte" no canto inferior direito de qualquer tela ou direto no WhatsApp configurado no sistema. O atendimento ocorre em horário comercial (segunda a sexta-feira, das 08h30 às 18h00, horário de Brasília).')
ON CONFLICT (id) DO NOTHING;

-- ==============================================================================
-- 2) Erros e Retornos SEF/SC catalogados em notasync.mjs (18 registros)
-- ==============================================================================
INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) VALUES
    ('20000000-0000-0000-0000-000000000101', '10000000-0000-0000-0000-000000000002', NULL, 1, 'cStat 8002',
     'cStat 8002 erro 8002 Contador transmissor não consta como Contabilista Vinculado no SAT da SEF/SC Pendente de vínculo',
     'Diagnóstico SEF/SC (cStat 8002): Contador transmissor não consta como Contabilista Vinculado no SAT da SEF/SC.\nAção recomendada: Acesse o portal SAT da SEF/SC e vincule o CPF/CNPJ do escritório a esta empresa.'),
    ('20000000-0000-0000-0000-000000000102', '10000000-0000-0000-0000-000000000002', NULL, 2, 'cStat 657',
     'cStat 657 erro 657 Bloqueio temporário por excesso de requisições na SEF/SC pausar buscas 3 vezes',
     'Diagnóstico SEF/SC (cStat 657): Bloqueio temporário por excesso de requisições na SEF/SC.\nAção recomendada: Pausar as buscas desta empresa e aguardar liberação da SEF (não repetir mais de 3 vezes).'),
    ('20000000-0000-0000-0000-000000000103', '10000000-0000-0000-0000-000000000002', NULL, 3, 'cStat 110',
     'cStat 110 erro 110 Uso indevido do web service consultas repetidas sem intervalo aguardar 1 hora',
     'Diagnóstico SEF/SC (cStat 110): Uso indevido do web service (consultas repetidas sem intervalo).\nAção recomendada: Aguardar 1 hora obrigatória antes de realizar nova requisição para este CNPJ.'),
    ('20000000-0000-0000-0000-000000000104', '10000000-0000-0000-0000-000000000002', NULL, 4, 'cStat 108',
     'cStat 108 SEF/SC temporariamente fora do ar ou em manutenção',
     'Diagnóstico SEF/SC (cStat 108): SEF/SC temporariamente fora do ar ou em manutenção.\nAção recomendada: Aguardar alguns minutos e o agente tentará automaticamente.'),
    ('20000000-0000-0000-0000-000000000105', '10000000-0000-0000-0000-000000000002', NULL, 5, 'cStat 109',
     'cStat 109 Serviço da SEF/SC paralisado momentaneamente',
     'Diagnóstico SEF/SC (cStat 109): Serviço da SEF/SC paralisado momentaneamente.\nAção recomendada: O agente tentará novamente na próxima janela programada.'),
    ('20000000-0000-0000-0000-000000000106', '10000000-0000-0000-0000-000000000002', NULL, 6, 'cStat 117',
     'cStat 117 Fim do lote de notas para este CNPJ nenhum documento novo 12 horas',
     'Retorno SEF/SC (cStat 117): Fim do lote de notas para este CNPJ (nenhum documento novo).\nAção recomendada: Empresa sincronizada. Próxima busca agendada para daqui a 12 horas.'),
    ('20000000-0000-0000-0000-000000000107', '10000000-0000-0000-0000-000000000002', NULL, 7, 'cStat 118',
     'cStat 118 Lote de documentos localizado com sucesso na SEF/SC',
     'Retorno SEF/SC (cStat 118): Lote de documentos localizado com sucesso na SEF/SC.\nAção recomendada: Processando os documentos fiscais recebidos (com 50 documentos, busca o próximo lote imediatamente; com menos de 50, aguarda 12h).'),
    ('20000000-0000-0000-0000-000000000108', '10000000-0000-0000-0000-000000000002', NULL, 8, 'cStat 252',
     'cStat 252 Ambiente informado não homologado tpAmb diferente de 1 produção',
     'Diagnóstico SEF/SC (cStat 252): Ambiente informado não homologado (tpAmb diferente de 1).\nAção recomendada: Verificar a configuração do agente (o web service da SEF/SC opera somente em produção).'),
    ('20000000-0000-0000-0000-000000000109', '10000000-0000-0000-0000-000000000002', NULL, 9, 'cStat 280',
     'cStat 280 Certificado Digital do transmissor inválido pfx ICP-Brasil',
     'Diagnóstico SEF/SC (cStat 280): Certificado Digital do transmissor inválido.\nAção recomendada: Conferir se o arquivo .pfx do contador é um e-CPF ou e-CNPJ ICP-Brasil válido.'),
    ('20000000-0000-0000-0000-000000000110', '10000000-0000-0000-0000-000000000002', NULL, 10, 'cStat 281',
     'cStat 281 Certificado Digital do transmissor vencido validade certificado A1',
     'Diagnóstico SEF/SC (cStat 281): Certificado Digital do transmissor vencido.\nAção recomendada: Renovar o certificado digital A1 do escritório de contabilidade e atualizar no Cofre do NotaSync.'),
    ('20000000-0000-0000-0000-000000000111', '10000000-0000-0000-0000-000000000002', NULL, 11, 'cStat 284',
     'cStat 284 Certificado Digital revogado pelo emissor',
     'Diagnóstico SEF/SC (cStat 284): Certificado Digital revogado pelo emissor.\nAção recomendada: Emitir um novo certificado digital válido junto à autoridade certificadora.'),
    ('20000000-0000-0000-0000-000000000112', '10000000-0000-0000-0000-000000000002', NULL, 12, 'cStat 486',
     'cStat 486 CNPJ do emitente consultado inválido',
     'Diagnóstico SEF/SC (cStat 486): CNPJ do emitente consultado inválido.\nAção recomendada: Conferir o número de inscrição no Cadastro de Empresas.'),
    ('20000000-0000-0000-0000-000000000113', '10000000-0000-0000-0000-000000000002', NULL, 13, 'cStat 589',
     'cStat 589 Período consultado fora do limite permitido mês atual e 2 anteriores',
     'Diagnóstico SEF/SC (cStat 589): Período consultado fora do limite permitido (apenas mês atual e 2 anteriores).\nAção recomendada: Ajustar o filtro de busca para o período regulamentar da SEF/SC.'),
    ('20000000-0000-0000-0000-000000000114', '10000000-0000-0000-0000-000000000002', NULL, 14, 'cStat 8001',
     'cStat 8001 Chave de acesso não pertence ao contabilista transmissor',
     'Diagnóstico SEF/SC (cStat 8001): Chave de acesso não pertence ao contabilista transmissor.\nAção recomendada: Verificar se a chave de acesso consultada pertence aos clientes da carteira.'),
    ('20000000-0000-0000-0000-000000000115', '10000000-0000-0000-0000-000000000002', NULL, 15, 'cStat 8004',
     'cStat 8004 NSU solicitado não pertence à faixa do contabilista',
     'Diagnóstico SEF/SC (cStat 8004): NSU solicitado não pertence à faixa do contabilista.\nAção recomendada: O agente reiniciará a busca a partir do último NSU confirmado.'),
    ('20000000-0000-0000-0000-000000000116', '10000000-0000-0000-0000-000000000002', NULL, 16, 'cStat 214-250',
     'cStat 214 a 250 Erro de schema no envelope XML da requisição',
     'Diagnóstico SEF/SC (faixa 214 a 250): Erro de schema no envelope XML da requisição.\nAção recomendada: Atualizar o agente NotaSync para a versão compatível com a SEF/SC.'),
    ('20000000-0000-0000-0000-000000000117', '10000000-0000-0000-0000-000000000002', NULL, 17, 'cStat 282-286',
     'cStat 282 a 286 Cadeia de certificação inválida ou certificado não reconhecido ICP-Brasil V5 V10',
     'Diagnóstico SEF/SC (faixa 282 a 286): Cadeia de certificação inválida ou certificado não reconhecido.\nAção recomendada: Instalar a cadeia V5/V10 da ICP-Brasil no computador do agente.'),
    ('20000000-0000-0000-0000-000000000118', '10000000-0000-0000-0000-000000000002', NULL, 18, 'cStat 9999',
     'cStat 9999 Erro não catalogado nos servidores da SEF/SC',
     'Diagnóstico SEF/SC (cStat 9999): Erro não catalogado nos servidores da SEF/SC.\nAção recomendada: Aguardar retorno da estabilidade do web service da Fazenda.')
ON CONFLICT (id) DO NOTHING;

-- ==============================================================================
-- 3) Manuais Rápidos dos 5 Módulos Existentes
-- ==============================================================================
INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) VALUES
    ('20000000-0000-0000-0000-000000000201', '10000000-0000-0000-0000-000000000003', NULL, 1, 'Manual · NotaSync (NFC-e / DF-e)',
     'Manual rápido NotaSync busca automatizada NFC-e NF-e CT-e SEF/SC certificado A1 cofre AES-256-GCM empresas CSV ZIP do mês',
     'Manual Rápido — NotaSync: 1) Suba o certificado digital A1 (.pfx/.p12) do contador no Cofre Seguro; 2) Importe os CNPJs em Empresas Monitoradas (CSV ou manual); 3) Acompanhe as execuções automáticas na SEF/SC e clique em "Baixar ZIP do Mês" para exportar os XMLs.'),
    ('20000000-0000-0000-0000-000000000202', '10000000-0000-0000-0000-000000000003', NULL, 2, 'Manual · Auditor IBS/CBS & RTC',
     'Manual rápido Auditor IBS/CBS Reforma Tributária conferir XML lote NCM CST cClassTrib Calculadora RTC Receita Federal parecer técnico',
     'Manual Rápido — Auditor IBS/CBS: 1) Selecione notas sincronizadas no NotaSync ou envie XML/ZIP na aba de upload; 2) Confira os resultados lado a lado (Destacado × Calculadora RTC da Receita Federal); 3) Consulte a aba Consulta Reforma por NCM/CST/cClassTrib ou copie o Parecer Técnico para o cliente.'),
    ('20000000-0000-0000-0000-000000000203', '10000000-0000-0000-0000-000000000003', NULL, 3, 'Manual · DANFSe (NFS-e WASM)',
     'Manual rápido DANFSe NFS-e padrão nacional PDF navegador XML impressão',
     'Manual Rápido — DANFSe: Abra o módulo DANFSe no menu Fiscal e selecione o XML da NFS-e no padrão nacional para gerar e visualizar o PDF diretamente no navegador, sem necessidade de instalação externa.'),
    ('20000000-0000-0000-0000-000000000204', '10000000-0000-0000-0000-000000000003', NULL, 4, 'Manual · XML para Excel',
     'Manual rápido XML para Excel converter lote NF-e NFC-e NFS-e planilha xlsx itens impostos',
     'Manual Rápido — XML para Excel: Arraste um ou múltiplos arquivos XML (NF-e, NFC-e ou NFS-e) para converter em planilha Excel (.xlsx) organizada com abas de resumo das notas e detalhamento item a item de produtos e impostos.'),
    ('20000000-0000-0000-0000-000000000205', '10000000-0000-0000-0000-000000000003', NULL, 5, 'Manual · Em Dia (Obrigações)',
     'Manual rápido Em Dia obrigações diárias mensais Modelos de Tarefa Gerar Mês Minhas Tarefas atrasadas regimes',
     'Manual Rápido — Em Dia: 1) Cadastre as obrigações recorrentes em "Modelos de Tarefa" definindo setor, dia de vencimento, regimes e "Exige funcionário"; 2) Clique em "Gerar Mês" para criar o checklist sem duplicidade; 3) Acompanhe os prazos em "Minhas Tarefas" e "Painel do Mês".')
ON CONFLICT (id) DO NOTHING;

-- ==============================================================================
-- 4) LC 214/2025 — Somente trechos e referências verificados no projeto
-- ==============================================================================
INSERT INTO conhecimento_trecho (id, documento_id, escritorio_id, ordem, referencia, conteudo, resposta_pronta) VALUES
    ('20000000-0000-0000-0000-000000000301', '10000000-0000-0000-0000-000000000004', NULL, 1, 'LC 214/2025, Art. 343',
     'LC 214/2025 Art. 343 alíquotas de referência transição 2026 teste CBS 0,90% IBS UF 0,10%',
     'Conforme referenciado no motor fiscal do sistema (LC 214/2025, Art. 343), no ano de 2026 aplicam-se as alíquotas de teste da transição (CBS 0,90% e IBS UF 0,10%, com IBS Municipal 0,00%). Os cálculos oficiais da operação devem sempre ser validados pela Calculadora RTC da Receita Federal.'),
    ('20000000-0000-0000-0000-000000000302', '10000000-0000-0000-0000-000000000004', NULL, 2, 'LC 214/2025, Regra Geral · cClassTrib 000001 (CST 000)',
     'CST 000 cClassTrib 000001 Situações tributadas integralmente pelo IBS e CBS',
     'Enquadramento cClassTrib 000001 (CST 000): Situações tributadas integralmente pelo IBS e CBS sem redução de alíquota (LC 214/2025, Regra Geral). Use a Calculadora RTC para apuração oficial.'),
    ('20000000-0000-0000-0000-000000000303', '10000000-0000-0000-0000-000000000004', NULL, 3, 'LC 214/2025, Anexo I · cClassTrib 200003 (CST 200)',
     'CST 200 cClassTrib 200003 Cesta básica nacional de alimentos alíquota zero redução 100%',
     'Enquadramento cClassTrib 200003 (CST 200): Cesta básica nacional de alimentos, sujeita à alíquota zero (redução de 100% de IBS e CBS conforme LC 214/2025, Anexo I). Consulte o NCM específico na aba Consulta Reforma.'),
    ('20000000-0000-0000-0000-000000000304', '10000000-0000-0000-0000-000000000004', NULL, 4, 'LC 214/2025, Anexo XV · cClassTrib 200014 (CST 200)',
     'CST 200 cClassTrib 200014 Produtos hortícolas frutas e ovos alíquota zero redução 100%',
     'Enquadramento cClassTrib 200014 (CST 200): Produtos hortícolas, frutas e ovos, sujeitos à alíquota zero (redução de 100% conforme LC 214/2025, Anexo XV).'),
    ('20000000-0000-0000-0000-000000000305', '10000000-0000-0000-0000-000000000004', NULL, 5, 'LC 214/2025, Anexo II · cClassTrib 200028 (CST 200)',
     'CST 200 cClassTrib 200028 Serviços de educação redução 60%',
     'Enquadramento cClassTrib 200028 (CST 200): Serviços de educação, com redução de 60% de IBS e CBS conforme LC 214/2025, Anexo II.'),
    ('20000000-0000-0000-0000-000000000306', '10000000-0000-0000-0000-000000000004', NULL, 6, 'LC 214/2025, Anexo III · cClassTrib 200029 (CST 200)',
     'CST 200 cClassTrib 200029 Serviços de saúde humana redução 60%',
     'Enquadramento cClassTrib 200029 (CST 200): Serviços de saúde humana, com redução de 60% de IBS e CBS conforme LC 214/2025, Anexo III.'),
    ('20000000-0000-0000-0000-000000000307', '10000000-0000-0000-0000-000000000004', NULL, 7, 'LC 214/2025, Art. 133 · cClassTrib 200032 (CST 200)',
     'CST 200 cClassTrib 200032 Medicamentos destinados ao consumo humano redução 60% Art. 133 NCM 3003 3004',
     'Enquadramento cClassTrib 200032 (CST 200): Medicamentos destinados ao consumo humano, com redução de 60% conforme LC 214/2025, Art. 133 (conferir lista NCM aplicável na tabela do Auditor).'),
    ('20000000-0000-0000-0000-000000000308', '10000000-0000-0000-0000-000000000004', NULL, 8, 'LC 214/2025, Anexo VII · cClassTrib 200034 (CST 200)',
     'CST 200 cClassTrib 200034 Alimentos para consumo humano redução 60% Anexo VII',
     'Enquadramento cClassTrib 200034 (CST 200): Alimentos destinados ao consumo humano fora da Cesta Básica Nacional, com redução de 60% conforme LC 214/2025, Anexo VII.'),
    ('20000000-0000-0000-0000-000000000309', '10000000-0000-0000-0000-000000000004', NULL, 9, 'LC 214/2025, Anexo VIII · cClassTrib 200035 (CST 200)',
     'CST 200 cClassTrib 200035 Produtos de higiene pessoal e limpeza redução 60% Anexo VIII',
     'Enquadramento cClassTrib 200035 (CST 200): Produtos de higiene pessoal e limpeza, com redução de 60% conforme LC 214/2025, Anexo VIII.'),
    ('20000000-0000-0000-0000-000000000310', '10000000-0000-0000-0000-000000000004', NULL, 10, 'LC 214/2025, Anexo IX · cClassTrib 200038 e 515001 (CST 200 / 515)',
     'CST 200 CST 515 cClassTrib 200038 515001 Insumos agropecuários e aquícolas redução 60% diferimento Anexo IX',
     'Enquadramento cClassTrib 200038 (CST 200) e 515001 (CST 515 com diferimento): Insumos agropecuários e aquícolas, sujeitos à redução de 60% conforme LC 214/2025, Anexo IX.')
ON CONFLICT (id) DO NOTHING;
