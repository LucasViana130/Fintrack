# ADR 0006 — Saldo calculado a partir de transações e transferências

- **Status:** Aceito
- **Data:** dezembro de 2026

## Contexto

Toda conta tem um saldo, e ele é o número mais olhado do sistema. A pergunta de modelagem é onde esse número mora:

- Numa coluna `balance` na conta, atualizada a cada lançamento; ou
- Derivado, na leitura, da soma de tudo o que entrou e saiu.

A coluna é mais rápida de ler, mas cria uma segunda fonte de verdade. Cada criação, edição e exclusão de transação — e de transferência, parcelamento, importação e geração de recorrentes — precisaria ajustar o saldo na mesma transação, sem esquecer nenhum caminho. Um caminho esquecido não gera erro: gera um saldo silenciosamente errado, que é o pior defeito possível num sistema financeiro. E corrigir depois exige reconstruir o saldo a partir do histórico de qualquer forma.

Há uma segunda decisão acoplada: transferência entre contas próprias não é receita nem despesa. Se ela fosse modelada como um par de transações comuns, poluiria relatórios, orçamentos e alertas — mover dinheiro da corrente para a poupança não é gastar nem ganhar.

## Decisão

**Não existe coluna de saldo.** O saldo é calculado na leitura, numa consulta agregada:

```
saldo = receitas − despesas
      + transferências recebidas
      − transferências enviadas
```

- A consulta usa subconsultas correlacionadas e resolve uma conta ou a listagem inteira numa ida ao banco só, sem N+1. Conta sem lançamento aparece com zero, não some do resultado.
- **Transferências vivem em tabela própria** (`transfers`), fora de `transactions`: contam no saldo das duas contas e em nada mais — não entram em relatórios de receita/despesa, orçamentos nem alertas. Valor sempre positivo e origem diferente do destino, garantidos por restrição no banco.
- Não existe campo de saldo inicial: o saldo é, por definição, a soma dos lançamentos. Quem começa a usar lança o saldo de abertura como uma transação comum, se quiser.
- Parcelas futuras já contam no saldo, como no limite de um cartão de crédito; nos relatórios, cada parcela entra no seu mês. São duas perguntas diferentes — "quanto eu tenho/comprometi" versus "quanto gastei neste mês" — e cada uma usa a data certa para respondê-la.

## Alternativas consideradas

- **Coluna de saldo mantida pela aplicação.** Leitura trivial e rápida, mas cada caminho de escrita vira um lugar para esquecer o ajuste — e o FinTrack tem muitos: transação manual, parcelamento, importação em lote, geração preguiçosa de recorrentes, edição, exclusão, transferência. O risco não é teórico; é a classe de bug mais comum desse desenho.
- **Coluna de saldo mantida por trigger no banco.** Tira a responsabilidade da aplicação, mas esconde regra de negócio no banco, fora dos testes e da leitura de quem abre o repositório. E continua sendo uma segunda fonte de verdade que pode divergir.
- **Saldo calculado com cache/materialização** (por exemplo, fechamento mensal gravado + soma do período aberto). É o caminho de escala conhecido, mas complexidade sem necessidade no volume de um controle pessoal.
- **Transferência como duas transações** (despesa numa conta, receita na outra, com categoria especial). Reaproveitaria o CRUD existente, mas exigiria excluir essas transações de todo relatório, orçamento e alerta para sempre — uma exceção permanente espalhada pelo código, em vez de uma tabela que já nasce fora.

## Consequências

Positivas:

- O saldo é sempre consistente com o histórico, por construção: editar ou excluir qualquer lançamento reflete na hora, sem caminho de ajuste para esquecer.
- Transferência não contamina relatório nenhum, sem filtro especial em consulta nenhuma.
- O modelo de dados fica menor e a regra do saldo cabe numa consulta legível.

Negativas e trade-offs:

- Ler o saldo custa agregar o histórico da conta. Com índices e o volume de um controle pessoal, é irrelevante; com milhões de lançamentos por conta, a consulta pesaria e o fechamento materializado entraria em cena.
- Não há "saldo numa data passada" de graça a partir de uma coluna — ele é calculado filtrando lançamentos até a data, o que a evolução de saldo de 12 meses já faz por agregação mensal.
- Como parcelas futuras contam no saldo, o número mistura presente e compromisso futuro. Foi uma escolha de produto (espelha o limite do cartão), mas quem espera "saldo de hoje" precisa entender a regra — ela está documentada no README.
- Sem saldo inicial, migrar de outro sistema exige lançar o saldo de abertura manualmente. Aceito: é um lançamento único e explícito, em vez de um campo especial que toda consulta precisaria somar.
