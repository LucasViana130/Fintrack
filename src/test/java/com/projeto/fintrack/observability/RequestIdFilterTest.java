package com.projeto.fintrack.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * O ID de correlação precisa estar presente durante toda a requisição
 * (no MDC, para sair em cada log) e na resposta (no cabeçalho), e não
 * pode vazar para a próxima requisição que reusar a mesma thread.
 */
class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @AfterEach
    void clearMdc() {
        // Se algum teste falhar no meio, não deixar resíduo para os outros.
        MDC.clear();
    }

    @Test
    @DisplayName("sem cabeçalho, gera um UUID e o expõe no MDC e na resposta")
    void doFilter_withoutHeader_generatesUuid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();

        filter.doFilter(request, response, capturingChain(mdcDuringChain));

        String header = response.getHeader(RequestIdFilter.HEADER);
        assertThat(header).isNotBlank();
        // UUID válido: é o formato que geramos quando ninguém mandou um ID.
        assertThat(UUID.fromString(header)).isNotNull();
        assertThat(mdcDuringChain.get()).isEqualTo(header);
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    @DisplayName("cabeçalho válido é reaproveitado como veio")
    void doFilter_withValidHeader_reusesIt() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/transactions");
        request.addHeader(RequestIdFilter.HEADER, "cliente-abc-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> mdcDuringChain = new AtomicReference<>();

        filter.doFilter(request, response, capturingChain(mdcDuringChain));

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isEqualTo("cliente-abc-123");
        assertThat(mdcDuringChain.get()).isEqualTo("cliente-abc-123");
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    @DisplayName("cabeçalho fora do formato seguro é trocado por um UUID novo")
    void doFilter_withInvalidHeader_replacesIt() throws Exception {
        // Espaço, quebra de linha e texto longo demais são os casos que
        // importam: o valor vai para o log, então aceitar texto livre
        // permitiria injetar linhas falsas (log injection).
        String[] invalidIds = {
                "com espaco",
                "linha1\nlinha2",
                "a".repeat(65),
                "com_underscore",
                ""
        };

        for (String invalidId : invalidIds) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts");
            request.addHeader(RequestIdFilter.HEADER, invalidId);
            MockHttpServletResponse response = new MockHttpServletResponse();
            AtomicReference<String> mdcDuringChain = new AtomicReference<>();

            filter.doFilter(request, response, capturingChain(mdcDuringChain));

            String header = response.getHeader(RequestIdFilter.HEADER);
            assertThat(header).isNotEqualTo(invalidId);
            assertThat(UUID.fromString(header)).isNotNull();
            assertThat(mdcDuringChain.get()).isEqualTo(header);
            assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
        }
    }

    @Test
    @DisplayName("mesmo com exceção na cadeia, o MDC é limpo e o cabeçalho já foi")
    void doFilter_whenChainThrows_clearsMdcAndKeepsHeader() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/accounts");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain failingChain = (req, res) -> {
            throw new ServletException("falha simulada");
        };

        assertThatThrownBy(() -> filter.doFilter(request, response, failingChain))
                .isInstanceOf(ServletException.class);

        assertThat(response.getHeader(RequestIdFilter.HEADER)).isNotBlank();
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    // Cadeia falsa que só registra o que estava no MDC enquanto a
    // requisição era processada — é esse valor que sai nos logs.
    private FilterChain capturingChain(AtomicReference<String> mdcDuringChain) {
        return (req, res) -> mdcDuringChain.set(MDC.get(RequestIdFilter.MDC_KEY));
    }

    @Test
    @DisplayName("token do convite no caminho é mascarado no log")
    void maskSensitivePath_shareInviteToken_masked() {
        assertThat(RequestIdFilter.maskSensitivePath("/api/share-invites/abc123"))
                .isEqualTo("/api/share-invites/***");
        assertThat(RequestIdFilter.maskSensitivePath("/api/share-invites/abc123/accept"))
                .isEqualTo("/api/share-invites/***/accept");
        // Pendentes não carregam segredo e o resto da API não muda.
        assertThat(RequestIdFilter.maskSensitivePath("/api/share-invites/pending"))
                .isEqualTo("/api/share-invites/pending");
        assertThat(RequestIdFilter.maskSensitivePath("/api/accounts/10/shares"))
                .isEqualTo("/api/accounts/10/shares");
    }
}
