-- Transferência é dinheiro mudando de conta, não receita nem despesa:
-- por isso ela tem tabela própria em vez de virar duas transações.
-- Assim os relatórios (que somam transactions) não são afetados, e
-- só o saldo de cada conta considera a entrada/saída da transferência.
CREATE TABLE transfers (
    id              BIGSERIAL PRIMARY KEY,
    user_id         BIGINT         NOT NULL REFERENCES users(id),
    from_account_id BIGINT         NOT NULL REFERENCES accounts(id),
    to_account_id   BIGINT         NOT NULL REFERENCES accounts(id),
    amount          NUMERIC(15, 2) NOT NULL CHECK (amount > 0),
    description     VARCHAR(255),
    date            DATE           NOT NULL,
    created_at      TIMESTAMP      NOT NULL DEFAULT NOW(),
    -- Última linha de defesa: mesmo que a aplicação falhe, o banco
    -- nunca aceita transferência de uma conta para ela mesma.
    CHECK (from_account_id <> to_account_id)
);

CREATE INDEX idx_transfers_user_id         ON transfers(user_id);
CREATE INDEX idx_transfers_from_account_id ON transfers(from_account_id);
CREATE INDEX idx_transfers_to_account_id   ON transfers(to_account_id);
CREATE INDEX idx_transfers_date            ON transfers(date);
