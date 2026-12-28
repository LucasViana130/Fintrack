# Registros de decisão de arquitetura (ADRs)

Este diretório guarda as decisões de arquitetura do FinTrack: o contexto em que cada uma foi tomada, as alternativas que ficaram pelo caminho e as consequências — inclusive os trade-offs que a gente aceitou de olhos abertos.

Um ADR não é documentação de como o código funciona hoje; é o registro de **por que** ele é assim. Quando uma decisão for revista, o caminho é escrever um ADR novo que substitui o antigo, sem apagar o histórico.

| Número | Título | Status |
| --- | --- | --- |
| [0001](0001-geracao-preguicosa-de-recorrentes.md) | Geração preguiçosa de transações recorrentes | Aceito |
| [0002](0002-refresh-token-opaco-com-familia.md) | Refresh token opaco com hash, rotação e família | Aceito |
| [0003](0003-cookie-httponly-same-origin.md) | Cookie `httpOnly` same-origin para o refresh token | Aceito |
| [0004](0004-rate-limit-em-memoria.md) | Rate limit em memória nos endpoints de autenticação | Aceito |
| [0005](0005-parser-csv-proprio.md) | Parser CSV próprio na importação de extrato | Aceito |
| [0006](0006-saldo-calculado.md) | Saldo calculado a partir de transações e transferências | Aceito |
| [0007](0007-observabilidade-local.md) | Observabilidade local completa, produção fechada | Aceito |
| [0008](0008-contrato-openapi-snapshot.md) | Contrato travado pelo OpenAPI, sem Pact | Aceito |
| [0009](0009-compartilhamento-de-conta.md) | Compartilhamento de uma conta, não da vida financeira inteira | Aceito |
