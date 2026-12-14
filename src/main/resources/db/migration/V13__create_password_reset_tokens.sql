-- Tokens de recuperação de senha ("esqueci minha senha").
--
-- Como o fluxo funciona: a pessoa informa o e-mail, a API gera um
-- token opaco e aleatório e manda um link com ele para a caixa de
-- entrada. Quem abre o link prova que tem acesso ao e-mail e pode
-- definir uma senha nova. O token é de uso único e vale por 1 hora.
--
-- Decisões importantes desta tabela:
-- - Guardamos só o SHA-256 (hex) do token, nunca o valor em si — o
--   mesmo princípio dos refresh tokens (V11). Se o banco vazar, o que
--   vaza não serve para redefinir a senha de ninguém; o valor em
--   claro só existe no e-mail enviado.
-- - used_at marca tanto o uso quanto a invalidação: pedir um link
--   novo invalida os anteriores ainda não usados (eles ganham
--   used_at preenchido), então só o link mais recente funciona.
-- - As linhas antigas ficam no banco, como as de refresh token: o
--   volume é de poucas linhas por pedido e elas servem de registro.
--   Sem job agendado (a instância gratuita hiberna), uma limpeza
--   futura apagaria as expiradas há meses.

CREATE TABLE password_reset_tokens (
    id         BIGSERIAL PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users(id),
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    expires_at TIMESTAMP   NOT NULL,
    used_at    TIMESTAMP,
    created_at TIMESTAMP   NOT NULL DEFAULT NOW()
);

-- A busca do dia a dia é pelo hash do token apresentado; o UNIQUE já
-- cria índice para ela. Este serve para invalidar os tokens de um
-- usuário e contar os pedidos recentes dele (limite por e-mail).
CREATE INDEX idx_password_reset_tokens_user_id ON password_reset_tokens(user_id);
