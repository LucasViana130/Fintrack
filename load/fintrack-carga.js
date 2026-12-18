// Teste de carga do FinTrack com k6 (Fase 4 do plano "pleno").
//
// O que este script mede: o comportamento da API sob uso parecido com o
// real — leitura predominante (listar transações, os três relatórios e
// listar contas) com uma escrita pequena e constante (criar transação
// em ~10% das iterações). Ele NÃO é um martelo genérico nem um teste de
// inserção em massa.
//
// Onde ele pode rodar: SOMENTE contra a stack descartável local ou do
// CI (docker compose). Nunca contra produção: a API roda no Render Free,
// que hiberna e tem recurso limitado — martelar produção mediria o plano
// gratuito, não o código, e ainda derrubaria o serviço para uso real.
// A trava logo abaixo recusa os domínios de produção antes de qualquer
// requisição.
//
// Como rodar (detalhes em load/README.md):
//   k6 run -e PERFIL=smoke load/fintrack-carga.js
//   k6 run -e PERFIL=carga load/fintrack-carga.js

import http from 'k6/http';
import { check, fail, sleep } from 'k6';

// ---------------------------------------------------------------------------
// Configuração vinda do ambiente (-e NOME=valor na linha de comando do k6)
// ---------------------------------------------------------------------------

// Endereço da API. O padrão é a stack local do docker compose; no CI o
// workflow passa o mesmo valor explicitamente.
const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8080').replace(/\/+$/, '');

// Perfil de carga: "smoke" (curto, para o CI) ou "carga" (maior, só
// manual). Qualquer outro valor é erro de digitação e deve parar aqui,
// em vez de rodar um perfil silenciosamente diferente do pedido.
const PERFIL = (__ENV.PERFIL || 'smoke').toLowerCase();
if (PERFIL !== 'smoke' && PERFIL !== 'carga') {
  throw new Error(
    `PERFIL inválido: "${PERFIL}". Use PERFIL=smoke ou PERFIL=carga.`,
  );
}

// Trava anti-produção: se a BASE_URL apontar para o Render (API) ou para
// a Vercel (site), o script para na inicialização, antes de registrar
// usuário ou disparar qualquer carga. É uma proteção contra o erro mais
// fácil de cometer aqui: copiar a URL de produção para "testar rapidinho".
const baseUrlMinuscula = BASE_URL.toLowerCase();
if (
  baseUrlMinuscula.includes('onrender.com') ||
  baseUrlMinuscula.includes('vercel.app')
) {
  throw new Error(
    `BASE_URL recusada: "${BASE_URL}" aponta para produção. ` +
      'O teste de carga roda só contra a stack local/CI descartável ' +
      '(ex.: http://localhost:8080), nunca contra Render/Vercel.',
  );
}

// ---------------------------------------------------------------------------
// Perfis e thresholds
// ---------------------------------------------------------------------------

// Os dois perfis executam o MESMO cenário (a função default abaixo); o que
// muda é quantos usuários virtuais (VUs) e por quanto tempo:
// - smoke: 5 VUs por 1 minuto. Curto o bastante para o CI provar que o
//   script e a stack funcionam sem pesar a pipeline.
// - carga: sobe até 50 VUs, segura ~3 minutos no pico e desce. É o perfil
//   manual, para quando se quer um número de verdade. O total (~5 min)
//   cabe com folga na validade do token de acesso (15 min), que é obtido
//   uma única vez no setup() e reutilizado por todos os VUs.
const PERFIS = {
  smoke: {
    executor: 'constant-vus',
    vus: 5,
    duration: '1m',
  },
  carga: {
    executor: 'ramping-vus',
    startVUs: 0,
    stages: [
      { duration: '1m', target: 20 },
      { duration: '3m', target: 50 },
      { duration: '1m', target: 0 },
    ],
    gracefulRampDown: '10s',
  },
};

export const options = {
  scenarios: {
    [PERFIL]: PERFIS[PERFIL],
  },

  // Thresholds honestos: nesta primeira versão só entram limites de
  // sanidade que não dependem de linha de base — praticamente nenhuma
  // requisição pode falhar e praticamente todo check precisa passar.
  //
  // Latência NÃO tem limite aqui de propósito. O p95 por rota é medido e
  // reportado (ver summaryTrendStats e as tags "rota" em cada requisição),
  // mas o teto só entra depois da primeira rodada estabelecer a linha de
  // base, um pouco acima do observado. Limite inventado antes de medir só
  // gera vermelho sem significado.
  thresholds: {
    http_req_failed: ['rate<0.01'],
    checks: ['rate>0.99'],
  },

  // Faz o resumo final do k6 mostrar p90/p95/p99 (além de média/mín/máx),
  // inclusive quebrados por rota graças às tags. É desse resumo — e do
  // JSON exportado com --summary-export no CI — que sai a linha de base
  // registrada em load/README.md.
  summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

// ---------------------------------------------------------------------------
// Funções auxiliares
// ---------------------------------------------------------------------------

// Formata uma data como "yyyy-MM-dd", o formato que a API espera nos
// campos de data e nos parâmetros startDate/endDate dos relatórios.
function formatarData(data) {
  return data.toISOString().slice(0, 10);
}

// Devolve a data de N dias atrás. As transações da massa e da escrita usam
// sempre datas passadas porque a API recusa data futura (@PastOrPresent) —
// e usar "ontem" como referência mais recente evita o desencontro de fuso
// entre o relógio UTC do k6 e o fuso da aplicação (America/Sao_Paulo),
// que perto da meia-noite poderia gerar uma data "de amanhã" para o servidor.
function diasAtras(dias) {
  const data = new Date();
  data.setUTCDate(data.getUTCDate() - dias);
  return data;
}

// Monta os parâmetros de uma requisição autenticada. A tag "rota" é o que
// permite ao resumo do k6 separar a latência (p95 etc.) por endpoint, em
// vez de misturar tudo num número só.
function parametros(token, rota) {
  return {
    headers: {
      Authorization: `Bearer ${token}`,
      'Content-Type': 'application/json',
    },
    tags: { rota },
  };
}

// No setup(), qualquer resposta inesperada invalida o teste inteiro:
// seguir com massa incompleta produziria números sem significado. Por isso
// aqui a gente para com fail() mostrando status e corpo, em vez de só
// registrar um check reprovado e continuar.
function exigirStatus(resposta, esperado, passo) {
  if (resposta.status !== esperado) {
    fail(
      `Setup falhou em "${passo}": esperado HTTP ${esperado}, ` +
        `veio HTTP ${resposta.status}. Corpo: ${resposta.body}`,
    );
  }
}

// ---------------------------------------------------------------------------
// Setup: roda UMA única vez, antes dos usuários virtuais
// ---------------------------------------------------------------------------

// Registra um usuário de carga descartável, faz login uma única vez, cria
// uma conta e uma massa de 60 transações espalhadas pelos últimos meses.
// Um login só também respeita o rate limit de autenticação (40 tentativas
// a cada 5 minutos no login): os VUs reutilizam o token devolvido daqui,
// em vez de cada um logar por conta própria e estourar o limite.
export function setup() {
  // E-mail único por rodada: a stack local pode já ter usuários de rodadas
  // anteriores, e o cadastro recusa e-mail repetido. O domínio é fictício;
  // nenhum e-mail de verdade é enviado para ele.
  const email =
    `carga-${Date.now()}-${Math.floor(Math.random() * 1e9)}@exemplo.com`;
  // Senha descartável, só para este usuário de teste na stack local/CI.
  // Não é credencial de nenhuma conta real e não deve ser reutilizada fora
  // daqui.
  const senha = 'CargaFinTrack123!';
  const cabecalhoJson = { headers: { 'Content-Type': 'application/json' } };

  const registro = http.post(
    `${BASE_URL}/api/auth/register`,
    JSON.stringify({ name: 'Usuário de carga', email, password: senha }),
    { ...cabecalhoJson, tags: { rota: 'POST /api/auth/register (setup)' } },
  );
  exigirStatus(registro, 201, 'registrar usuário de carga');

  const login = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ email, password: senha }),
    { ...cabecalhoJson, tags: { rota: 'POST /api/auth/login (setup)' } },
  );
  exigirStatus(login, 200, 'login do usuário de carga');
  const token = login.json('token');
  if (!token) {
    fail('Setup falhou: a resposta do login não trouxe o token de acesso.');
  }

  // Uma conta para receber a massa de transações.
  const conta = http.post(
    `${BASE_URL}/api/accounts`,
    JSON.stringify({
      name: 'Conta de carga',
      type: 'CHECKING',
      description: 'Conta criada pelo teste de carga (stack descartável)',
    }),
    parametros(token, 'POST /api/accounts (setup)'),
  );
  exigirStatus(conta, 201, 'criar conta de carga');
  const accountId = conta.json('id');

  // Categorias padrão: a API exige que o tipo da transação combine com o
  // tipo da categoria, então pegamos uma de receita e uma de despesa das
  // que já vêm semeadas no banco (isDefault), sem criar categoria nova.
  const categorias = http.get(
    `${BASE_URL}/api/categories`,
    parametros(token, 'GET /api/categories (setup)'),
  );
  exigirStatus(categorias, 200, 'listar categorias');
  const listaCategorias = categorias.json();
  const categoriaReceita = listaCategorias.find(
    (categoria) => categoria.type === 'INCOME' && categoria.isDefault,
  );
  const categoriaDespesa = listaCategorias.find(
    (categoria) => categoria.type === 'EXPENSE' && categoria.isDefault,
  );
  if (!categoriaReceita || !categoriaDespesa) {
    fail(
      'Setup falhou: não encontrei categoria padrão de receita e de ' +
        'despesa em GET /api/categories.',
    );
  }

  // Massa de 60 transações: uma receita a cada cinco lançamentos e despesa
  // nos demais, com datas recuando de 2 em 2 dias (cerca de 4 meses de
  // histórico). Assim a listagem paginada tem páginas de verdade e os
  // relatórios mensais/por categoria/evolução têm o que agregar, em vez de
  // medirmos consultas sobre tabelas vazias.
  for (let i = 0; i < 60; i++) {
    const receita = i % 5 === 0;
    const transacao = http.post(
      `${BASE_URL}/api/transactions`,
      JSON.stringify({
        accountId,
        categoryId: receita ? categoriaReceita.id : categoriaDespesa.id,
        type: receita ? 'INCOME' : 'EXPENSE',
        amount: receita ? 3500 : 25 + (i % 10) * 7.5,
        description: `Transação de massa de carga ${i + 1}`,
        date: formatarData(diasAtras(1 + i * 2)),
      }),
      parametros(token, 'POST /api/transactions (setup)'),
    );
    exigirStatus(transacao, 201, `criar transação de massa ${i + 1}/60`);
  }

  // O que a função default precisa saber: o token (reutilizado por todos
  // os VUs), os ids para a escrita ocasional e o período dos relatórios.
  // O mês do resumo mensal é o de "ontem" pelo mesmo motivo de fuso
  // explicado em diasAtras(); o período por categoria cobre ~6 meses.
  const referencia = diasAtras(1);
  return {
    token,
    accountId,
    categoriaDespesaId: categoriaDespesa.id,
    ano: referencia.getUTCFullYear(),
    mes: referencia.getUTCMonth() + 1,
    inicioPeriodo: formatarData(diasAtras(180)),
    fimPeriodo: formatarData(referencia),
  };
}

// ---------------------------------------------------------------------------
// Cenário: executado repetidamente por cada usuário virtual
// ---------------------------------------------------------------------------

// Cada iteração imita uma abertura do painel: as cinco leituras que a tela
// faz (transações paginadas, os três relatórios e as contas) e, em ~10%
// das iterações, a criação de uma transação — escrita pequena e constante,
// para medir o caminho de escrita sem transformar o teste em inserção.
export default function (dados) {
  const { token } = dados;

  const transacoes = http.get(
    `${BASE_URL}/api/transactions?page=0&size=20`,
    parametros(token, 'GET /api/transactions'),
  );
  check(transacoes, {
    'GET /api/transactions responde 200': (r) => r.status === 200,
  });

  // Parâmetros reais do ReportController: year e month são obrigatórios.
  const resumoMensal = http.get(
    `${BASE_URL}/api/reports/monthly-summary?year=${dados.ano}&month=${dados.mes}`,
    parametros(token, 'GET /api/reports/monthly-summary'),
  );
  check(resumoMensal, {
    'GET /api/reports/monthly-summary responde 200': (r) => r.status === 200,
  });

  // startDate e endDate também são obrigatórios neste relatório.
  const despesasPorCategoria = http.get(
    `${BASE_URL}/api/reports/expenses-by-category` +
      `?startDate=${dados.inicioPeriodo}&endDate=${dados.fimPeriodo}`,
    parametros(token, 'GET /api/reports/expenses-by-category'),
  );
  check(despesasPorCategoria, {
    'GET /api/reports/expenses-by-category responde 200': (r) =>
      r.status === 200,
  });

  const evolucaoSaldo = http.get(
    `${BASE_URL}/api/reports/balance-evolution`,
    parametros(token, 'GET /api/reports/balance-evolution'),
  );
  check(evolucaoSaldo, {
    'GET /api/reports/balance-evolution responde 200': (r) => r.status === 200,
  });

  const contas = http.get(
    `${BASE_URL}/api/accounts`,
    parametros(token, 'GET /api/accounts'),
  );
  check(contas, {
    'GET /api/accounts responde 200': (r) => r.status === 200,
  });

  // Escrita ocasional (~10% das iterações): uma despesa pequena com data
  // recente. O valor varia com VU/iteração só para os lançamentos não
  // serem todos idênticos.
  if (Math.random() < 0.1) {
    const criada = http.post(
      `${BASE_URL}/api/transactions`,
      JSON.stringify({
        accountId: dados.accountId,
        categoryId: dados.categoriaDespesaId,
        type: 'EXPENSE',
        amount: 10 + ((__VU + __ITER) % 20),
        description: 'Transação criada durante o teste de carga',
        date: formatarData(diasAtras(1 + (__ITER % 28))),
      }),
      parametros(token, 'POST /api/transactions'),
    );
    check(criada, {
      'POST /api/transactions responde 201': (r) => r.status === 201,
    });
  }

  // Pausa de "pensamento" entre iterações: sem ela, cada VU dispararia
  // requisições em rajada contínua, que não parece com uso de verdade e
  // mede mais o gerador de carga do que a API.
  sleep(1);
}
