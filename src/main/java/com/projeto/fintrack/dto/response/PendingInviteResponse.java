package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

import java.time.LocalDateTime;

/**
 * Um convite pendente para o e-mail de quem está logado, para aceitar
 * ou recusar dentro do app sem depender do e-mail (que pode ter ido
 * para o spam).
 */
public record PendingInviteResponse(
        Long inviteId,
        Long accountId,
        String accountName,
        String inviterName,
        ShareRole role,
        LocalDateTime expiresAt
) {}
