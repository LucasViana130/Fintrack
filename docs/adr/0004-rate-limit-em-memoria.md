# ADR 0004 — Rate limit em memória nos endpoints de autenticação

- **Status:** Aceito
- **Data:** dezembro de 2026

## Contexto

Login, cadastro e recuperação de senha são os endpoints que um atacante procura: força bruta de senha, criação em massa de contas, enumeração e flood de e-mail de recuperação. Sem limite, a única barreira é o custo do BCrypt — que, ironicamente, também vira vetor de sobrecarga, porque cada tentativa consome CPU de propósito.

O projeto roda numa única instância gratuita, sem Redis nem qualquer infraestrutura compartilhada, e tem custo zero como requisito. A pergunta era quanto de proteção dá para ter sem adicionar peça nova.

## Decisão

Um filtro próprio (`AuthRateLimitFilter`), sem biblioteca nova, com **janela deslizante em memória**:

- Vale só para os endpoints de autenticação: login (40), cadastro (30), refresh (60), pedido de recuperação (5) e redefinição de senha (10) por IP a cada 5 minutos. Limites configuráveis por variável de ambiente. O restante da API já exige token e não é alvo de força bruta.
- Para cada combinação IP + endpoint, guardamos os instantes das tentativas recentes; ao chegar uma nova, as que saíram da janela são descartadas e, se ainda houver demais, a resposta é **429 com `Retry-After`**, antes de qualquer verificação de senha — a tentativa barrada nem chega ao BCrypt.
- **Toda tentativa conta**, sucesso ou falha. Contar só falha exigiria inspecionar o resultado depois da cadeia e abriria brecha para variar o ataque; quem usa normalmente faz poucas tentativas.
- Contadores separados por endpoint: estourar o login não bloqueia o cadastro.
- O IP vem do primeiro endereço do `X-Forwarded-For` quando presente e com formato válido (atrás do proxy do Render, o endereço da conexão é sempre o do proxy); senão, o endereço da conexão. Cabeçalho inválido é ignorado.
- A memória é limitada: cada chave guarda no máximo o número de tentativas do limite, entradas expiradas são limpas no acesso e, acima de 10 mil chaves, uma varredura remove tudo que já expirou.
- O filtro roda logo depois do de ID de correlação e antes da autenticação, para o 429 sair rastreável como qualquer outro erro.
- Os padrões são generosos de propósito: a suíte E2E cria dezenas de usuários do mesmo IP em menos de um minuto. Apertar em produção é só definir as variáveis — o workflow de E2E afrouxa os limites só no CI.

## Alternativas consideradas

- **Redis (ou outro armazenamento compartilhado) com biblioteca de rate limit** (Bucket4j, Resilience4j). É o desenho que escala, mas adiciona infraestrutura e dependência para proteger uma instância só. Sem custo zero garantido e sem necessidade atual, ficou para quando houver mais de uma instância.
- **Rate limit no provedor** (Render/Vercel). Os planos gratuitos não oferecem controle fino por endpoint, e a regra ficaria fora do código e dos testes.
- **CAPTCHA no login/cadastro.** Resolve outro problema (bot versus humano) e cobra atrito de todo usuário legítimo. Pode coexistir um dia; não substitui o limite por IP.
- **Bloqueio por conta após N falhas.** Complementar, mas perigoso sozinho: permite a um atacante trancar a conta da vítima de propósito. O limite por IP ataca a origem sem punir o dono da conta.

## Consequências

Positivas:

- Força bruta e criação em massa ficam limitadas sem infraestrutura nova, sem dependência nova e com testes próprios do filtro.
- A tentativa barrada é barata: não consome BCrypt nem banco.
- Limites ajustáveis por ambiente sem recompilar.

Negativas e trade-offs:

- **O limite é por instância.** Com uma instância, é exato. Se um dia houver várias, cada uma conta separadamente e o limite efetivo multiplica pelo número de instâncias — e um atacante distribuído entre elas ganha folga. Nesse cenário, o caminho é mover a contagem para armazenamento compartilhado; até lá, seria complexidade sem uso.
- Reiniciar a instância zera os contadores. Aceitável: a janela é de minutos e o restart não é controlável pelo atacante.
- Atrás de proxy, confiamos no `X-Forwarded-For` montado pelo Render. Se a API for exposta direto, sem proxy, quem chama pode forjar o cabeçalho e trocar de "IP" a cada tentativa. É uma limitação conhecida do desenho, válida para o deploy atual.
- IPs compartilhados (NAT de operadora, rede de empresa) dividem o mesmo limite. Os padrões generosos mitigam, mas um limite apertado demais puniria usuários legítimos atrás do mesmo endereço.
- Um ataque com IPs forjados em massa ainda pode pressionar a memória dentro da janela; o teto de chaves e a varredura mantêm isso sob controle para o porte atual.
