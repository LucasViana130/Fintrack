-- Compartilhamento de conta (Fase 5, fatia 2): o modelo de dados.
--
-- Duas tabelas separadas de propósito:
-- - account_shares é o fato vigente: "esta pessoa tem acesso a esta
--   conta, neste papel". É a tabela que toda consulta de autorização
--   lê, então ela fica enxuta. O dono NÃO vira linha aqui: dono é o
--   accounts.user_id, e papel de dono é implícito. Revogar apaga a
--   linha — o histórico de quem teve acesso não é requisito, e a
--   autoria dos lançamentos (created_by, V15) preserva o rastro que
--   importa.
-- - account_share_invites é um convite com validade: token de uso
--   único (só o SHA-256 no banco, como refresh token na V11 e
--   recuperação de senha na V13), prazo e marcas de aceite/revogação.
--   Misturar convite e acesso vigente numa tabela com status
--   complicaria justamente a consulta quente, a de autorização.
--
-- Sem ON DELETE CASCADE, seguindo o padrão do projeto: conta e
-- usuário não têm hard delete (conta é desativada, não apagada).
-- Os endpoints de convite chegam numa fatia posterior; nesta, as
-- tabelas nascem e a leitura compartilhada passa a respeitá-las.

CREATE TABLE account_shares (
    id         BIGSERIAL   PRIMARY KEY,
    account_id BIGINT      NOT NULL REFERENCES accounts(id),
    user_id    BIGINT      NOT NULL REFERENCES users(id),
    -- Só VIEWER/EDITOR: OWNER nunca é gravado, é o accounts.user_id.
    role       VARCHAR(10) NOT NULL CHECK (role IN ('VIEWER', 'EDITOR')),
    created_at TIMESTAMP   NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP   NOT NULL DEFAULT NOW(),
    -- Uma pessoa, um papel por conta: trocar de papel atualiza a
    -- linha, não cria outra.
    UNIQUE (account_id, user_id)
);

CREATE TABLE account_share_invites (
    id            BIGSERIAL    PRIMARY KEY,
    account_id    BIGINT       NOT NULL REFERENCES accounts(id),
    -- Normalizado na escrita (trim + minúsculas), como o e-mail de
    -- cadastro passou a ser na fatia 1: é o que torna "convidar por
    -- e-mail" sem ambiguidade de caixa.
    invited_email VARCHAR(255) NOT NULL,
    role          VARCHAR(10)  NOT NULL CHECK (role IN ('VIEWER', 'EDITOR')),
    -- Só o hash do token; o valor em claro só existe no e-mail.
    token_hash    VARCHAR(64)  NOT NULL UNIQUE,
    expires_at    TIMESTAMP    NOT NULL,
    accepted_at   TIMESTAMP,
    revoked_at    TIMESTAMP,
    invited_by    BIGINT       NOT NULL REFERENCES users(id),
    created_at    TIMESTAMP    NOT NULL DEFAULT NOW()
);

-- Um convite pendente por conta+e-mail. O índice parcial só enxerga
-- linhas pendentes (sem aceite nem revogação): convites antigos
-- ficam como histórico sem bloquear um convite novo para o mesmo
-- e-mail. Reenviar gera token novo e invalida o anterior, o mesmo
-- princípio da recuperação de senha.
CREATE UNIQUE INDEX uq_invite_pending
    ON account_share_invites (account_id, invited_email)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;

-- A pergunta do dia a dia é "a quais contas esta pessoa tem acesso?"
-- (listagem e visibilidade), que entra pelo user_id. O caminho
-- inverso, por conta, já é coberto pelo UNIQUE (account_id, user_id).
CREATE INDEX idx_account_shares_user_id ON account_shares(user_id);

-- Para listar os convites pendentes do e-mail de quem acabou de
-- logar, sem depender de a pessoa ter guardado o link do e-mail.
CREATE INDEX idx_invites_email ON account_share_invites(invited_email);
