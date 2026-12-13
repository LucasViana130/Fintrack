package com.projeto.fintrack.dto.response;

/**
 * Resposta do login e da renovação de sessão.
 *
 * <p>{@code token} é o JWT de acesso, curto (15 minutos), enviado no
 * cabeçalho {@code Authorization}. {@code refreshToken} é o token
 * opaco de longa duração (7 dias) que o frontend guarda e apresenta em
 * {@code POST /api/auth/refresh} para ganhar um par novo sem pedir a
 * senha. Ele rotaciona a cada uso: o valor desta resposta substitui o
 * anterior, que deixa de valer.
 */
public record LoginResponse(
        String token,
        String type,
        UserResponse user,
        String refreshToken
) {
    public LoginResponse(String token, String refreshToken, UserResponse user) {
        this(token, "Bearer", user, refreshToken);
    }
}