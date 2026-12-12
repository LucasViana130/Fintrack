package com.projeto.fintrack.handler;

import com.projeto.fintrack.observability.RequestIdFilter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * O corpo de erro carrega o ID de correlação da requisição para a
 * pessoa poder reportá-lo e acharmos a requisição exata no log.
 */
class ErrorResponseTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("erro montado durante a requisição inclui o requestId do MDC")
    void constructor_insideRequest_includesRequestId() {
        MDC.put(RequestIdFilter.MDC_KEY, "req-123");

        ErrorResponse error = new ErrorResponse(400, "Bad Request", "Algo deu errado.");

        assertThat(error.requestId()).isEqualTo("req-123");
        assertThat(error.message()).isEqualTo("Algo deu errado.");
    }

    @Test
    @DisplayName("fora de uma requisição, requestId fica nulo e fora do JSON")
    void constructor_outsideRequest_requestIdIsNull() {
        ErrorResponse error = new ErrorResponse(500, "Internal Server Error", "Erro inesperado.");

        // Nulo aqui significa campo ausente no JSON (@JsonInclude
        // NON_NULL no record), não um "requestId": null para o cliente.
        assertThat(error.requestId()).isNull();
    }
}
