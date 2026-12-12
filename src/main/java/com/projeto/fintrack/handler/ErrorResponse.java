package com.projeto.fintrack.handler;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.projeto.fintrack.observability.RequestIdFilter;
import org.slf4j.MDC;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Formato único de erro da API, combinado com o frontend: ele lê o
 * campo {@code message} para mostrar à pessoa e ignora o resto.
 *
 * <p>O {@code requestId} é o ID de correlação da requisição (o mesmo
 * do cabeçalho {@code X-Request-Id} e dos logs). Ele vai no corpo de
 * propósito: quando alguém reporta um erro, basta informar esse ID
 * para acharmos a requisição exata no log. É um campo a mais no JSON,
 * então não quebra quem já consome a API.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        int status,
        String error,
        String message,
        LocalDateTime timestamp,
        List<String> details,
        String requestId
) {
    public ErrorResponse(int status, String error, String message) {
        this(status, error, message, LocalDateTime.now(), null, currentRequestId());
    }

    public ErrorResponse(int status, String error, String message, List<String> details) {
        this(status, error, message, LocalDateTime.now(), details, currentRequestId());
    }

    // O ID vem do MDC, onde o RequestIdFilter o colocou no início da
    // requisição. Assim, todo erro — inclusive 401/403 gerados pela
    // segurança, fora do GlobalExceptionHandler — sai com o ID sem
    // cada ponto de chamada precisar passá-lo na mão. Fora de uma
    // requisição (um teste, por exemplo) o MDC está vazio e o campo
    // simplesmente não aparece no JSON.
    private static String currentRequestId() {
        return MDC.get(RequestIdFilter.MDC_KEY);
    }
}
