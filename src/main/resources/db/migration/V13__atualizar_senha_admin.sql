-- Atualiza credencial administrativa inicial para producao (hash BCrypt 12 rounds)
UPDATE usuario
SET senha_hash = '$2a$12$35mPFc3Swd0jYiyuev.A9u4cr.cf5GqoTaFk9LLvkSqeSlKtlj0Ce',
    trocar_senha_primeiro_acesso = FALSE
WHERE LOWER(email) = 'mauriciogoulart.deoliveira37@gmail.com';
