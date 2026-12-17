# ADR 0007 — Observabilidade local completa, produção fechada

- **Status:** Aceito
- **Data:** 2026-12-17

## Contexto

O Actuator expõe só `health` e `info` pela web, de propósito: os
demais endpoints mostram detalhe interno da aplicação e não têm por
que estar abertos numa API pública, nem atrás da autenticação de
usuário — qualquer conta cadastrada poderia chamá-los.

Ao mesmo tempo, métricas de verdade (latência por rota, taxa de erro,
heap, pool de conexões) são parte de operar um serviço, e o projeto
quer mostrar essa competência sem custo: a produção roda em planos
gratuitos, e a instância da API hiberna após inatividade.

Expor `/actuator/prometheus` em produção desfaria a decisão acima.
Além disso, um coletor externo raspando a API de minuto em minuto
manteria a instância gratuita acordada, queimando as horas do plano
sem nenhum usuário usando o sistema.

## Decisão

Observabilidade completa na stack local, produção continua fechada:

- Dependência `micrometer-registry-prometheus` (versão gerenciada
  pelo Spring Boot) e tags comuns `application`/`environment` em
  todas as métricas.
- `/actuator/prometheus` exposto **só no perfil dev**. O
  `application-prod.yml` reafirma `health,info`, então nenhum ajuste
  futuro no arquivo comum abre métrica em produção por acidente.
- `docker-compose` ganha Prometheus e Grafana (imagens oficiais,
  gratuitas) atrás do profile `observability`, para o `up` comum e
  o smoke test do CI continuarem subindo só banco e API. O dashboard
  é provisionado por arquivo versionado no repositório: latência e
  taxa de erro HTTP por rota, heap da JVM, pool de conexões, uptime
  e as métricas de negócio.
- Duas métricas de negócio via Micrometer, centralizadas em
  `BusinessMetrics`: transações criadas e e-mails enviados. Sem tag
  com dado de usuário, para não explodir cardinalidade nem vazar
  informação no dashboard.

## Alternativas consideradas

- **Métricas em produção com token de gestão separado** e coletor
  gratuito: viável e é o caminho se um dia houver tráfego real, mas
  hoje custa uma conta nova, mais um segredo para gerenciar e as
  horas do plano gratuito com a instância acordada à toa.
- **Só logs estruturados** (o que já existia): suficiente para
  depurar, mas não mostra tendência nem p95; métrica e log respondem
  perguntas diferentes.
- **Grafana Cloud gratuito**: mesma conta nova e o mesmo problema da
  raspagem acordando a instância.

## Consequências

- Quem clona o repositório sobe a stack com
  `docker compose --profile observability up --build` e vê o
  dashboard pronto, sem clique manual de configuração.
- Produção segue sem endpoint de métrica: o monitoramento lá é o
  health check, os logs estruturados com ID de correlação e os
  alertas por e-mail.
- Se o projeto um dia sair do plano gratuito, a evolução natural é
  expor o endpoint em produção protegido por token de gestão
  separado do JWT de usuário — a instrumentação já está pronta, muda
  só a exposição e o coletor.
