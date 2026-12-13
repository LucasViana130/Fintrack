-- Refresh tokens com rotação.
--
-- O token de acesso (JWT) passou a ser curto (15 minutos). Quem mantém
-- a pessoa logada por mais tempo é o refresh token: um valor opaco e
-- aleatório que o frontend apresenta para ganhar um par novo de
-- tokens sem pedir a senha de novo.
--
-- Decisões importantes desta tabela:
-- - Guardamos só o SHA-256 (hex) do refresh token, nunca o valor em
--   si. Se o banco vazar, o que vaza não serve para renovar sessão
--   nenhuma — é o mesmo princípio de guardar hash de senha.
-- - family_id agrupa todos os tokens gerados a partir de um mesmo
--   login. A cada renovação, o token apresentado é revogado e um novo
--   nasce na mesma família (rotação). Se um token já revogado for
--   apresentado de novo, isso é sinal de roubo/cópia: a família
--   inteira é revogada e todo mundo daquela sessão precisa logar de
--   novo.
-- - revoked_at marca revogação (rotação, logout, troca de senha ou
--   detecção de reuso). A linha fica no banco de propósito: é ela que
--   permite reconhecer o reuso de um token antigo. Tokens expirados
--   ou revogados há muito tempo podem ser apagados numa limpeza
--   futura; sem job agendado (a instância gratuita hiberna), eles
--   simplesmente ficam, ocupando pouco espaço.

CREATE TABLE refresh_tokens (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    token_hash  VARCHAR(64)  NOT NULL UNIQUE,
    family_id   VARCHAR(36)  NOT NULL,
    expires_at  TIMESTAMP    NOT NULL,
    revoked_at  TIMESTAMP,
    created_at  TIMESTAMP    NOT NULL DEFAULT NOW()
);

-- A busca do dia a dia é pelo hash do token apresentado; o UNIQUE já
-- cria índice para ela. Os outros dois servem para revogar a família
-- inteira e para revogar todas as sessões de um usuário (troca de
-- senha) sem varrer a tabela.
CREATE INDEX idx_refresh_tokens_user_id   ON refresh_tokens(user_id);
CREATE INDEX idx_refresh_tokens_family_id ON refresh_tokens(family_id);
