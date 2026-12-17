# ADR 0005 — Parser CSV próprio na importação de extrato

- **Status:** Aceito
- **Data:** dezembro de 2026

## Contexto

Importar extrato bancário é a funcionalidade que transforma o FinTrack de "mais um CRUD" em ferramenta usável: ninguém digita um mês de lançamentos à mão. O problema é o formato. Extrato de banco brasileiro é um CSV "quase padrão":

- separador `;` ou `,`, dependendo do banco e do Excel de quem exportou;
- valores como `1.234,56`, `-50,00`, `R$ 50,00` ou `(50,00)` para negativo, e também o formato inglês `1234.56`;
- datas em `dd/MM/yyyy`, `dd-MM-yyyy` ou `yyyy-MM-dd`;
- arquivo em UTF-8 (com ou sem BOM) ou ISO-8859-1, que ainda é comum;
- colunas extras (saldo, documento) e cabeçalhos com nomes variados e acentos.

Bibliotecas genéricas de CSV resolvem a parte mecânica (aspas, delimitador), mas não essas particularidades — a camada de interpretação pt-BR teria que ser escrita de qualquer jeito. E havia um requisito de produto: uma linha inválida no meio do extrato não pode derrubar a importação inteira; a pessoa precisa ver o que deu errado, linha a linha, antes de confirmar.

## Decisão

Parser próprio (`CsvStatementParser`), sem dependência nova, e importação em **duas etapas sem estado no servidor**:

- O parser detecta o delimitador pela primeira linha, respeita aspas (delimitador dentro de aspas, `""` escapadas, quebra de linha dentro do campo), mapeia as colunas pelo nome normalizado (sem acento, minúsculo, com sinônimos de data/descrição/valor) e ignora colunas extras.
- Decodifica tentando UTF-8 estrito e caindo para ISO-8859-1 quando algum byte não fecha.
- Interpreta valores pt-BR e ingleses, com o sinal definindo receita ou despesa; zero e data futura são erro da linha. Datas são estritas: 31/02 é erro, não vira 28/02 em silêncio.
- Limites duros: arquivo de até 1 MB e 1.000 linhas por importação.
- **Prévia** (`POST /api/transactions/import/preview`): interpreta o arquivo sem gravar nada e devolve cada linha marcada como pronta, duplicada ou com erro. Duplicada é a linha que já existe na mesma conta com mesma data, valor, tipo e descrição — ou que se repete dentro do próprio arquivo. A tela mostra a tabela de revisão, com categoria ajustável por linha e duplicadas/erros desmarcados.
- **Confirmação** (`POST /api/transactions/import`): a tela devolve as linhas marcadas e tudo é gravado numa transação de banco só — ou entram todas, ou nenhuma. Nenhum estado da prévia fica guardado no servidor entre as etapas. A duplicidade não é revalidada na confirmação de propósito: quem viu a prévia e marcou uma duplicada mesmo assim quer aquele lançamento (duas compras idênticas no mesmo dia existem). Conta, categoria e tipo, sim, são validados como na criação comum, porque a tela não é fonte confiável.

## Alternativas consideradas

- **Biblioteca de CSV** (OpenCSV, Apache Commons CSV, Jackson CSV). Resolveria aspas e delimitador com código battle-tested, mas a interpretação pt-BR, o mapeamento de colunas e o erro por linha continuariam sendo código nosso por cima. Para um formato delimitado e conhecido, a dependência nova compraria pouco — e cada dependência é uma superfície de atualização e vulnerabilidade a acompanhar.
- **Importação em uma etapa só** (envia e grava). Mais simples de implementar, péssima de usar: o primeiro contato com um formato inesperado viraria lixo gravado ou erro genérico, sem chance de revisar categoria nem enxergar duplicadas.
- **Guardar o arquivo/estado da prévia no servidor** (sessão de importação com ID). Permitiria revalidar duplicidade na confirmação, mas adiciona estado, expiração e limpeza para um fluxo que a tela já carrega inteiro. O desenho sem estado é mais simples e a instância pode hibernar entre a prévia e a confirmação sem perder nada.
- **Aceitar só um formato rígido** e mandar o usuário converter o arquivo. Transferiria o problema para quem usa — o oposto do propósito da funcionalidade.

## Consequências

Positivas:

- Extratos reais de bancos brasileiros entram sem conversão manual, e o arquivo exportado pelo próprio FinTrack pode ser reimportado.
- Erro é por linha, visível na prévia, sem derrubar o arquivo nem gravar nada pela metade.
- Nenhuma dependência nova; o parser é pequeno, testado isoladamente e o comportamento é exatamente o documentado.
- O fluxo sem estado sobrevive a restart e hibernação da instância entre as etapas.

Negativas e trade-offs:

- Parser escrito à mão é código que a gente mantém: um formato novo de banco (coluna com nome não previsto, valor em notação estranha) vira ajuste nosso, não atualização de biblioteca. Os sinônimos de coluna são uma lista fechada.
- A detecção de delimitador e de formato de valor é heurística. Um arquivo ambíguo pode ser interpretado errado — a prévia existe justamente para a pessoa enxergar isso antes de gravar.
- Não revalidar duplicidade na confirmação significa que confirmar duas vezes a mesma prévia duplica os lançamentos. Foi aceito em troca de respeitar a revisão manual; a prévia seguinte marcaria tudo como duplicado.
- Os tetos de 1 MB e 1.000 linhas obrigam a dividir extratos muito grandes. Para uso pessoal, é folga de sobra; para outro porte, seria limite a rever.
