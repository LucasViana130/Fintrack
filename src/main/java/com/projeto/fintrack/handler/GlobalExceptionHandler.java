package com.projeto.fintrack.handler;

import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ForbiddenException;
import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.domain.exception.UnauthorizedException;
import com.projeto.fintrack.observability.RequestIdFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    private void logClientError(HttpServletRequest request, int status, String message) {
        log.warn("{} {} -> {}: {}", request.getMethod(),
                RequestIdFilter.maskSensitivePath(request.getRequestURI()), status, message);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleNotFound(ResourceNotFoundException ex, HttpServletRequest request) {
        logClientError(request, 404, ex.getMessage());
        return new ErrorResponse(404, "Not Found", ex.getMessage());
    }

    // Tem acesso ao recurso, mas o papel não permite a ação (ex.:
    // leitor tentando renomear a conta compartilhada): 403. Quem não
    // tem acesso nenhum continua recebendo 404, para a existência do
    // recurso não vazar — a distinção mora no AccountAccessService.
    @ExceptionHandler(ForbiddenException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ErrorResponse handleForbidden(ForbiddenException ex, HttpServletRequest request) {
        logClientError(request, 403, ex.getMessage());
        return new ErrorResponse(403, "Forbidden", ex.getMessage());
    }

    @ExceptionHandler(BusinessException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleBusiness(BusinessException ex, HttpServletRequest request) {
        logClientError(request, 400, ex.getMessage());
        return new ErrorResponse(400, "Bad Request", ex.getMessage());
    }

    // Arquivo maior que o limite do upload (ex.: extrato gigante na
    // importação) é erro de quem enviou, não do servidor: 400 com
    // explicação, em vez do 500 genérico.
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleMaxUploadSize(MaxUploadSizeExceededException ex, HttpServletRequest request) {
        String message = "O arquivo é maior que o limite permitido. Envie um arquivo menor.";
        logClientError(request, 400, message);
        return new ErrorResponse(400, "Bad Request", message);
    }

    @ExceptionHandler(UnauthorizedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ErrorResponse handleUnauthorized(UnauthorizedException ex, HttpServletRequest request) {
        logClientError(request, 403, ex.getMessage());
        return new ErrorResponse(403, "Forbidden", ex.getMessage());
    }

    // Refresh token inválido/expirado/revogado/reusado: 401 sempre com
    // a mesma mensagem, sem revelar qual foi o caso. O frontend trata
    // esse 401 encerrando a sessão e voltando para a tela de login.
    @ExceptionHandler(InvalidRefreshTokenException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public ErrorResponse handleInvalidRefreshToken(
            InvalidRefreshTokenException ex, HttpServletRequest request) {
        logClientError(request, 401, ex.getMessage());
        return new ErrorResponse(401, "Unauthorized", ex.getMessage());
    }

    @ExceptionHandler(BadCredentialsException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public ErrorResponse handleBadCredentials(BadCredentialsException ex, HttpServletRequest request) {
        logClientError(request, 401, "E-mail ou senha inválidos.");
        return new ErrorResponse(401, "Unauthorized", "E-mail ou senha inválidos.");
    }

    @ExceptionHandler(AuthenticationException.class)
    @ResponseStatus(HttpStatus.UNAUTHORIZED)
    public ErrorResponse handleAuthentication(AuthenticationException ex, HttpServletRequest request) {
        logClientError(request, 401, "Não autenticado.");
        return new ErrorResponse(401, "Unauthorized", "Não autenticado.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    @ResponseStatus(HttpStatus.FORBIDDEN)
    public ErrorResponse handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        logClientError(request, 403, "Acesso negado.");
        return new ErrorResponse(403, "Forbidden", "Acesso negado.");
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<String> details = validationDetails(ex);
        logClientError(request, 400, "Erro de validação nos campos.");
        return new ErrorResponse(400, "Validation Error", "Erro de validação nos campos.", details);
    }

    @ExceptionHandler(BindException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleBind(BindException ex, HttpServletRequest request) {
        List<String> details = validationDetails(ex);
        logClientError(request, 400, "Erro de validação nos campos.");
        return new ErrorResponse(400, "Validation Error", "Erro de validação nos campos.", details);
    }

    private List<String> validationDetails(BindException ex) {
        return Stream.concat(
                        ex.getBindingResult().getFieldErrors().stream().map(FieldError::getDefaultMessage),
                        ex.getBindingResult().getGlobalErrors().stream().map(ObjectError::getDefaultMessage))
                .toList();
    }

    @ExceptionHandler(ConstraintViolationException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        List<String> details = ex.getConstraintViolations().stream()
                .map(violation -> violation.getMessage())
                .toList();
        logClientError(request, 400, "Erro de validação nos campos.");
        return new ErrorResponse(400, "Validation Error", "Erro de validação nos campos.", details);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    @ResponseStatus(HttpStatus.NOT_FOUND)
    public ErrorResponse handleNoResourceFound(NoResourceFoundException ex, HttpServletRequest request) {
        logClientError(request, 404, "Recurso não encontrado.");
        return new ErrorResponse(404, "Not Found", "Recurso não encontrado.");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    @ResponseStatus(HttpStatus.METHOD_NOT_ALLOWED)
    public ErrorResponse handleMethodNotSupported(HttpRequestMethodNotSupportedException ex, HttpServletRequest request) {
        logClientError(request, 405, "Método HTTP não suportado para este endereço.");
        return new ErrorResponse(405, "Method Not Allowed", "Método HTTP não suportado para este endereço.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    @ResponseStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE)
    public ErrorResponse handleMediaTypeNotSupported(HttpMediaTypeNotSupportedException ex, HttpServletRequest request) {
        logClientError(request, 415, "Tipo de conteúdo não suportado.");
        return new ErrorResponse(415, "Unsupported Media Type", "Tipo de conteúdo não suportado.");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest request) {
        String message = String.format("Valor inválido para o parâmetro '%s'.", ex.getName());
        logClientError(request, 400, message);
        return new ErrorResponse(400, "Bad Request", message);
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleMissingParameter(MissingServletRequestParameterException ex, HttpServletRequest request) {
        String message = String.format("Parâmetro obrigatório ausente: '%s'.", ex.getParameterName());
        logClientError(request, 400, message);
        return new ErrorResponse(400, "Bad Request", message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    public ErrorResponse handleNotReadable(HttpMessageNotReadableException ex, HttpServletRequest request) {
        Throwable cause = ex.getCause();

        if (cause instanceof InvalidFormatException invalidFormat) {
            Class<?> targetType = invalidFormat.getTargetType();

            if (targetType != null && targetType.isEnum()) {
                String fieldName = invalidFormat.getPath().isEmpty()
                        ? "campo"
                        : invalidFormat.getPath().get(0).getFieldName();

                String valorEnviado = String.valueOf(invalidFormat.getValue());

                String valoresValidos = Arrays.stream(targetType.getEnumConstants())
                        .map(Object::toString)
                        .collect(Collectors.joining(", "));

                String mensagem = String.format(
                        "Valor inválido '%s' para o campo '%s'. Valores aceitos: %s.",
                        valorEnviado, fieldName, valoresValidos
                );

                logClientError(request, 400, mensagem);
                return new ErrorResponse(400, "Bad Request", mensagem);
            }
        }

        logClientError(request, 400, "Corpo da requisição inválido ou malformado.");
        return new ErrorResponse(400, "Bad Request", "Corpo da requisição inválido ou malformado.");
    }

    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public ErrorResponse handleGeneral(Exception ex, HttpServletRequest request) {
        log.error("Erro inesperado em {} {}", request.getMethod(),
                RequestIdFilter.maskSensitivePath(request.getRequestURI()), ex);
        return new ErrorResponse(500, "Internal Server Error", "Ocorreu um erro inesperado.");
    }
}
