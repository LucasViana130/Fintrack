-- Transações recorrentes: salário, aluguel, assinaturas.
--
-- A regra fica em recurring_transactions; cada ocorrência mensal
-- gerada é uma transação comum em transactions, ligada à regra por
-- recurring_id e ao mês que ela representa por reference_month
-- (formato yyyy-MM).
--
-- A geração é preguiçosa e idempotente (ver RecurringTransactionService):
-- a instância gratuita onde a API roda hiberna sem uso, então um
-- agendador (@Scheduled) não é confiável. Em vez disso, as
-- ocorrências vencidas são geradas quando o usuário lista transações
-- ou recorrentes. A UNIQUE(recurring_id, reference_month) é a rede
-- de segurança contra duplicidade: no Postgres, NULL não conflita
-- com NULL, então transações manuais (recurring_id NULL) não são
-- afetadas pela restrição.

CREATE TABLE recurring_transactions (
    id           BIGSERIAL PRIMARY KEY,
    user_id      BIGINT         NOT NULL REFERENCES users(id),
    account_id   BIGINT         NOT NULL REFERENCES accounts(id),
    category_id  BIGINT         NOT NULL REFERENCES categories(id),
    type         VARCHAR(10)    NOT NULL,
    amount       NUMERIC(15, 2) NOT NULL CHECK (amount > 0),
    description  VARCHAR(255),
    day_of_month INT            NOT NULL CHECK (day_of_month BETWEEN 1 AND 31),
    active       BOOLEAN        NOT NULL DEFAULT TRUE,
    -- Primeiro mês (yyyy-MM) a partir do qual a regra gera ocorrências.
    start_month  VARCHAR(7)     NOT NULL,
    created_at   TIMESTAMP      NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_recurring_user_id ON recurring_transactions(user_id);

-- ON DELETE SET NULL: excluir a regra NÃO apaga o histórico já
-- gerado; as transações antigas só perdem o vínculo com a regra.
ALTER TABLE transactions
    ADD COLUMN recurring_id    BIGINT REFERENCES recurring_transactions(id) ON DELETE SET NULL,
    ADD COLUMN reference_month VARCHAR(7);

ALTER TABLE transactions
    ADD CONSTRAINT uq_transactions_recurring_month
        UNIQUE (recurring_id, reference_month);

CREATE INDEX idx_transactions_recurring_id ON transactions(recurring_id);
