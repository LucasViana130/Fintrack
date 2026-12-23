package com.projeto.fintrack.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O limite precisa deixar o uso normal passar, barrar o abuso com 429
 * e liberar sozinho quando a janela desliza. O relógio é controlável
 * para o teste não depender de esperar minutos de verdade.
 */
class AuthRateLimitFilterTest {

    // Relógio que o teste avança na mão, em vez de esperar o tempo real.
    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-12T12:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("America/Sao_Paulo");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private final MutableClock clock = new MutableClock();
    private final AtomicInteger chainCalls = new AtomicInteger();
    private final FilterChain chain = (req, res) -> chainCalls.incrementAndGet();

    // Limites pequenos para o teste: 3 logins, 2 cadastros, 2
    // renovações de sessão, 2 pedidos de recuperação, 2 redefinições,
    // 2 prévias de convite e 2 aceites de convite em 5 minutos.
    private AuthRateLimitFilter filter() {
        // Mesmo mapper que o Spring autoconfigura na aplicação (com o
        // módulo de datas, para o timestamp do ErrorResponse).
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        return new AuthRateLimitFilter(clock, mapper, 3, 2, 2, 2, 2, 2, 2, 5);
    }

    private MockHttpServletResponse post(AuthRateLimitFilter filter, String path, String ip)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", path);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    @DisplayName("permite até o limite e bloqueia a tentativa seguinte com 429 e Retry-After")
    void doFilter_upToLimit_passes_thenBlocks() throws Exception {
        AuthRateLimitFilter filter = filter();

        for (int i = 0; i < 3; i++) {
            assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                    .isEqualTo(200);
        }
        MockHttpServletResponse blocked = post(filter, "/api/auth/login", "203.0.113.10");

        assertThat(blocked.getStatus()).isEqualTo(429);
        // A tentativa mais antiga foi agora: faltam ~5 minutos (300s).
        assertThat(Integer.parseInt(blocked.getHeader("Retry-After")))
                .isBetween(290, 301);
        // Corpo no formato de erro de sempre, com mensagem em português.
        assertThat(blocked.getContentAsString())
                .contains("\"status\":429")
                .contains("Muitas tentativas");
        // A requisição bloqueada nem chega ao controller.
        assertThat(chainCalls.get()).isEqualTo(3);
    }

    @Test
    @DisplayName("libera de novo quando a janela desliza")
    void doFilter_afterWindow_passesAgain() throws Exception {
        AuthRateLimitFilter filter = filter();
        for (int i = 0; i < 3; i++) {
            post(filter, "/api/auth/login", "203.0.113.10");
        }
        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(429);

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("IPs diferentes não se afetam")
    void doFilter_differentIps_independent() throws Exception {
        AuthRateLimitFilter filter = filter();
        for (int i = 0; i < 3; i++) {
            post(filter, "/api/auth/login", "203.0.113.10");
        }

        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(429);
        assertThat(post(filter, "/api/auth/login", "198.51.100.7").getStatus())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("login e cadastro têm contadores separados")
    void doFilter_loginAndRegister_independentCounters() throws Exception {
        AuthRateLimitFilter filter = filter();
        for (int i = 0; i < 3; i++) {
            post(filter, "/api/auth/login", "203.0.113.10");
        }
        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(429);

        // Cadastro do mesmo IP continua liberado até o limite dele (2).
        assertThat(post(filter, "/api/auth/register", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/register", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/register", "203.0.113.10").getStatus())
                .isEqualTo(429);
    }

    @Test
    @DisplayName("renovação de sessão tem limite próprio, separado do login")
    void doFilter_refresh_hasOwnLimit() throws Exception {
        AuthRateLimitFilter filter = filter();

        // Estourar o login não bloqueia o refresh: quem está logado
        // renova a sessão mesmo com o login limitado.
        for (int i = 0; i < 3; i++) {
            post(filter, "/api/auth/login", "203.0.113.10");
        }
        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(429);

        assertThat(post(filter, "/api/auth/refresh", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/refresh", "203.0.113.10").getStatus())
                .isEqualTo(200);
        // Mas o refresh também tem teto: testar refresh token roubado
        // em massa toma 429.
        assertThat(post(filter, "/api/auth/refresh", "203.0.113.10").getStatus())
                .isEqualTo(429);
    }

    @Test
    @DisplayName("recuperação de senha tem limites próprios e apertados")
    void doFilter_passwordReset_hasOwnLimits() throws Exception {
        AuthRateLimitFilter filter = filter();

        // Pedir o link dispara e-mail: o teto chega rápido.
        assertThat(post(filter, "/api/auth/forgot-password", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/forgot-password", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/forgot-password", "203.0.113.10").getStatus())
                .isEqualTo(429);

        // A redefinição tem contador separado do pedido: estourar o
        // pedido não impede usar um link já recebido.
        assertThat(post(filter, "/api/auth/reset-password", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/reset-password", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(post(filter, "/api/auth/reset-password", "203.0.113.10").getStatus())
                .isEqualTo(429);
    }

    @Test
    @DisplayName("outras rotas e métodos não são limitados")
    void doFilter_otherRoutes_notLimited() throws Exception {
        AuthRateLimitFilter filter = filter();

        for (int i = 0; i < 10; i++) {
            MockHttpServletRequest request =
                    new MockHttpServletRequest("GET", "/api/accounts");
            request.setRemoteAddr("203.0.113.10");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
        }
        // Nem um GET no caminho do login conta: só o POST autentica.
        MockHttpServletRequest get = new MockHttpServletRequest("GET", "/api/auth/login");
        get.setRemoteAddr("203.0.113.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(get, response, chain);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(chainCalls.get()).isEqualTo(11);
    }

    @Test
    @DisplayName("usa o primeiro IP do X-Forwarded-For como chave")
    void doFilter_forwardedFor_usedAsKey() throws Exception {
        AuthRateLimitFilter filter = filter();

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request =
                    new MockHttpServletRequest("POST", "/api/auth/login");
            // Conexão vinda do proxy; cliente real no cabeçalho.
            request.setRemoteAddr("10.0.0.1");
            request.addHeader("X-Forwarded-For", "203.0.113.99, 10.0.0.1");
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
        }

        // Mesmo cliente pelo cabeçalho: bloqueado, mesmo com a conexão
        // vindo de outro endereço de proxy.
        MockHttpServletRequest blocked =
                new MockHttpServletRequest("POST", "/api/auth/login");
        blocked.setRemoteAddr("10.0.0.2");
        blocked.addHeader("X-Forwarded-For", "203.0.113.99");
        MockHttpServletResponse blockedResponse = new MockHttpServletResponse();
        filter.doFilter(blocked, blockedResponse, chain);
        assertThat(blockedResponse.getStatus()).isEqualTo(429);

        // Outro cliente atrás do mesmo proxy: liberado.
        MockHttpServletRequest other =
                new MockHttpServletRequest("POST", "/api/auth/login");
        other.setRemoteAddr("10.0.0.1");
        other.addHeader("X-Forwarded-For", "198.51.100.50");
        MockHttpServletResponse otherResponse = new MockHttpServletResponse();
        filter.doFilter(other, otherResponse, chain);
        assertThat(otherResponse.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("X-Forwarded-For inválido é ignorado e vale o IP da conexão")
    void doFilter_invalidForwardedFor_fallsBackToRemoteAddr() throws Exception {
        AuthRateLimitFilter filter = filter();

        for (int i = 0; i < 3; i++) {
            MockHttpServletRequest request =
                    new MockHttpServletRequest("POST", "/api/auth/login");
            request.setRemoteAddr("203.0.113.10");
            // Texto livre não pode virar chave: senão trocar o texto a
            // cada tentativa furaria o limite.
            request.addHeader("X-Forwarded-For", "nao-e-ip-" + i);
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, chain);
            assertThat(response.getStatus()).isEqualTo(200);
        }

        assertThat(post(filter, "/api/auth/login", "203.0.113.10").getStatus())
                .isEqualTo(429);
    }

    private MockHttpServletResponse get(AuthRateLimitFilter filter, String path, String ip)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        request.setRemoteAddr(ip);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    @Test
    @DisplayName("prévia do convite é limitada por IP, mesmo trocando o token")
    void doFilter_shareInvitePreview_limitedAcrossTokens() throws Exception {
        AuthRateLimitFilter filter = filter();

        // Cada tentativa com um token diferente: o contador é do
        // balde, não da URI, senão testar tokens em massa furaria o
        // limite trocando o caminho.
        assertThat(get(filter, "/api/share-invites/token-a", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(get(filter, "/api/share-invites/token-b", "203.0.113.10").getStatus())
                .isEqualTo(200);
        assertThat(get(filter, "/api/share-invites/token-c", "203.0.113.10").getStatus())
                .isEqualTo(429);
    }

    @Test
    @DisplayName("aceite do convite pelo link é limitado; pendentes autenticados não")
    void doFilter_shareInviteAccept_limited_pendingNotLimited() throws Exception {
        AuthRateLimitFilter filter = filter();

        assertThat(post(filter, "/api/share-invites/token-a/accept", "203.0.113.10")
                .getStatus()).isEqualTo(200);
        assertThat(post(filter, "/api/share-invites/token-b/accept", "203.0.113.10")
                .getStatus()).isEqualTo(200);
        assertThat(post(filter, "/api/share-invites/token-c/accept", "203.0.113.10")
                .getStatus()).isEqualTo(429);

        // Lista de pendentes e aceite dentro do app exigem sessão:
        // fora do limite, como o resto da API autenticada.
        for (int i = 0; i < 5; i++) {
            assertThat(get(filter, "/api/share-invites/pending", "203.0.113.10")
                    .getStatus()).isEqualTo(200);
            assertThat(post(filter, "/api/share-invites/pending/7/accept", "203.0.113.10")
                    .getStatus()).isEqualTo(200);
        }
    }
}
