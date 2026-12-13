<div align="center">

# 💳 FinTrack API

### Backend — API REST de Controle Financeiro Pessoal

[![Java](https://img.shields.io/badge/Java-17-orange?style=flat-square&logo=openjdk)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.4-brightgreen?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-blue?style=flat-square&logo=postgresql)](https://www.postgresql.org/)
[![Railway](https://img.shields.io/badge/Deploy-Railway-purple?style=flat-square&logo=railway)](https://railway.app)

**[🌐 Aplicação Completa](https://fintrack-web-rosy.vercel.app/)** •
**[📖 Swagger UI](https://fintrack-production-39f1.up.railway.app/swagger-ui.html)** •
**[💻 Repositório Frontend](https://github.com/LucasViana130/fintrack-web)**

</div>

---

## 📌 Sobre o projeto

O **FinTrack API** é o backend de um sistema completo de controle financeiro pessoal. Ele expõe uma API REST segura que permite ao usuário gerenciar contas bancárias, registrar receitas e despesas, categorizar transações e visualizar relatórios financeiros detalhados.

> Este projeto é a camada de **backend**. O frontend React que consome esta API está em [fintrack-web](https://github.com/LucasViana130/fintrack-web).

### Problema que resolve

A maioria das pessoas não tem visibilidade real sobre para onde vai seu dinheiro. O FinTrack resolve isso oferecendo:

- Controle centralizado de múltiplas contas bancárias
- Categorização de gastos com categorias padrão + personalizadas
- Relatórios mensais com total de receitas, despesas e saldo
- Análise de gastos por categoria com percentuais
- Evolução financeira dos últimos 12 meses

---

## 🏗️ Arquitetura

```
Cliente (Frontend / Postman)
        │
        ▼
┌─────────────────────┐
│  Spring Security    │  ← Valida token JWT em toda requisição
│  JwtFilter          │
└────────┬────────────┘
         │
         ▼
┌─────────────────────┐
│    Controllers      │  ← Recebe HTTP, valida campos (@Valid)
└────────┬────────────┘
         │
         ▼
┌─────────────────────┐
│     Services        │  ← Regras de negócio, validações de domínio
└────────┬────────────┘
         │
         ▼
┌─────────────────────┐
│    Repositories     │  ← Spring Data JPA + Criteria API
└────────┬────────────┘
         │
         ▼
┌─────────────────────┐
│    PostgreSQL       │  ← Tabelas versionadas com Flyway
└─────────────────────┘
```

---

## 🛠️ Stack de tecnologias

| Tecnologia | Versão | Função |
|---|---|---|
| Java | 17 LTS | Linguagem principal |
| Spring Boot | 3.4.x | Framework web e configuração |
| Spring Security | 6.4 | Autenticação e autorização |
| Spring Data JPA | 3.4 | Abstração do banco de dados |
| PostgreSQL | 16 | Banco de dados relacional |
| Flyway | 10.x | Versionamento de banco de dados |
| JWT (auth0) | 4.4 | Tokens de autenticação stateless |
| MapStruct | 1.6.3 | Conversão Entity ↔ DTO |
| Lombok | 1.18 | Redução de código boilerplate |
| Swagger/OpenAPI | 3.0 | Documentação interativa da API |

---

## 📋 Endpoints da API

### 🔐 Autenticação (público)

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `POST` | `/api/auth/register` | Cadastrar novo usuário |
| `POST` | `/api/auth/login` | Login e obtenção dos tokens de acesso e refresh |
| `POST` | `/api/auth/refresh` | Renovar a sessão com o refresh token (rotação) |
| `POST` | `/api/auth/logout` | Encerrar a sessão revogando o refresh token |

### 👤 Usuários

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `GET` | `/api/users/me` | Perfil do usuário autenticado |
| `PUT` | `/api/users/me` | Atualizar nome ou senha |

### 🏦 Contas

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `POST` | `/api/accounts` | Criar conta bancária |
| `GET` | `/api/accounts` | Listar contas com saldo calculado |
| `GET` | `/api/accounts/{id}` | Buscar conta por ID |
| `PUT` | `/api/accounts/{id}` | Editar conta |
| `DELETE` | `/api/accounts/{id}` | Desativar conta (soft delete) |

### 🏷️ Categorias

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `POST` | `/api/categories` | Criar categoria personalizada |
| `GET` | `/api/categories` | Listar padrão + personalizadas |
| `PUT` | `/api/categories/{id}` | Editar categoria |
| `DELETE` | `/api/categories/{id}` | Desativar categoria |

### 💸 Transações

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `POST` | `/api/transactions` | Registrar receita ou despesa |
| `GET` | `/api/transactions` | Listar com filtros e paginação |
| `GET` | `/api/transactions/{id}` | Buscar por ID |
| `PUT` | `/api/transactions/{id}` | Editar transação |
| `DELETE` | `/api/transactions/{id}` | Deletar transação |

**Filtros disponíveis:** `startDate`, `endDate`, `type`, `categoryId`, `accountId`, `page`, `size`

### 📊 Relatórios

| Método | Endpoint | Descrição |
|--------|----------|-----------|
| `GET` | `/api/reports/monthly-summary` | Resumo mensal (receitas, despesas, saldo) |
| `GET` | `/api/reports/expenses-by-category` | Gastos agrupados por categoria com % |
| `GET` | `/api/reports/balance-evolution` | Evolução do saldo nos últimos 12 meses |

---

## ⚙️ Como rodar localmente

### Pré-requisitos

- Docker Desktop (ou Docker Engine + Compose) — é só isso para o caminho recomendado

### 1. Clone o repositório

```bash
git clone https://github.com/LucasViana130/Fintrack.git
cd Fintrack
```

### 2. Configure as variáveis de ambiente

```bash
cp .env.example .env
```

Os valores do exemplo já funcionam para desenvolvimento local. O `.env` nunca é commitado; para gerar um `JWT_SECRET` próprio: `openssl rand -base64 48`.

### 3. Suba banco e API

```bash
docker compose up --build
```

Isso levanta o PostgreSQL 16 e a API (perfil `dev`). O Flyway cria as tabelas e as categorias padrão na primeira execução. Para parar: `Ctrl+C` e depois `docker compose down` (os dados ficam no volume; `down -v` apaga tudo).

### 4. Acesse

- API: `http://localhost:8080`
- Swagger UI: `http://localhost:8080/swagger-ui.html`

O frontend roda separado, com `npm run dev`, no repositório [fintrack-web](https://github.com/LucasViana130/fintrack-web).

> Sem Docker, também dá para rodar com Java 17 e um PostgreSQL local: defina as variáveis do `.env.example` no ambiente e rode `./mvnw spring-boot:run`. Em produção usa-se o perfil `prod` (`SPRING_PROFILES_ACTIVE=prod`), que desliga o Swagger e exige os segredos pelo ambiente.
---

## ❤️ Saúde da API

Endpoints operacionais públicos (sem autenticação), via Spring Boot Actuator. Só estes dois são expostos — os demais endpoints do Actuator ficam desligados:

| Endpoint | O que responde |
|----------|----------------|
| `GET /actuator/health` | Status geral da API e do banco: `{"status":"UP"}` |
| `GET /actuator/health/liveness` | O processo está vivo |
| `GET /actuator/health/readiness` | Pronto para receber tráfego (inclui a conexão com o banco) |
| `GET /actuator/info` | Nome e descrição da aplicação |

```bash
curl http://localhost:8080/actuator/health
# {"status":"UP"}
```

Em produção a resposta é só o status, sem detalhes internos. No perfil `dev`, o health mostra os componentes (banco, disco etc.) para ajudar a depurar.

### Logs e ID de correlação

Toda requisição ganha um ID de correlação: ele volta no cabeçalho `X-Request-Id` da resposta, aparece no corpo dos erros (campo `requestId`) e em cada linha de log gerada durante a requisição. Se algo der errado, informar esse ID basta para achar a requisição exata no log. Quem chama pode mandar o próprio `X-Request-Id` (letras, dígitos e hífen, até 64 caracteres) e ele é reaproveitado; fora desse formato, a API gera um UUID novo. Cada requisição também deixa uma linha de resumo no log com método, caminho, status e duração — sem query string, corpo ou cabeçalhos. Em produção (perfil `prod`) o log sai em JSON estruturado no formato ECS, com o `requestId` como campo pesquisável; localmente continua em texto legível, com o ID entre colchetes.

---

## 🔐 Segurança

- **Autenticação JWT stateless** — token de acesso curto (15 min) assinado com HMAC256
- **Refresh token com rotação** — token opaco de 7 dias, guardado no banco só como hash SHA-256, rotacionado a cada uso; reuso de um token já rotacionado revoga a sessão inteira (sinal de roubo), e logout e troca de senha revogam as sessões
- **Senhas com BCrypt** — nunca armazenadas em texto puro
- **Isolamento de dados** — cada usuário acessa apenas seus próprios recursos
- **404 para recursos alheios** — nunca confirmamos a existência de dados de outros usuários (segurança OWASP)
- **CORS configurado** — apenas origens autorizadas podem consumir a API
- **Rate limit na autenticação** — login e cadastro têm teto de tentativas por IP (padrão: 40 logins e 30 cadastros a cada 5 minutos, contando sucesso e falha); acima disso a API responde `429` com `Retry-After`, sem nem conferir a senha. Ajustável pelas variáveis `AUTH_RATE_LIMIT_LOGIN_MAX`, `AUTH_RATE_LIMIT_REGISTER_MAX` e `AUTH_RATE_LIMIT_WINDOW_MINUTES`

---

## 🗄️ Banco de dados

### Migrations Flyway

| Migration | Descrição |
|-----------|-----------|
| `V1__create_users.sql` | Tabela de usuários |
| `V2__create_accounts.sql` | Tabela de contas financeiras |
| `V3__create_categories.sql` | Tabela de categorias |
| `V4__create_transactions.sql` | Tabela de transações |
| `V5__seed_default_categories.sql` | 14 categorias padrão do sistema |

> ⚠️ Nunca edite uma migration já executada. Para alterações, crie uma nova: `V6__descricao.sql`

---

## 📁 Estrutura de pastas

```
src/main/java/com/projeto/fintrack/
├── config/           → SecurityConfig, CorsConfig, OpenApiConfig
├── controller/       → 6 controllers REST
├── service/          → 7 services com regras de negócio
├── repository/       → 4 repositories + TransactionSpec
├── domain/
│   ├── entity/       → User, Account, Category, Transaction
│   ├── enums/        → AccountType, TransactionType
│   └── exception/    → Exceções de domínio customizadas
├── DTO/
│   ├── request/      → DTOs de entrada com validações
│   └── response/     → DTOs de saída
├── mapper/           → MapStruct (4 mappers)
├── security/         → JwtFilter, UserDetailsService
└── handler/          → GlobalExceptionHandler, ErrorResponse
```

---

## 🚀 Deploy

O backend está hospedado no **Railway** com PostgreSQL gerenciado.

**Variáveis de ambiente necessárias:**

| Variável | Descrição |
|----------|-----------|
| `DB_HOST` | Host do PostgreSQL |
| `DB_PORT` | Porta (5432) |
| `DB_NAME` | Nome do banco |
| `DB_USER` | Usuário do banco |
| `DB_PASSWORD` | Senha do banco |
| `JWT_SECRET` | Secret para assinar tokens |
| `JWT_EXPIRATION` | Expiração do token de acesso em ms (900000 = 15 min) |
| `JWT_REFRESH_EXPIRATION` | Expiração do refresh token em ms (604800000 = 7 dias) |

---

<div align="center">

**[🌐 API em produção](https://fintrack-production-39f1.up.railway.app/swagger-ui.html)** •
**[💻 Ver o Frontend](https://github.com/LucasViana130/fintrack-web)**

</div>
