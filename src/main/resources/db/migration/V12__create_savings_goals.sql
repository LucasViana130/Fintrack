-- Meta de economia é um objetivo com valor alvo e quanto já foi
-- guardado para ele (ex.: "Entrada da casa: R$ 80.000, já tenho
-- R$ 60.000"). O valor guardado fica na própria meta, e não sai das
-- contas/transações: guardar para uma meta é uma decisão de destino
-- do dinheiro, não uma movimentação nova. Assim, aportar não altera
-- saldo de conta nem entra nos relatórios de receita/despesa.
CREATE TABLE savings_goals (
    id             BIGSERIAL PRIMARY KEY,
    user_id        BIGINT         NOT NULL REFERENCES users(id),
    name           VARCHAR(100)   NOT NULL,
    target_amount  NUMERIC(19, 2) NOT NULL CHECK (target_amount > 0),
    current_amount NUMERIC(19, 2) NOT NULL DEFAULT 0 CHECK (current_amount >= 0),
    -- Data alvo é opcional: meta sem prazo só acompanha o progresso.
    -- Data no passado é permitida; a aplicação trata como vencida e
    -- sugere guardar todo o restante de uma vez.
    target_date    DATE,
    created_at     TIMESTAMP      NOT NULL DEFAULT NOW(),
    updated_at     TIMESTAMP      NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_savings_goals_user_id ON savings_goals(user_id);
