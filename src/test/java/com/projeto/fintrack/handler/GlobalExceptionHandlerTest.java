package com.projeto.fintrack.handler;

import com.projeto.fintrack.domain.exception.ForbiddenException;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Testes do tratamento central de erros que ainda não tinham cobertura
 * direta. Por enquanto, o 403 do compartilhamento: quem tem acesso à
 * conta, mas o papel não permite a ação, recebe a mensagem explicando
 * — diferente do 404 de quem não tem acesso nenhum.
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    @DisplayName("ForbiddenException vira 403 com a mensagem da exceção")
    void handleForbidden_forbiddenException_returns403WithMessage() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        given(request.getMethod()).willReturn("PUT");
        given(request.getRequestURI()).willReturn("/api/accounts/10");

        ErrorResponse response = handler.handleForbidden(
                new ForbiddenException("Somente o dono da conta pode realizar esta ação."),
                request);

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.error()).isEqualTo("Forbidden");
        assertThat(response.message())
                .isEqualTo("Somente o dono da conta pode realizar esta ação.");
    }
}
