package com.projeto.fintrack.dto.response;

/**
 * Resposta do login e da renovação de sessão.
 *
 * <p>Só vai no corpo o que o JavaScript precisa ver: {@code token} é
 * o JWT de acesso, curto (15 minutos), enviado depois no cabeçalho
 * {@code Authorization}. O refresh token NÃO aparece aqui — ele viaja
 * num cookie {@code httpOnly} (ver RefreshTokenCookie), justamente
 * para o JavaScript não conseguir lê-lo.
 */
public record LoginResponse(
        String token,
        String type,
        UserResponse user
) {
    public LoginResponse(String token, UserResponse user) {
        this(token, "Bearer", user);
    }
}
