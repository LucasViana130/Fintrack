-- Parcelamento: compra em Nx no cartão (ou receita parcelada).
--
-- Não há tabela nova de propósito: cada parcela é uma transação
-- comum em transactions, com a própria data e o próprio valor. As
-- três colunas abaixo só dizem a que compra parcelada ela pertence
-- (installment_group_id, um UUID gerado na criação), qual é o número
-- dela (installment_number, começando em 1) e quantas são no total
-- (installment_total). Transação comum tem as três nulas.
--
-- Como cada parcela é uma transação normal, ela entra nos relatórios
-- no mês da própria data e já conta no saldo da conta desde a
-- criação, inclusive as futuras. É o comportamento de limite de
-- cartão: parcelou, o valor total já compromete o limite, mesmo que
-- as faturas vençam nos próximos meses.

ALTER TABLE transactions
    ADD COLUMN installment_group_id VARCHAR(36),
    ADD COLUMN installment_number   INT,
    ADD COLUMN installment_total    INT;

-- A exclusão do parcelamento inteiro busca pelo grupo; sem índice
-- seria varredura completa da tabela a cada exclusão.
CREATE INDEX idx_transactions_installment_group_id
    ON transactions(installment_group_id);
