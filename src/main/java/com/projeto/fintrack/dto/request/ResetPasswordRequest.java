package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

// Redefinição de senha a partir do link recebido por e-mail. A senha
// nova segue a mesma regra do cadastro (mínimo de 8 caracteres).
public record ResetPasswordRequest(
        @NotBlank(message = "Token é obrigatório")
        String token,

        @NotBlank(message = "Senha é obrigatória")
        @Size(min = 8, message = "Senha deve ter no mínimo 8 caracteres")
        String newPassword
) {}
