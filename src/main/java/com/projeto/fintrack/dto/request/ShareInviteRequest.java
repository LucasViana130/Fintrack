package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.ShareRole;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

// Convite para compartilhar uma conta: e-mail de quem vai receber e o
// papel que a pessoa terá nela. Sem @Email aqui de propósito: o
// e-mail é normalizado (trim + minúsculas) no service antes de
// validar o formato, gravar e comparar — " Maria@Exemplo.com " é um
// convite válido, não um erro de validação.
public record ShareInviteRequest(
        @NotBlank(message = "E-mail é obrigatório")
        String email,

        @NotNull(message = "Papel é obrigatório")
        ShareRole role
) {}
