-- Orçamento é um limite mensal recorrente por categoria de despesa:
-- vale para todo mês (ex.: "Alimentação até R$ 800/mês"), sem uma
-- linha por mês. É uma decisão de simplicidade: o gasto do mês
-- corrente é calculado na leitura, somando as transações, então não
-- precisamos guardar histórico de limites. Se um dia for preciso
-- limite diferente por mês, aí sim nasce uma tabela por período.
CREATE TABLE budgets (
    id            BIGSERIAL PRIMARY KEY,
    user_id       BIGINT         NOT NULL REFERENCES users(id),
    category_id   BIGINT         NOT NULL REFERENCES categories(id),
    monthly_limit NUMERIC(15, 2) NOT NULL CHECK (monthly_limit > 0),
    created_at    TIMESTAMP      NOT NULL DEFAULT NOW(),
    -- Um orçamento por categoria para cada usuário. A aplicação
    -- valida antes e devolve mensagem clara; a constraint é a
    -- última linha de defesa contra duplicidade.
    UNIQUE (user_id, category_id)
);

CREATE INDEX idx_budgets_user_id     ON budgets(user_id);
CREATE INDEX idx_budgets_category_id ON budgets(category_id);
