-- ==============================================================================
-- Central Contábil v4 - Migration V14: Escritório Modelo e Acesso Comercial Demo
-- ==============================================================================
-- Cria um escritório vitrine isolado para demonstrações comerciais (sem acesso ao
-- painel SaaS /admin-makerpixel e sem acesso a dados de outros escritórios clientes).

INSERT INTO escritorio (
    id,
    cnpj,
    razao_social,
    contato,
    email,
    telefone,
    cidade,
    uf,
    situacao,
    teste_expira_em,
    acesso_ate,
    modulos_ativos,
    max_usuarios,
    max_empresas,
    plano_id,
    limite_armazenamento_gb,
    observacao
) VALUES (
    '00000000-0000-0000-0000-00000000d300'::uuid,
    '99000000000159',
    'Escritório Modelo — Demonstração Comercial',
    'Equipe Comercial MakerPixel',
    'vendas@makerpixel.demo',
    '48999990000',
    'Florianópolis',
    'SC',
    'ATIVO',
    NULL,
    NULL,
    ARRAY['NOTASYNC', 'REFORMA', 'DANFSE', 'XML_EXCEL', 'EM_DIA'],
    10,
    180,
    'plano-escritorio-plus',
    100,
    'Ambiente isolado para demonstrações comerciais e visitas a clientes (sem dados reais de produção).'
)
ON CONFLICT DO NOTHING;

-- Usuário comercial vinculado ao Escritório Modelo (perfil ADMIN_ESCRITORIO, BCrypt 12 rounds)
INSERT INTO usuario (
    id,
    escritorio_id,
    nome,
    email,
    senha_hash,
    perfil,
    ativo,
    trocar_senha_primeiro_acesso,
    modulos_liberados
) VALUES (
    '00000000-0000-0000-0000-00000000d301'::uuid,
    '00000000-0000-0000-0000-00000000d300'::uuid,
    'Consultor Comercial (Demo)',
    'vendas@makerpixel.demo',
    '$2a$12$VwWMdLbJyO7KPtsubSzFTORxbQrIWzik/RF9XjqMyTWX7fDtjPr5.',
    'ADMIN_ESCRITORIO',
    TRUE,
    FALSE,
    ARRAY['notasync', 'reforma', 'danfse', 'xml-excel', 'em-dia']
)
ON CONFLICT (email) DO NOTHING;
