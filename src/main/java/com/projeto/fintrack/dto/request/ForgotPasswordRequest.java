package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

// Pedido de recuperação de senha. Só o e-mail: a resposta é sempre a
// mesma, exista a conta ou não, para não revelar quem está cadastrado.
public record ForgotPasswordRequest(
        @NotBlank(message = "E-mail é obrigatório")
        @Email(message = "E-mail inválido")
        String email
) {}
