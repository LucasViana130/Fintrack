# ADR 0009 — Compartilhamento de uma conta, não da vida financeira inteira

- **Status:** Aceito
- **Data:** 2026-12-23

## Contexto

Até aqui o FinTrack era estritamente pessoal: cada conta, lançamento
e relatório pertencia a um único usuário, e toda consulta filtrava
pelo dono. O caso de uso novo é o casal (ou sócios, ou família) que
quer acompanhar **uma** conta conjunta sem abrir o resto: salário,
metas e outras contas continuam privados.

O risco do desenho não é a tela de convite; é a consulta que fica
filtrando por autor e faz relatório e listagem discordarem, e o
vazamento lateral — categoria, transferência para conta pessoal,
alerta — que expõe o que não foi compartilhado. Por isso a decisão
central é separar duas coisas que antes eram a mesma: **autoria**
(quem lançou) e **visibilidade** (quem pode ver).

## Decisão

Compartilhar **uma conta específica**, com papéis, mantendo o resto
pessoal:

- **Escopo é a conta, não um workspace.** O dono convida outra
  pessoa para uma conta, como **leitora** (só vê) ou **editora**
  (vê e lança). Metas e orçamentos continuam pessoais; transferir
  a posse da conta ficou fora de escopo. Só o dono convida, troca
  papel e revoga; o convidado pode sair quando quiser. Conta
  desativada pelo dono some para os convidados, como se o
  compartilhamento tivesse encerrado.
- **Autoria separada de visibilidade.** Lançamento, transferência
  e regra recorrente guardam quem os criou (`created_by`, V15)
  para o extrato mostrar autoria, mas quem enxerga é decidido pelo
  acesso à conta, nunca pelo autor. Relatórios, dashboard,
  importação, exportação e alertas agregam pelo **dono da conta**:
  gasto do editor conta no orçamento e nos alertas do dono, e
  conta compartilhada comigo não entra no meu total pessoal —
  aparece em linha separada. Relatório sem filtro de conta soma só
  as contas próprias, de qualquer autor; filtrado numa conta, é o
  relatório daquela conta, para dono, editor e leitor.
- **Editor é editor de verdade.** Pode criar, editar e excluir
  lançamentos da conta, inclusive os do dono, e transferir entre
  contas em que é editor dos dois lados (ser dono conta como ser
  editor). A alternativa — só mexer nos próprios lançamentos —
  criaria um extrato com duas classes de lançamento e regras
  estranhas de correção. Transferência é visível para quem tem
  acesso a qualquer um dos lados, com o lado sem acesso mascarado
  como "Conta externa": mover dinheiro da conjunta para a pessoal
  é permitido, mas nunca invisível para o dono da conjunta.
- **Categorias são as do dono da conta.** Quem lança na conta
  compartilhada escolhe entre as categorias padrão e as do dono,
  somente leitura para o convidado; a tela de convite avisa isso.
  Limitar às categorias padrão quebraria contas que já usam
  categorias próprias.
- **404 para quem não tem acesso, 403 para papel insuficiente.**
  Terceiro não descobre que a conta existe; leitor que tenta
  escrever recebe o 403 que explica o papel. A regra mora num
  serviço só (`AccountAccessService`), consultado por todos os
  módulos, em vez de cada service resolver acesso do seu jeito.
- **Modelo em duas tabelas (V16).** `account_shares` é o fato
  vigente — quem tem acesso a qual conta, em qual papel — e é a
  tabela que toda consulta de autorização lê. O dono não vira
  linha nela: dono é o `accounts.user_id`, papel implícito.
  `account_share_invites` guarda o convite com validade, separado
  para não complicar a consulta quente, a de autorização. Revogar
  apaga a linha de acesso, sem histórico de quem já teve acesso;
  a autoria dos lançamentos preserva o rastro que importa.
- **Convite por e-mail com token opaco.** Link de uso único válido
  por 7 dias, token guardado só como hash SHA-256, aceite exige
  estar logado com o e-mail convidado, reenvio invalida o anterior
  e token inválido/expirado/usado/revogado responde a mesma
  mensagem genérica. Aceitar logado com e-mail diferente recebe
  403 explicando, porque quem tem o link já sabe que o convite
  existe; a prévia pública do link mostra o e-mail convidado
  mascarado. Quem não quer depender do link aceita (ou recusa)
  pela lista de convites pendentes dentro do app. A resposta ao
  dono nunca revela se o e-mail convidado já tem conta no
  FinTrack. Tetos de 10 pessoas por conta (acessos ativos mais
  convites pendentes) e 10 convites por dono a cada 24 horas
  protegem a quota gratuita de e-mail, que é a mesma da
  recuperação de senha e dos alertas.
- **Revogar vale na requisição seguinte.** O papel é consultado no
  banco a cada chamada e nunca entra no JWT, então revogar — ou o
  convidado sair — encerra o acesso sem esperar token expirar. A
  limpeza é a mesma nos dois casos: convites pendentes da pessoa
  morrem e as regras recorrentes que ela criou na conta são
  desativadas, para nada continuar gerando lançamento em nome de
  quem saiu. Os lançamentos já feitos ficam, com a autoria
  preservada.

## Alternativas consideradas

- **Workspace com tudo dentro**: compartilhar o conjunto inteiro de
  contas, categorias e metas. Resolve "nossa vida financeira", mas
  muda o tamanho da fase e expõe mais do que o caso de uso pede.
  Se um dia fizer sentido, é outro ADR substituindo este.
- **Editor só nos próprios lançamentos**: parece mais seguro, mas
  impede corrigir o lançamento que o outro fez errado — justamente
  o atrito que uma conta conjunta precisa resolver.
- **Somar conta compartilhada no total pessoal**: o saldo não é
  dinheiro só meu; somar inflaria o patrimônio e misturaria os
  relatórios padrão. Filtro por conta mostra o dela quando quiser.

## Consequências

- Toda consulta nova sobre lançamento, transferência, recorrente,
  relatório, importação ou exportação precisa decidir visibilidade
  por acesso à conta. A matriz dono/editor/leitor/terceiro é o
  teste que trava isso; consulta filtrando por autor é bug, não
  atalho.
- Nome de categoria do dono é vazamento lateral permanente e
  aceito: renomear categoria muda o rótulo retroativamente no
  extrato compartilhado.
- O link do convite fica no histórico do navegador, como o da
  recuperação de senha; validade de 7 dias e exigência de e-mail
  conferindo limitam o estrago de um link vazado.
- A página de aceite tolera a primeira requisição lenta da
  instância gratuita hibernando, com estado de espera, como o
  login já tolera.
- Trocar o papel de um convidado é o primeiro endpoint `PATCH` da
  API, e o CORS precisou liberar o método: sem isso o Spring
  recusava a requisição com 403 "Invalid CORS request" antes de
  chegar ao controller, mesmo vindo de origem permitida — bug que
  só o E2E de compartilhamento percebeu. Método HTTP novo na API
  agora pede conferir a lista do `CorsConfig`, e há teste travando
  os métodos liberados.
