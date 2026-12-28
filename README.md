<div align="center">

# FinTrack API

Backend de um sistema de controle financeiro pessoal.

[![Java](https://img.shields.io/badge/Java-17-orange?style=flat-square&logo=openjdk)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.4-brightgreen?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue?style=flat-square&logo=postgresql)](https://www.postgresql.org/)
[![CI backend](https://github.com/LucasViana130/Fintrack/actions/workflows/ci.yml/badge.svg)](https://github.com/LucasViana130/Fintrack/actions/workflows/ci.yml)
[![Quality Gate](https://sonarcloud.io/api/project_badges/measure?project=LucasViana130_Fintrack&metric=alert_status)](https://sonarcloud.io/dashboard?id=LucasViana130_Fintrack)
[![Coverage](https://sonarcloud.io/api/project_badges/measure?project=LucasViana130_Fintrack&metric=coverage)](https://sonarcloud.io/dashboard?id=LucasViana130_Fintrack)
[![Deploy](https://img.shields.io/badge/Deploy-Render-46E3B7?style=flat-square&logo=render)](https://render.com)

[Aplicação](https://fintrack-web-rosy.vercel.app) ·
[Repositório do frontend](https://github.com/LucasViana130/fintrack-web) ·
[Health check](https://fintrack-api-xgyn.onrender.com/actuator/health)

</div>

## Sobre

API REST em Spring Boot que concentra as regras de um controle financeiro pessoal: contas, categorias, transações, transferências entre contas, orçamentos mensais por categoria, metas de economia, transações recorrentes, compras parceladas, importação de extrato em CSV e exportação de transações em CSV. Cada usuário só enxerga os próprios dados; recurso de outro usuário responde 404, como se não existisse.

A interface em React fica no repositório [fintrack-web](https://github.com/LucasViana130/fintrack-web). Em produção, o frontend roda na Vercel, esta API no Render e o PostgreSQL no Neon — os três em planos gratuitos. Como a instância gratuita do Render hiberna após um período sem uso, a primeira requisição depois de um tempo parado pode levar cerca de um minuto.

## Screenshots

Interface em produção, com conta de demonstração e dados fictícios.

![Dashboard do FinTrack](https://raw.githubusercontent.com/LucasViana130/fintrack-web/main/docs/screenshots/dashboard.png)

## Funcionalidades

- **Contas** — corrente, poupança, dinheiro e cartão de crédito, com saldo calculado a partir das transações e transferências.
- **Categorias** de receita e despesa, incluindo um conjunto padrão do sistema disponível para todos os usuários.
- **Transações** com filtros, paginação validada (tamanho máximo de página limitado) e relatórios: resumo mensal, despesas por categoria e evolução do saldo nos últimos 12 meses.
- **Transferências** entre contas do mesmo usuário, em tabela própria: não entram nos relatórios de receita/despesa, mas contam no saldo das duas contas.
- **Orçamentos** — limite mensal por categoria de despesa, com gasto do mês, valor restante e percentual consumido calculados na listagem.
- **Metas de economia** — objetivo com valor alvo, quanto já foi guardado e prazo opcional; a listagem calcula progresso, restante e aporte mensal sugerido para chegar lá no prazo. Aporte positivo guarda e negativo retira, sem deixar o guardado abaixo de zero; aportar não mexe no saldo das contas nem nos relatórios.
- **Recorrentes** — regras mensais (salário, aluguel, assinaturas) que geram as transações vencidas, inclusive meses atrasados; dia 31 cai para o último dia do mês. Pausar, editar ou excluir a regra não apaga o histórico já gerado.
- **Parcelamento** — compra dividida de 2 a 48 parcelas a partir do valor total, com divisão exata em centavos; dá para excluir uma parcela ou a compra inteira.
- **Importação de extrato CSV** — parser próprio para o formato brasileiro (separador `;` ou `,`, valores como `1.234,56` e `(50,00)`, datas em três formatos, arquivo em ISO-8859-1). O fluxo tem prévia que marca cada linha como pronta, duplicada ou com erro, e a confirmação grava tudo numa transação só.
- **Exportação em CSV** — download das transações com os mesmos filtros da listagem, em formato pt-BR (separador `;`, despesa negativa, BOM para o Excel). O arquivo pode ser reimportado pela importação de extrato; acima de 10.000 linhas a API pede para estreitar os filtros em vez de truncar. PDF ficou de fora de propósito: sem biblioteca nova sairia malfeito, e o CSV serve para planilha, backup e reimportação.
- **Perfil** — troca de nome e de senha; trocar a senha exige a senha atual e revoga todas as sessões.
- **Recuperação de senha** — link de uso único enviado por e-mail (Brevo, plano gratuito), válido por 1 hora, com o token guardado só como hash. A resposta ao pedido é sempre genérica, exista a conta ou não, e redefinir a senha revoga todas as sessões.
- **Alertas de recorrentes por e-mail** — opcional, desligado por padrão. Uma vez por dia, um workflow agendado do GitHub Actions acorda a API e dispara a checagem interna: quem ligou o alerta recebe um e-mail agrupado com as recorrentes vencendo em até 2 dias, sem repetir aviso da mesma ocorrência.
- **Resumo mensal por e-mail** — opcional, desligado por padrão. Nos primeiros dias de cada mês, a mesma checagem diária envia o fechamento do mês anterior: receitas, despesas, saldo e as cinco categorias que mais pesaram, uma vez só por mês. Mês sem movimento não gera e-mail.
- **Compartilhamento de conta** — o dono convida outra pessoa por e-mail para uma conta específica, como leitora (só vê) ou editora (vê e lança); o resto da vida financeira dos dois continua privado. Convite com link de uso único válido por 7 dias (token só como hash), aceite pelo link ou pela lista de convites pendentes dentro do app, troca de papel, revogação e saída a qualquer momento. Quem é convidado vê os lançamentos com autoria, lança com as categorias do dono da conta e não mistura o saldo compartilhado no total pessoal; relatórios, orçamento e alertas agregam pelo dono da conta. Revogar desativa as regras recorrentes que o convidado criou e vale já na requisição seguinte.
- **Alertas de orçamento por e-mail** — opcional, desligado por padrão e ligado nas configurações. Ao cruzar 80% ou atingir 100% do limite mensal de uma categoria, chega um e-mail por categoria, faixa e mês, sem repetição. A checagem é centralizada: transação manual, importação, parcelamento e geração de recorrentes passam pelo mesmo cálculo, consolidado por operação para não virar enxurrada.

## Arquitetura

```mermaid
flowchart LR
    U[Usuário] --> F[React na Vercel]
    F -->|HTTPS / JSON| R
    C --> D[(PostgreSQL no Neon)]

    subgraph API["API Spring Boot no Render"]
        direction TB
        R[RequestIdFilter] --> L[Rate limit de autenticação]
        L --> J[Autenticação JWT]
        J --> C[Controllers e services]
    end
```

A ordem dos filtros é deliberada: o ID de correlação entra primeiro, para até a resposta de rate limit e o 401 saírem rastreáveis; o rate limit vem antes da autenticação, para a tentativa barrada nem chegar ao BCrypt.

### Modelo de dados

O schema é versionado com Flyway (`src/main/resources/db/migration`, V1 a V16) e o Hibernate roda em modo `validate`: ele confere se as entidades batem com o banco, mas nunca altera o schema por conta própria.

```mermaid
erDiagram
    users ||--o{ accounts : possui
    users ||--o{ categories : "cria (nulo = padrão do sistema)"
    users ||--o{ transactions : registra
    users ||--o{ transfers : faz
    users ||--o{ budgets : define
    users ||--o{ savings_goals : "guarda para"
    users ||--o{ recurring_transactions : agenda
    users ||--o{ account_shares : "é convidado para"
    accounts ||--o{ account_shares : "compartilhada com"
    accounts ||--o{ account_share_invites : convida
    users ||--o{ account_share_invites : "convida (dono)"
    users ||--o{ refresh_tokens : "sessões"
    users ||--o{ password_reset_tokens : "recupera senha"
    accounts ||--o{ transactions : recebe
    categories ||--o{ transactions : classifica
    accounts ||--o{ transfers : origem
    accounts ||--o{ transfers : destino
    categories ||--o{ budgets : limita
    accounts ||--o{ recurring_transactions : recebe
    categories ||--o{ recurring_transactions : classifica
    recurring_transactions ||--o{ transactions : gera

    users {
        bigint id PK
        varchar name
        varchar email UK
        varchar password "hash BCrypt"
    }
    accounts {
        bigint id PK
        bigint user_id FK
        varchar name
        varchar type "CHECKING, SAVINGS, CASH, CREDIT"
        boolean active
    }
    categories {
        bigint id PK
        bigint user_id FK "nulo nas padrão"
        varchar name
        varchar type "INCOME ou EXPENSE"
        varchar color
        boolean active
    }
    transactions {
        bigint id PK
        bigint created_by FK "quem lançou"
        bigint account_id FK
        bigint category_id FK
        varchar type "INCOME ou EXPENSE"
        numeric amount
        varchar description
        date date
        bigint recurring_id FK "nulo se avulsa"
        varchar reference_month "yyyy-MM, único por regra"
        varchar installment_group_id "nulo se não parcelada"
        int installment_number
        int installment_total
    }
    transfers {
        bigint id PK
        bigint created_by FK "quem lançou"
        bigint from_account_id FK
        bigint to_account_id FK
        numeric amount "maior que zero"
        date date
    }
    budgets {
        bigint id PK
        bigint user_id FK
        bigint category_id FK
        numeric monthly_limit "único por usuário e categoria"
    }
    savings_goals {
        bigint id PK
        bigint user_id FK
        varchar name
        numeric target_amount "maior que zero"
        numeric current_amount "nunca negativo"
        date target_date "opcional"
    }
    recurring_transactions {
        bigint id PK
        bigint created_by FK "quem lançou"
        bigint account_id FK
        bigint category_id FK
        varchar type
        numeric amount
        int day_of_month "1 a 31"
        boolean active
        varchar start_month "yyyy-MM"
    }
    account_shares {
        bigint id PK
        bigint account_id FK
        bigint user_id FK "convidado, nunca o dono"
        varchar role "VIEWER ou EDITOR, único por conta e pessoa"
    }
    account_share_invites {
        bigint id PK
        bigint account_id FK
        varchar invited_email "normalizado, um pendente por conta"
        varchar role "VIEWER ou EDITOR"
        varchar token_hash UK "SHA-256, nunca o token"
        timestamp expires_at
        timestamp accepted_at "nulo enquanto pendente"
        timestamp revoked_at "nulo enquanto pendente"
        bigint invited_by FK
    }
    refresh_tokens {
        bigint id PK
        bigint user_id FK
        varchar token_hash UK "SHA-256, nunca o token"
        varchar family_id "uma família por sessão"
        timestamp expires_at
        timestamp revoked_at "nulo enquanto válido"
    }
    password_reset_tokens {
        bigint id PK
        bigint user_id FK
        varchar token_hash UK "SHA-256, nunca o token"
        timestamp expires_at "1 hora"
        timestamp used_at "uso único"
    }
```

## Como rodar

### Com Docker Compose (banco + API)

Pré-requisito: Docker com Compose.

```bash
cp .env.example .env
docker compose up --build
```

A API sobe em `http://localhost:8080` no perfil `dev`, com Swagger em `http://localhost:8080/swagger-ui.html`. O `JWT_SECRET` é obrigatório: sem ele no `.env`, o Compose recusa subir a API em vez de assinar tokens com um segredo conhecido. O `.env.example` já traz um valor descartável para desenvolvimento local. O frontend não entra no Compose de propósito — ele roda com `npm run dev` no repositório dele, que é o fluxo real de quem mexe na tela.

### Sem Docker

Pré-requisitos: Java 17 e um PostgreSQL acessível.

```bash
export DB_HOST=localhost DB_NAME=fintrack DB_USER=postgres DB_PASSWORD=postgres
export JWT_SECRET=$(openssl rand -base64 48)
export SPRING_PROFILES_ACTIVE=dev
./mvnw spring-boot:run
```

As migrations do Flyway rodam na subida e criam o schema.

### Perfis

| Perfil | Uso | Diferenças |
| --- | --- | --- |
| `dev` | Desenvolvimento local | Swagger aberto, SQL no log, detalhes no health check |
| `prod` | Deploy | Sem Swagger, sem SQL no log, log em JSON, segredos sem valor padrão (faltou variável, a aplicação não sobe) |
| nenhum | Comportamento comum | Só o `application.yml`; é assim que o CI de E2E sobe a API |

Não existe perfil padrão de propósito: se um deploy esquecer de declarar o perfil, ele não cai silenciosamente nas configurações de desenvolvimento.

### Variáveis de ambiente

| Variável | Obrigatória | Padrão | Descrição |
| --- | --- | --- | --- |
| `JWT_SECRET` | Sim | — | Segredo que assina os tokens; mínimo de 32 caracteres, senão a aplicação recusa subir |
| `DB_HOST` | Em `prod` | `localhost` | Host do PostgreSQL |
| `DB_PORT` | Não | `5432` | Porta do PostgreSQL |
| `DB_NAME` | Em `prod` | `fintrack` | Nome do banco |
| `DB_USER` | Em `prod` | `postgres` | Usuário do banco |
| `DB_PASSWORD` | Em `prod` | `postgres` (só local) | Senha do banco |
| `DB_SSLMODE` | Não | `require` em `prod` | Modo SSL da conexão em produção |
| `JWT_EXPIRATION` | Não | `900000` | Validade do token de acesso, em milissegundos (15 minutos) |
| `JWT_REFRESH_EXPIRATION` | Não | `604800000` | Validade do refresh token, em milissegundos (7 dias) |
| `REFRESH_COOKIE_SAME_SITE` | Não | `None` | `SameSite` do cookie de refresh (`Lax` no perfil `dev`) |
| `REFRESH_COOKIE_SECURE` | Não | `true` | `Secure` do cookie de refresh (`false` no perfil `dev`) |
| `CORS_ALLOWED_ORIGINS` | Não | `http://localhost:5173` e o site em produção | Origens aceitas pelo navegador, separadas por vírgula |
| `APP_TIMEZONE` | Não | `America/Sao_Paulo` | Fuso usado nos relatórios e nas datas do dia a dia |
| `AUTH_RATE_LIMIT_LOGIN_MAX` | Não | `40` | Tentativas de login por IP na janela |
| `AUTH_RATE_LIMIT_REGISTER_MAX` | Não | `30` | Tentativas de cadastro por IP na janela |
| `AUTH_RATE_LIMIT_REFRESH_MAX` | Não | `60` | Renovações de sessão por IP na janela |
| `AUTH_RATE_LIMIT_FORGOT_PASSWORD_MAX` | Não | `5` | Pedidos de recuperação de senha por IP na janela |
| `AUTH_RATE_LIMIT_RESET_PASSWORD_MAX` | Não | `10` | Redefinições de senha por IP na janela |
| `AUTH_RATE_LIMIT_SHARE_INVITE_PREVIEW_MAX` | Não | `20` | Prévias de convite de compartilhamento por IP na janela |
| `AUTH_RATE_LIMIT_SHARE_INVITE_ACCEPT_MAX` | Não | `10` | Aceites de convite pelo link por IP na janela |
| `SHARE_INVITE_EXPIRATION_DAYS` | Não | `7` | Validade do link de convite de compartilhamento, em dias |
| `SHARE_MAX_PEOPLE_PER_ACCOUNT` | Não | `10` | Teto de pessoas por conta compartilhada (ativas + convites pendentes) |
| `SHARE_MAX_INVITES_PER_DAY` | Não | `10` | Teto de convites por dono por dia |
| `BREVO_API_KEY` | Para enviar e-mail | — | Chave da API do Brevo (recuperação de senha e alertas); sem ela, nenhum e-mail sai e o log avisa |
| `INTERNAL_ALERT_SECRET` | Para a checagem diária | — | Segredo do endpoint interno de alertas; o mesmo valor vai como secret do repositório no GitHub. Sem ele, o endpoint responde 404 e a checagem diária não roda |
| `MAIL_FROM_EMAIL` | Para enviar e-mail | — | Remetente verificado no Brevo |
| `MAIL_FROM_NAME` | Não | `FinTrack` | Nome do remetente dos e-mails |
| `FRONTEND_URL` | Não | site em produção | Base do link de redefinição enviado por e-mail |
| `AUTH_RATE_LIMIT_WINDOW_MINUTES` | Não | `5` | Janela do rate limit, em minutos |
| `SPRING_PROFILES_ACTIVE` | Não | — | `dev` localmente, `prod` no deploy |
| `PORT` | Não | `8080` | Porta HTTP (o Render injeta a dele) |

O `.env.example` documenta as variáveis do Compose (`DB_PORT` e `API_PORT` também controlam as portas expostas na máquina).

## Endpoints principais

Todos os endpoints de `/api` exigem `Authorization: Bearer <token>`, exceto cadastro, login, refresh, logout, recuperação de senha e a prévia pública do convite de compartilhamento. Erros seguem um formato único em JSON, com mensagem em português e o `requestId` da requisição.

| Método e rota | Descrição |
| --- | --- |
| `POST /api/auth/register` | Cadastro |
| `POST /api/auth/login` | Login; devolve o token de acesso e grava o refresh em cookie `httpOnly` |
| `POST /api/auth/refresh` | Rotaciona o refresh do cookie e devolve um acesso novo |
| `POST /api/auth/logout` | Revoga a sessão do cookie e apaga o cookie |
| `POST /api/auth/forgot-password` | Pede o link de recuperação; resposta sempre genérica |
| `POST /api/auth/reset-password` | Redefine a senha com o token do link e revoga as sessões |
| `GET` / `PUT /api/users/me` | Perfil do usuário logado |
| `GET` / `PUT /api/alert-preferences` | Preferências de alertas por e-mail |
| `POST /internal/alerts/daily` | Checagem diária de alertas (interno, segredo no cabeçalho `X-Internal-Secret`) |
| `POST` `GET` `PUT` `DELETE /api/accounts` | CRUD de contas (listagem já traz o saldo, o papel de quem chama e contas compartilhadas) |
| `POST` `GET /api/accounts/{id}/shares` | Convidar para a conta e listar membros/convites (somente o dono) |
| `PATCH` `DELETE /api/accounts/{id}/shares/{userId}` | Trocar papel e revogar acesso (somente o dono) |
| `DELETE /api/accounts/{id}/shares/me` | Sair do compartilhamento |
| `POST /api/accounts/{id}/shares/invites/{inviteId}/resend` | Reenviar convite com link novo (somente o dono) |
| `DELETE /api/accounts/{id}/shares/invites/{inviteId}` | Cancelar convite pendente (somente o dono) |
| `GET /api/share-invites/{token}` | Prévia pública do convite pelo link do e-mail |
| `POST /api/share-invites/{token}/accept` | Aceitar convite pelo link, logado com o e-mail convidado |
| `GET /api/share-invites/pending` | Convites pendentes para o meu e-mail |
| `POST /api/share-invites/pending/{inviteId}/accept` | Aceitar convite pendente dentro do app |
| `DELETE /api/share-invites/pending/{inviteId}` | Recusar convite pendente |
| `POST` `GET` `PUT` `DELETE /api/categories` | CRUD de categorias |
| `POST` `GET` `PUT` `DELETE /api/transactions` | CRUD de transações, com filtros e paginação |
| `POST /api/transactions/installments` | Cria uma compra parcelada |
| `DELETE /api/transactions/installments/{groupId}` | Exclui a compra parcelada inteira |
| `POST /api/transactions/import/preview` | Prévia da importação de extrato CSV |
| `POST /api/transactions/import` | Confirma a importação |
| `GET /api/transactions/export` | Exporta transações em CSV (mesmos filtros da listagem) |
| `POST` `GET` `PUT` `DELETE /api/transfers` | CRUD de transferências |
| `POST` `GET` `PUT` `DELETE /api/budgets` | Orçamentos por categoria |
| `POST` `GET` `PUT` `DELETE /api/savings-goals` | Metas de economia com progresso e aporte mensal sugerido |
| `POST /api/savings-goals/{id}/deposits` | Aporta (positivo) ou retira (negativo) valor de uma meta |
| `POST` `GET` `PUT` `DELETE /api/recurring-transactions` | Regras de transações recorrentes |
| `GET /api/reports/monthly-summary` | Resumo do mês (só contas próprias; `?accountId=` filtra numa conta) |
| `GET /api/reports/expenses-by-category` | Despesas agrupadas por categoria (só contas próprias; `?accountId=` filtra numa conta) |
| `GET /api/reports/balance-evolution` | Evolução do saldo em 12 meses (só contas próprias; `?accountId=` filtra numa conta) |
| `GET /actuator/health` | Saúde da aplicação (público, sem detalhes) |
| `GET /actuator/health/readiness` | Pronto para tráfego, incluindo o banco |
| `GET /actuator/health/liveness` | Processo vivo |
| `GET /actuator/info` | Nome e descrição da aplicação |

A documentação interativa completa (Swagger) fica disponível no perfil `dev`.

## Segurança

- **Sessão em duas camadas.** O token de acesso é um JWT de 15 minutos — curto porque JWT não pode ser revogado. Quem mantém a sessão é o refresh token: opaco, de 7 dias, guardado no banco só como hash SHA-256 e rotacionado a cada uso. Se um refresh já rotacionado reaparecer, é sinal de roubo: a família inteira daquela sessão é revogada, inclusive o token mais novo. Logout revoga a sessão e troca de senha revoga todas. O refresh viaja num cookie `httpOnly` (`Path=/api/auth`), fora do alcance do JavaScript: um XSS não consegue lê-lo. As chamadas de autenticação passam pelo domínio do frontend (rewrite da Vercel para a API), então o cookie nasce same-origin e o Safari o mantém — a história completa está no [ADR 0003](docs/adr/0003-cookie-httponly-same-origin.md). Refresh/logout também conferem o `Origin` contra as origens permitidas, como defesa em profundidade contra CSRF. O token de acesso continua no `localStorage` do frontend — limitação restante, mitigada pela validade de 15 minutos.
- **Rate limit por IP** no login (40), cadastro (30), refresh (60), pedido de recuperação (5) e redefinição de senha (10) a cada 5 minutos, contando sucesso e falha. Estourou, responde 429 com `Retry-After` antes de qualquer verificação de senha. Os padrões são generosos porque a suíte E2E cria dezenas de usuários do mesmo IP em menos de um minuto; apertar em produção é só definir as variáveis.
- **Senhas** com hash BCrypt. Trocar a senha exige a senha atual. A recuperação por e-mail usa token opaco de uso único (1 hora, só o hash no banco, pedido novo invalida o link anterior), resposta genérica que não revela se o e-mail está cadastrado e um teto de e-mails por conta para ninguém encher a caixa de entrada alheia; redefinir revoga todas as sessões.
- **Isolamento entre usuários**: toda consulta é filtrada pelo dono e recurso alheio responde 404.
- **Erros sem vazamento**: a resposta de erro nunca inclui stack trace nem detalhe interno, e o health público mostra só o status geral.

## Observabilidade

- **Health check** do Actuator com grupos separados: `readiness` inclui a conexão com o banco (é ele que o smoke test do CI consulta) e `liveness` olha só o processo. Só `health` e `info` são expostos; o restante do Actuator não responde pela web.
- **ID de correlação**: toda requisição ganha um `X-Request-Id` — o do cliente, se vier em formato seguro, ou um UUID novo. Ele aparece no cabeçalho da resposta, no corpo dos erros e em cada linha de log da requisição.
- **Métricas locais**: com `docker compose --profile observability up --build`, um Prometheus raspa `/actuator/prometheus` (exposto só no perfil dev) e um Grafana sobe com dashboard provisionado por arquivo — latência p95 e taxa de erro por rota, heap da JVM, pool de conexões, uptime e métricas de negócio (transações criadas, e-mails enviados). Grafana em `http://localhost:3000` (admin/admin, só local). Em produção o endpoint não existe: expor métrica desfaria a decisão de só abrir `health`/`info` e um coletor externo manteria a instância gratuita acordada — ver o [ADR 0007](docs/adr/0007-observabilidade-local.md).
- **Logs**: uma linha por requisição com método, caminho (sem query string), status e duração — nunca corpo, senha ou token. Localmente o formato é texto legível; em produção, JSON estruturado (ECS), com o `requestId` como campo pesquisável.

## Testes e CI

```bash
./mvnw test     # testes unitários
./mvnw verify   # unitários + integração (Testcontainers) + cobertura JaCoCo
```

São 378 testes unitários cobrindo services, parser de CSV, filtros de segurança e observabilidade, com relógio injetável nos testes que dependem de data. Os 25 testes de integração sobem um PostgreSQL real via Testcontainers e validam a aplicação inteira, incluindo as migrations. O relatório de cobertura do JaCoCo sai em `target/site/jacoco`.

**Contrato da API.** O OpenAPI gerado pelo springdoc tem snapshot versionado em [`docs/openapi.json`](docs/openapi.json): o teste de integração `OpenApiContractIT` reprova se o contrato gerado divergir do arquivo, e valida as respostas reais das rotas principais (login, transações paginadas, os três relatórios e o formato de erro) contra o schema publicado. No CI, um job com o [oasdiff](https://github.com/oasdiff/oasdiff) compara o snapshot novo com o da base e reprova mudança incompatível (rota removida, campo renomeado, tipo alterado). Mudança de contrato intencional regenera o snapshot com `./mvnw verify -Dit.test=OpenApiContractIT -Dopenapi.snapshot.update=true` e o diff do arquivo entra na revisão — ver [ADR 0008](docs/adr/0008-contrato-openapi-snapshot.md).

**Carga com k6.** O script em [`load/`](load/README.md) imita o uso real (leitura predominante, escrita pequena, um login só no setup) contra a stack local ou do CI — nunca contra produção, e o próprio script recusa URL de produção. Perfil `smoke` curto para o CI e perfil `carga` manual; os limites de latência entram depois da primeira linha de base medida, registrada no README da pasta.

O CI (GitHub Actions) roda a cada push e pull request com quatro jobs: testes unitários e de integração, quebra de contrato (oasdiff), build da imagem Docker e um smoke test que sobe o `docker-compose` de verdade e espera o readiness responder. Depois dos testes, a análise de qualidade roda no [SonarQube Cloud](https://sonarcloud.io/dashboard?id=LucasViana130_Fintrack), com a cobertura do JaCoCo e quality gate travando o CI. O deploy no Render é automático a cada push na `main`.

## Decisões técnicas

As decisões de arquitetura estão registradas como ADRs em [`docs/adr/`](docs/adr/README.md), com contexto, alternativas consideradas e trade-offs. As principais:

- [**Recorrentes geradas na leitura, sem agendador**](docs/adr/0001-geracao-preguicosa-de-recorrentes.md) — a instância gratuita hiberna, então a geração é preguiçosa e idempotente, com trava única no banco por regra e mês.
- [**Refresh token opaco com hash e família**](docs/adr/0002-refresh-token-opaco-com-familia.md) — acesso de 15 minutos, refresh de 7 dias guardado só como hash, rotação a cada uso e reuso derrubando a sessão inteira.
- [**Cookie `httpOnly` same-origin**](docs/adr/0003-cookie-httponly-same-origin.md) — depois de o Safari descartar o cookie cross-site, a autenticação passou pelo domínio do frontend via rewrite da Vercel.
- [**Rate limit em memória**](docs/adr/0004-rate-limit-em-memoria.md) — janela deslizante por IP nos endpoints de autenticação, sem infraestrutura extra para uma instância só.
- [**Parser de CSV próprio**](docs/adr/0005-parser-csv-proprio.md) — escrito para o extrato brasileiro, com prévia linha a linha e confirmação tudo ou nada.
- [**Saldo calculado, sem campo próprio**](docs/adr/0006-saldo-calculado.md) — derivado de transações e transferências na leitura; transferência tem tabela própria e não entra nos relatórios.
- [**Observabilidade local, produção fechada**](docs/adr/0007-observabilidade-local.md) — Prometheus e Grafana provisionados na stack local; em produção o Actuator continua só com `health`/`info`.
- [**Contrato travado pelo OpenAPI, sem Pact**](docs/adr/0008-contrato-openapi-snapshot.md) — snapshot versionado, quebra detectada no CI com oasdiff e resposta real validada contra o schema.
- [**Compartilhamento de uma conta**](docs/adr/0009-compartilhamento-de-conta.md) — convite por e-mail com papel de leitor ou editor numa conta específica, autoria separada de visibilidade e totais pessoais sem misturar o dinheiro conjunto.

**Schema versionado com Flyway.** Toda mudança de banco é uma migration numerada e imutável; o Hibernate só valida. Isso torna o estado do banco reproduzível em qualquer ambiente e o histórico do schema legível no repositório.

**Tipo de conta e categoria imutável.** Depois de criada, uma conta não muda de tipo (corrente para cartão, por exemplo) e uma categoria não muda de receita para despesa. Permitir a troca reescreveria o significado de todo o histórico ligado a ela; quem precisa de outro tipo cria uma nova.

## Estrutura

```
src/main/java/com/projeto/fintrack
├── config         configuração (segurança, CORS, relógio)
├── controller     endpoints REST
├── domain         entidades, enums e exceções de domínio
├── dto            objetos de requisição e resposta
├── handler        tratamento central de erros
├── mapper         conversão entidade ↔ DTO (MapStruct)
├── observability  filtro de ID de correlação
├── repository     consultas JPA
├── security       filtro JWT e rate limit de autenticação
└── service        regras de negócio

src/main/resources
├── application*.yml   configuração comum e por perfil
└── db/migration      migrations do Flyway (V1 a V16)
```
