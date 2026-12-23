package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

import java.time.LocalDateTime;

/**
 * Um convite ainda pendente para uma conta, como o dono o vê na tela
 * de compartilhamento. Nunca carrega o token: o valor em claro só
 * existe no link enviado por e-mail, e no banco só fica o hash.
 */
public record AccountShareInviteResponse(
        Long inviteId,
        String email,
        ShareRole role,
        LocalDateTime expiresAt,
        LocalDateTime createdAt
) {}
