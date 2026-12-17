# ADR 0003 — Cookie `httpOnly` same-origin para o refresh token

- **Status:** Aceito
- **Data:** 17 de dezembro de 2026 (histórico desde dezembro de 2026)

## Contexto

O [ADR 0002](0002-refresh-token-opaco-com-familia.md) definiu o refresh token, mas não onde ele mora no navegador. Essa parte mudou três vezes, e o histórico importa:

1. **Primeira versão: `localStorage`.** O login devolvia o refresh token no corpo da resposta e o frontend guardava. Funciona em qualquer navegador, mas qualquer JavaScript da página lê o valor — um XSS levaria embora justamente o token de vida longa, anulando boa parte do desenho do ADR 0002.
2. **Segunda versão: cookie `httpOnly` cross-site.** O refresh passou a viajar num cookie `httpOnly` com `Path=/api/auth`, invisível para o JavaScript. Como o frontend roda na Vercel e a API no Render — domínios diferentes —, o cookie precisava ser cross-site: `SameSite=None` + `Secure`, com conferência de `Origin` nas rotas que leem o cookie para fechar o CSRF que o `SameSite=None` abriria. O trade-off foi registrado na época: navegadores que bloqueiam cookies de terceiros, como o Safari com ITP, poderiam descartar o cookie e derrubar a sessão a cada expiração do acesso.
3. **O trade-off se confirmou.** No iPhone, toda vez que o Safari era fechado, era preciso logar de novo: o acesso de 15 minutos expirava e não havia cookie para renovar, porque o Safari descartava o cookie de terceiro.

O requisito de custo zero fecha a saída óbvia: um domínio próprio com subdomínios para front e API tornaria o cookie first-party, mas domínio custa dinheiro e o projeto não gasta.

## Decisão

As chamadas de autenticação passam **pelo domínio do próprio frontend**, que repassa para a API:

- O `vercel.json` do frontend tem um rewrite de `/api/:path*` para a API no Render, antes do rewrite do SPA.
- Em build de produção, login, cadastro, recuperação de senha, logout e a renovação do interceptor chamam a base same-origin `/api` — sempre, mesmo com a `VITE_API_URL` da API definida na Vercel. O cookie de refresh nasce, então, numa resposta do domínio do front: first-party, e o Safari o mantém ao fechar o navegador.
- As demais chamadas continuam diretas para a API (`VITE_API_URL`), sem passar pelo proxy: só a autenticação precisa do cookie.
- O cookie em si não mudou: `httpOnly`, `Path=/api/auth` (o caminho público continua casando), sem atributo `Domain` (host-only, nasce no domínio que respondeu — agora o do front), `SameSite=None` + `Secure` como padrão do backend e conferência de `Origin` no refresh/logout, que continua vendo a origem do front e passando.
- Em desenvolvimento, o proxy do Vite já fazia esse papel para `/api`; o comportamento local e o do E2E não mudaram.
- Quem já estava logado antes da mudança precisa logar uma vez para o cookie novo nascer no domínio do front.

## Alternativas consideradas

- **Voltar ao `localStorage`.** Resolveria o Safari, mas reabre a porta do XSS sobre o token de vida longa. Descartado: era o problema que o cookie veio resolver.
- **Domínio próprio com subdomínios** (`app.` e `api.`). A solução "certa" do ponto de vista de arquitetura, e ainda melhoraria a percepção do projeto. Descartada pelo requisito de custo zero sem cartão.
- **Servir o frontend pela própria API** (mesma origem de verdade). Unificaria tudo, mas jogaria fora o deploy separado na Vercel, acoplaria os ciclos de deploy e colocaria o front na instância que hiberna — a primeira visita pagaria o cold start também no HTML.
- **Aceitar o comportamento e documentar.** Era a posição até o problema aparecer no uso real. Sessão que cai ao fechar o navegador é defeito de produto, não trade-off aceitável, quando existe correção gratuita.

## Consequências

Positivas:

- A sessão sobrevive ao fechar e reabrir o Safari, mantendo o refresh fora do alcance do JavaScript.
- Nenhuma variável de ambiente precisou mudar na Vercel ou no Render; o rewrite entra no deploy normal do frontend.
- O rate limit de autenticação continua enxergando o IP real: ele lê o primeiro `X-Forwarded-For`, que a Vercel preenche — login pelo proxy não vira IP compartilhado (ver [ADR 0004](0004-rate-limit-em-memoria.md)).

Negativas e trade-offs:

- As chamadas de autenticação ganham um salto a mais (navegador → Vercel → Render). Login e renovação ficam sujeitos também à disponibilidade e aos limites do rewrite da Vercel, além do cold start da API.
- O desenho depende de um detalhe de plataforma: se o frontend sair da Vercel, o rewrite precisa ser recriado no novo hospedeiro, ou o cookie volta a ser cross-site e o Safari volta a descartá-lo.
- O backend continua emitindo `SameSite=None`, que já não seria necessário para um cookie first-party (`Lax` bastaria e fecharia parte do CSRF por construção). Manter o padrão atual foi escolha de não mexer no que funciona; a conferência de `Origin` segue como a defesa efetiva. Revisitar isso é um ADR futuro, se um dia importar.
- O token de acesso continua no `localStorage`. Um XSS consegue usá-lo pelos 15 minutos de validade, mas não consegue renovar a sessão — limitação conhecida e aceita.
