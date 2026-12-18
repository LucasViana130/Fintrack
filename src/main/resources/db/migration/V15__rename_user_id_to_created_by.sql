-- Compartilhamento de conta (Fase 5, fatia 1): nestas três tabelas
-- o user_id sempre significou "quem lançou", não "de quem é a
-- conta". Renomear para created_by deixa a autoria explícita antes
-- de a visibilidade passar a ser por acesso à conta; nenhuma
-- consulta muda de comportamento nesta fatia.
ALTER TABLE transactions RENAME COLUMN user_id TO created_by;
ALTER TABLE transfers RENAME COLUMN user_id TO created_by;
ALTER TABLE recurring_transactions RENAME COLUMN user_id TO created_by;

-- Índices acompanham o nome novo para ninguém procurar o antigo.
ALTER INDEX idx_transactions_user_id RENAME TO idx_transactions_created_by;
ALTER INDEX idx_transactions_user_date RENAME TO idx_transactions_created_by_date;
ALTER INDEX idx_transfers_user_id RENAME TO idx_transfers_created_by;
ALTER INDEX idx_recurring_user_id RENAME TO idx_recurring_created_by;
