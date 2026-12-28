package com.projeto.fintrack.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trava os métodos HTTP liberados no CORS.
 *
 * Por que existe: trocar o papel de quem tem acesso a uma conta
 * compartilhada é o primeiro endpoint PATCH da API, e o PATCH não
 * estava na lista de métodos permitidos. O Spring confere o método
 * de toda requisição com Origin contra essa lista e recusa com
 * 403 "Invalid CORS request" antes de chegar ao controller — a
 * troca de papel quebrava na tela sem nenhum erro no backend, e só
 * o E2E de compartilhamento percebeu. Este teste falha na hora se
 * um método usado pela API sair da lista de novo.
 */
class CorsConfigTest {

    @Test
    @DisplayName("CORS libera todos os métodos que a API usa, inclusive PATCH")
    void corsConfiguration_allowsEveryMethodTheApiUses() {
        CorsConfig corsConfig = new CorsConfig();
        ReflectionTestUtils.setField(corsConfig, "allowedOrigins",
                List.of("http://localhost:5173"));
        CorsConfigurationSource source = corsConfig.corsConfigurationSource();

        MockHttpServletRequest request = new MockHttpServletRequest(
                "PATCH", "/api/accounts/1/shares/2");
        request.addHeader("Origin", "http://localhost:5173");
        CorsConfiguration config = source.getCorsConfiguration(request);

        assertThat(config).isNotNull();
        // checkHttpMethod devolve null quando o método não é
        // permitido — é exatamente essa a recusa do Spring.
        for (HttpMethod method : List.of(HttpMethod.GET, HttpMethod.POST,
                HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE)) {
            assertThat(config.checkHttpMethod(method))
                    .as("método %s liberado no CORS", method)
                    .isNotNull();
        }
    }
}
