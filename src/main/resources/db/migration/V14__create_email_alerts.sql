-- Alertas por e-mail: preferências do usuário e controle de envios.
--
-- Preferências: uma linha por usuário, criada só quando ele mexe nas
-- configurações. Sem linha, vale o padrão desligado (opt-in): ninguém
-- recebe alerta que não pediu. As colunas de recorrentes e resumo
-- mensal já nascem aqui para as próximas fatias não precisarem de
-- outra migration só para isso; nesta fatia só o alerta de orçamento
-- é usado.
--
-- Controle de envios: cada alerta enviado vira uma linha com uma
-- chave de deduplicação (dedup_key) que identifica o alerta de forma
-- única para aquele usuário — por exemplo, orçamento da categoria 7
-- em 2026-12 na faixa de 80%. A UNIQUE(user_id, dedup_key) é a trava
-- que impede o mesmo alerta de sair duas vezes, mesmo se dois
-- caminhos dispararem a checagem ao mesmo tempo ou se o gasto cair
-- abaixo da faixa e cruzar de novo no mesmo mês.

CREATE TABLE alert_preferences (
    user_id                  BIGINT  PRIMARY KEY REFERENCES users(id),
    budget_alerts_enabled    BOOLEAN NOT NULL DEFAULT FALSE,
    recurring_alerts_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    monthly_summary_enabled  BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at               TIMESTAMP NOT NULL DEFAULT NOW()
);

CREATE TABLE email_alert_sends (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users(id),
    alert_type  VARCHAR(40)  NOT NULL,
    dedup_key   VARCHAR(160) NOT NULL,
    sent_at     TIMESTAMP    NOT NULL DEFAULT NOW(),
    UNIQUE (user_id, dedup_key)
);

CREATE INDEX idx_email_alert_sends_user_id ON email_alert_sends(user_id);
