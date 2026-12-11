package com.projeto.fintrack.dto.request;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * Dados para atualizar o perfil do usuário logado (PUT /api/users/me).
 *
 * <p>Todos os campos são opcionais porque o mesmo endpoint serve para
 * duas coisas diferentes: trocar só o nome ou trocar a senha. Por isso
 * {@code currentPassword} não tem {@code @NotBlank} aqui: a exigência
 * de informar a senha atual só vale quando uma nova senha é enviada, e
 * quem impõe essa regra é o {@code UserService}, que conhece o contexto.
 */
public record UpdateUserRequest(
        String name,

        @Size(min = 8, message = "Senha deve ter no mínimo 8 caracteres")
        @Schema(description = "Nova senha. Se enviada, currentPassword é obrigatório.")
        String password,

        // Senha atual, usada só para confirmar a troca de senha: assim,
        // quem pegar um token válido não consegue trocar a senha sem
        // conhecer a senha de verdade do dono da conta.
        @Schema(description = "Senha atual. Obrigatória apenas quando password é enviado.")
        String currentPassword
) {}
