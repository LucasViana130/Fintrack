package com.projeto.fintrack.domain.exception;

/**
 * Refresh token desconhecido, expirado, revogado ou reusado.
 *
 * <p>Existe uma exceção própria (em vez de reusar a
 * {@link UnauthorizedException}, que vira 403) porque aqui a resposta
 * certa é 401: a sessão não vale mais e a pessoa precisa logar de
 * novo. A mensagem é sempre a mesma, sem dizer qual foi o caso —
 * revelar "esse token existiu, mas foi revogado" ajudaria quem está
 * testando tokens roubados.
 */
public class InvalidRefreshTokenException extends RuntimeException {

    public InvalidRefreshTokenException() {
        super("Sessão expirada. Faça login novamente.");
    }
}
