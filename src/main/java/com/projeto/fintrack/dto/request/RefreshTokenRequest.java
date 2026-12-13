package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.NotBlank;

/**
 * Corpo de {@code POST /api/auth/refresh} e {@code /api/auth/logout}:
 * o refresh token opaco que o frontend guardou no login.
 */
public record RefreshTokenRequest(
        @NotBlank(message = "O refresh token é obrigatório.")
        String refreshToken
) {
}
