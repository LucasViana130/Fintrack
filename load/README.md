# Teste de carga (k6)

Teste de carga da API do FinTrack com k6, criado na
Fase 4 do plano "pleno" (testes de carga e de contrato). O script é
[`fintrack-carga.js`](fintrack-carga.js) e o job de CI é
[`.github/workflows/carga.yml`](../.github/workflows/carga.yml).

> **Nunca rode contra produção.** A API em produção roda no Render Free,
> que hiberna e tem recurso limitado: carga lá mediria o plano gratuito,
> não o código, e ainda derrubaria o serviço para uso real. O teste roda
> só contra a stack descartável local ou do CI (`docker compose`). Como
> trava, o script **recusa** qualquer `BASE_URL` que aponte para
> `onrender.com` ou `vercel.app`, antes de fazer qualquer requisição.

## O que o cenário faz

O cenário imita o uso real, em vez de martelar um endpoint qualquer:

1. **Setup (uma única vez):** registra um usuário de carga com e-mail
   único, faz **um** login (respeitando o rate limit de autenticação de
   40 tentativas/5 min — os usuários virtuais reutilizam o token), cria
   uma conta, busca as categorias padrão de receita e despesa e cria uma
   massa de **60 transações** espalhadas pelos últimos ~4 meses.
2. **Leitura predominante** (toda iteração de cada usuário virtual):
   - `GET /api/transactions?page=0&size=20` — listagem paginada;
   - `GET /api/reports/monthly-summary?year=…&month=…` — resumo do mês;
   - `GET /api/reports/expenses-by-category?startDate=…&endDate=…`;
   - `GET /api/reports/balance-evolution`;
   - `GET /api/accounts`.
3. **Escrita pequena:** em ~10% das iterações, um
   `POST /api/transactions` — mede o caminho de escrita sem transformar
   o teste em teste de inserção.

Cada rota tem um `check` de status (200 nas leituras, 201 na escrita) e
uma tag `rota`, para o resumo do k6 separar a latência por endpoint.

## Perfis

O perfil é escolhido pela variável `PERFIL`; o cenário é o mesmo, muda
quantos usuários virtuais (VUs) e por quanto tempo:

| Perfil  | Forma                                   | Para quê                                             |
| ------- | --------------------------------------- | ---------------------------------------------------- |
| `smoke` | 5 VUs constantes por 1 min              | CI: prova que script e stack funcionam, sem pesar    |
| `carga` | sobe até 50 VUs, ~3 min no pico, desce (~5 min no total) | manual: número de verdade, só local/CI descartável |

## Como rodar localmente

Pré-requisitos: Docker (para a stack) e o k6 instalado na máquina
(pacote oficial da Grafana para o seu sistema operacional).

```bash
# 1. Sobe banco e API descartáveis (a partir da raiz do repositório)
cp .env.example .env
docker compose up -d --build

# 2. Espera a API responder (readiness do Actuator)
curl http://localhost:8080/actuator/health/readiness

# 3. Roda o perfil smoke
k6 run -e PERFIL=smoke load/fintrack-carga.js

# 4. Derruba a stack (o -v apaga também o volume do banco de teste)
docker compose down -v
```

Por padrão o script mira `http://localhost:8080`. Para outra stack
descartável (por exemplo, a API em outra porta), passe
`-e BASE_URL=http://localhost:8081` — lembrando que URLs de produção
são recusadas pela trava descrita acima.

### Perfil de carga (manual)

```bash
k6 run -e PERFIL=carga load/fintrack-carga.js
```

São ~5 minutos no total, com pico de 50 usuários virtuais. Rode só
contra a stack local/CI descartável, com a máquina livre de outras
cargas pesadas se quiser um número comparável — o resultado mede a sua
máquina junto com a API. O token do setup vale 15 minutos, então a
duração do perfil cabe com folga sem precisar relogar (o que também
estouraria o rate limit se cada VU logasse por conta própria).

Para guardar o resumo em JSON (o mesmo que o CI guarda como artifact):

```bash
k6 run -e PERFIL=smoke --summary-export=load/resumo-k6.json load/fintrack-carga.js
```

## No CI

O workflow [`.github/workflows/carga.yml`](../.github/workflows/carga.yml)
é separado do CI principal para não pesar toda pipeline. Ele roda:

- **manualmente** (`workflow_dispatch`), com escolha do perfil
  (`smoke` ou `carga`) — é assim que o perfil de carga é executado;
- **em push** apenas quando arquivos de `load/` ou o próprio workflow
  mudam, sempre no perfil `smoke`, para provar que o script continua
  funcionando.

O job sobe a stack com `docker compose` (mesmo caminho do smoke test do
CI principal), espera a API ficar pronta, roda o k6 contra
`http://localhost:8080`, guarda o resumo JSON como artifact
(`resumo-k6`, retenção de 14 dias) e derruba a stack sempre, mesmo em
falha.

## Thresholds: honestos, sem limite inventado

Nesta primeira versão só há thresholds de **sanidade**, que não dependem
de linha de base:

- `http_req_failed`: taxa de erro HTTP **< 1%**;
- `checks`: mais de **99%** dos checks passando.

**Latência não tem limite ainda — de propósito.** O p95 por rota é
medido e reportado no resumo do k6 (procure
`http_req_duration{rota:GET /api/transactions}` e semelhantes), mas o
teto só entra no script **depois** da primeira rodada estabelecer a
linha de base, um pouco acima do valor observado. Limite inventado antes
de medir só gera vermelho sem significado.

## Linha de base

> **Pendente:** a primeira rodada ainda não foi executada. Preencher a
> tabela abaixo após rodar (local e/ou CI), anotando o ambiente — número
> sem contexto é enfeite; com contexto, é evidência. Só depois disso os
> limites de p95 entram nos thresholds do script, em diff próprio.

| Data | Ambiente (local/CI, máquina/runner) | Perfil | p95 transações | p95 relatórios | Taxa de erro | Checks | Observações |
| ---- | ----------------------------------- | ------ | -------------- | -------------- | ------------ | ------ | ----------- |
| _pendente_ | — | — | — | — | — | — | Primeira rodada ainda não executada |

Lembretes ao registrar:

- o número é da **stack local/CI**, nunca de produção — deixe isso
  explícito ao citar o resultado em qualquer lugar;
- runner de CI é máquina compartilhada e varia entre execuções: para
  comparar ao longo do tempo, prefira o mesmo ambiente e o mesmo perfil;
- anote a versão do k6 usada (o workflow fixa a versão; localmente,
  `k6 version`).
