package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

import java.time.LocalDateTime;

/**
 * Prévia pública do convite, para a tela que o link do e-mail abre
 * antes de a pessoa entrar ou criar conta. Só o mínimo para ela
 * reconhecer o convite: conta, quem convidou, papel e o e-mail
 * convidado mascarado — nunca o e-mail inteiro para quem só tem o
 * link.
 */
public record InvitePreviewResponse(
        String accountName,
        String inviterName,
        ShareRole role,
        String invitedEmailMasked,
        LocalDateTime expiresAt
) {}
