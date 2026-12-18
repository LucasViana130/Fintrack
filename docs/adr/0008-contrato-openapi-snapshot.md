# ADR 0008 — Contrato travado pelo OpenAPI, sem Pact

- **Status:** Aceito
- **Data:** 2026-12-18

## Contexto

O frontend consome esta API sem tipos gerados: os nomes e tipos dos
campos vivem escritos à mão nas telas. Se o backend renomear um
campo, trocar um tipo ou remover uma rota, nada quebra na hora — a
tela quebra depois, em silêncio, para quem usa.

A resposta "de mercado" para isso é teste de contrato com Pact:
consumidor e provedor publicam contratos num broker e cada lado
verifica o seu. Isso faz sentido quando times diferentes, em
repositórios e ritmos diferentes, precisam coordenar mudança. Aqui
frontend e backend são do mesmo dono, e o contrato já existe e já é
gerado pelo código: o springdoc publica o OpenAPI em `/api-docs` no
perfil dev. O que faltava não era uma plataforma, era travar esse
contrato para ele não mudar sem ninguém ver.

## Decisão

Contrato a partir do OpenAPI que já existe, em três travas:

- **Snapshot versionado** em `docs/openapi.json`, gerado pela
  aplicação e comparado pelo teste de integração
  `OpenApiContractIT` a cada `verify`. Mudou o contrato, o teste
  reprova até o snapshot ser atualizado no mesmo diff — toda
  mudança de contrato aparece na revisão. O bloco `servers` fica
  fora do snapshot porque traz a URL de quem chamou, não contrato.
- **Quebra detectada no CI**: um job compara o snapshot novo com o
  da base (base do pull request ou commit anterior no push direto)
  usando o oasdiff, ferramenta gratuita de diff de OpenAPI, e
  reprova mudança incompatível — rota removida, campo
  removido/renomeado, tipo alterado. Mudança compatível (campo
  novo, rota nova) passa.
- **Resposta real contra o schema**: o mesmo teste de integração
  chama as rotas que o frontend mais usa (login, listagem paginada
  de transações, os três relatórios e o formato de erro) e valida
  o corpo contra o schema publicado, com um validador mínimo
  próprio para o subconjunto de JSON Schema que o springdoc emite.
  Isso pega o caso que o snapshot sozinho não pega: o DTO mudou, o
  schema acompanhou, mas a resposta divergiu do documentado.

## Alternativas consideradas

- **Pact com broker**: resolve coordenação entre times; aqui
  adicionaria serviço, publicação de contrato e cerimônia para um
  problema que o snapshot resolve. Custo zero também pesou: broker
  hospedado gratuito tem limite, e auto-hospedar é infraestrutura
  para manter.
- **Gerar tipos para o frontend a partir do OpenAPI**: protegeria
  o consumo, mas o frontend é JavaScript; gerar tipos sem migrar
  para TypeScript é meia-medida, e migrar o frontend é outro
  projeto, não uma fase de testes.
- **Só o snapshot, sem validar resposta real**: mais simples, mas
  não pega divergência entre o documentado e o que a API responde
  de verdade (campo anulável omitido, por exemplo, já apareceu
  assim: `details` do erro some quando nulo).

## Consequências

- Toda mudança de contrato vira diff visível em
  `docs/openapi.json`, e mudança incompatível reprova no CI antes
  de chegar ao frontend — ou, no push direto, logo depois, com o
  CI vermelho apontando o quê.
- O snapshot é um arquivo grande (gerado, com chaves ordenadas
  para o diff ser legível). Ele não é editado à mão: regenera com
  `./mvnw verify -Dit.test=OpenApiContractIT -Dopenapi.snapshot.update=true`.
- O validador de schema é código de teste mantido aqui, cobrindo
  só o que o springdoc emite para estes DTOs. Se um DTO passar a
  usar recurso novo de schema (composição, por exemplo), o
  validador precisa acompanhar — e o teste unitário dele trava o
  comportamento esperado.
- Campo anulável continua podendo vir `null` ou ausente mesmo com
  o schema dizendo `string`: o springdoc não marca anulabilidade
  dos DTOs, e o contrato não finge precisão que não tem. Marcar
  `@Schema(nullable = true)` nos campos certos é melhoria futura
  possível, fora desta fase.
