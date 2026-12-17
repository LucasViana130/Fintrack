# ADR 0002 — Refresh token opaco com hash, rotação e família

- **Status:** Aceito
- **Data:** dezembro de 2026

## Contexto

A sessão original era um JWT de acesso de 24 horas. JWT tem uma propriedade incômoda: depois de emitido, não pode ser revogado — quem tem o token usa até expirar. Com 24 horas, um token vazado vale um dia inteiro, e logout ou troca de senha não derrubam sessões já abertas.

Encurtar o JWT para minutos resolve a revogação, mas cria outro problema: pedir login a cada poucos minutos é inviável. É preciso um segundo token, de vida longa, que renove o acesso — e esse, sim, precisa ser revogável, porque é ele que mantém a sessão viva.

O cliente é o navegador, um cliente público que não guarda segredo. Qualquer token guardado nele pode, em tese, ser copiado. O desenho precisa assumir que a cópia pode acontecer e limitar o estrago.

## Decisão

Sessão em duas camadas:

- **Token de acesso:** JWT de **15 minutos**. Curto justamente porque não é revogável; o estrago máximo de um vazamento é o tempo que falta para expirar.
- **Refresh token:** opaco (32 bytes aleatórios de `SecureRandom`, 256 bits de entropia), válido por **7 dias**, emitido no login. Ele não carrega informação nenhuma — é só uma chave de busca.
- **No banco, só o hash.** A tabela `refresh_tokens` guarda o SHA-256 do token, nunca o valor. Um vazamento do banco não entrega sessões utilizáveis. Hash rápido é aceitável aqui, diferente de senha: o token já nasce com entropia alta, não há dicionário para atacar.
- **Rotação a cada uso.** Cada renovação revoga o token apresentado e emite um novo, com a validade renovada. Um refresh token só serve uma vez.
- **Família por sessão.** Todos os tokens nascidos do mesmo login compartilham um `family_id`. Logout revoga a família; troca de senha revoga todas as famílias do usuário.
- **Detecção de reuso.** Se um token já revogado (rotacionado) reaparecer, alguém guardou uma cópia: ou o cliente legítimo ou um ladrão — e, se os dois estão usando, um deles é o ladrão. A resposta é revogar a **família inteira**, inclusive o token mais novo, e obrigar login novo. A revogação acontece numa transação que não sofre rollback ao lançar o erro 401 (`noRollbackFor`), senão a própria exceção desfaria a proteção.
- **Concorrência tratada.** A busca do token usa bloqueio pessimista de escrita: duas renovações simultâneas com o mesmo token esperam uma pela outra, em vez de as duas passarem e emitirem pares válidos a partir do mesmo token.
- A resposta de erro é sempre a mesma (token desconhecido, expirado ou reusado), sem revelar qual foi o caso.

Onde o refresh token mora no navegador é outra decisão, registrada no [ADR 0003](0003-cookie-httponly-same-origin.md).

## Alternativas consideradas

- **Manter só o JWT longo (24h).** Descartado: sem revogação, logout e troca de senha viram teatro.
- **JWT de acesso curto sem refresh, pedindo login frequente.** Descartado pela experiência de uso.
- **Refresh token como JWT também.** Descartado: um JWT se valida sozinho, sem ir ao banco — e é justamente a ida ao banco que permite revogar, rotacionar e detectar reuso. Token opaco força a consulta que dá o controle.
- **Guardar o refresh token em texto puro no banco.** Descartado: transforma vazamento de banco em sessões roubadas prontas para uso.
- **Rotação sem detecção de reuso** (token revogado só falha). Mais simples, mas perde o sinal mais valioso: o reuso é a evidência de que houve cópia. Sem revogar a família, o ladrão que rotacionou primeiro continua com a sessão viva e o dono legítimo é quem fica de fora.

## Consequências

Positivas:

- Logout e troca de senha derrubam sessões de verdade, com efeito imediato na próxima renovação.
- Roubo de refresh token vira, no máximo, uma sessão encerrada e um login novo — não um acesso silencioso de 7 dias.
- Vazamento do banco não entrega token utilizável.
- O acesso curto limita o valor de qualquer token vazado, inclusive o que fica no `localStorage` do frontend.

Negativas e trade-offs:

- Cada renovação custa uma ida ao banco com escrita. É o preço do controle; para este porte, irrelevante.
- A detecção de reuso pode derrubar o usuário legítimo se o cliente apresentar um token velho por bug ou corrida. O frontend precisou de uma fila de renovação compartilhada exatamente para não disparar refreshes paralelos que reusariam o token rotacionado e derrubariam a própria sessão.
- Linhas expiradas e revogadas não são apagadas automaticamente: elas são o registro que permite detectar reuso, e sem agendador confiável (a instância hiberna, ver [ADR 0001](0001-geracao-preguicosa-de-recorrentes.md)) uma limpeza periódica seria mais uma peça para quebrar. O volume é de poucas linhas por login; se incomodar, um delete de linhas expiradas há meses resolve.
- Um JWT de acesso já emitido continua valendo até expirar mesmo após logout ou troca de senha — no máximo 15 minutos. É inerente ao JWT e foi aceito ao encurtá-lo.
