# ADR 0001 — Geração preguiçosa de transações recorrentes

- **Status:** Aceito
- **Data:** dezembro de 2026

## Contexto

Transações recorrentes (salário, aluguel, assinaturas) são regras mensais que precisam virar transações de verdade quando vencem. O desenho óbvio é um agendador: um job diário (`@Scheduled`) que acorda, procura ocorrências vencidas e gera as transações.

O problema é onde a API roda. Em produção ela fica na instância gratuita do Render, que **hiberna após um período sem uso** e só acorda com uma requisição. Um job agendado simplesmente não dispararia enquanto o serviço dorme — e, num sistema de uso pessoal, ele dorme a maior parte do tempo. O salário do dia 5 só apareceria quando algum acesso acordasse a instância por outro motivo, sem garantia nenhuma de quando.

Havia ainda um requisito de correção: gerar duas vezes a mesma ocorrência é pior do que gerar tarde. Salário duplicado corrompe saldo e relatório em silêncio.

## Decisão

A geração é **preguiçosa** (lazy) e idempotente, sem agendador:

- Ao listar transações ou regras recorrentes — e também ao criar ou editar uma regra —, a API gera todas as ocorrências vencidas até hoje que ainda não existem (`RecurringTransactionService.generateDue`).
- O catch-up é completo: se a pessoa ficar meses sem entrar, a próxima listagem gera todos os meses atrasados de uma vez, desde o mês inicial da regra (`start_month`). Ocorrência futura nunca é gerada antecipadamente, e dia 31 em mês curto cai para o último dia do mês.
- Cada ocorrência gerada guarda o mês que representa (`reference_month`, formato `yyyy-MM`). Antes de gerar, os meses já gerados são consultados e pulados.
- A rede de segurança final é do banco: `UNIQUE(recurring_id, reference_month)` torna impossível duplicar a mesma ocorrência, mesmo se duas listagens simultâneas tentarem gerar ao mesmo tempo. Transações manuais têm `recurring_id` nulo e não são afetadas pela restrição.
- Editar a regra só afeta ocorrências futuras; o histórico já gerado não é reescrito. Excluir a regra mantém as transações (`ON DELETE SET NULL`).
- **Reativar uma regra pausada gera os meses vencidos durante a pausa.** É consequência direta do catch-up: a regra volta ativa e a geração coloca em dia tudo o que venceu desde o início, sem distinguir "estava pausada" de "ninguém entrou no sistema". Foi uma escolha consciente, não um efeito colateral descoberto depois.

## Alternativas consideradas

- **`@Scheduled` diário na própria API.** Descartado pelo contexto: com a instância hibernando, o job não roda. Funcionaria num plano pago sempre ligado, mas o projeto tem custo zero como requisito.
- **Agendador externo chamando um endpoint** (por exemplo, um workflow agendado do GitHub Actions). Viável — e foi o caminho adotado depois para os alertas por e-mail, que precisam sair mesmo sem ninguém abrir o app. Para as recorrentes, porém, ele adiciona uma peça móvel (segredo, endpoint interno, workflow) sem ganho prático: a transação gerada só é vista quando a pessoa abre o sistema, que é exatamente quando a geração preguiçosa acontece.
- **Gerar todas as ocorrências futuras na criação da regra.** Descartado: encheria a tabela de lançamentos que ainda não aconteceram, editar a regra viraria uma operação de reescrever o futuro, e pausar exigiria apagar o que foi pré-gerado.

## Consequências

Positivas:

- Funciona igual com a instância acordando uma vez por semana ou cem vezes por dia; nenhuma infraestrutura de agendamento para manter.
- O efeito prático para quem usa é o mesmo de um job diário: ao abrir o sistema, está tudo em dia.
- A idempotência é garantida em duas camadas (consulta prévia e restrição única no banco), então repetir a geração é seguro por construção.

Negativas e trade-offs:

- A listagem de transações e de recorrentes paga o custo de uma verificação (e, no catch-up, de várias inserções). Para o volume de um controle pessoal é irrelevante, mas é escrita dentro de um caminho de leitura — quem lê o código precisa saber disso.
- Nada acontece enquanto ninguém acessa: se um dia existir uma funcionalidade que dependa da ocorrência gerada sem acesso do usuário (um alerta, por exemplo), ela precisará disparar a geração por conta própria ou usar o agendador externo.
- Reativar após uma pausa longa gera todos os meses da pausa de uma vez. Quem pausou pensando "não quero esses meses" precisa excluir os lançamentos gerados ou ajustar o mês inicial da regra.
- Duas listagens simultâneas podem colidir na restrição única e uma delas falhar. O risco é desprezível para um usuário, mas existe: a trava protege o dado, não a requisição.
