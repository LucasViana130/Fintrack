package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

import java.time.LocalDateTime;

/**
 * Resposta de convidar (ou reenviar o convite).
 *
 * <p>{@code emailSent} existe para o dono não achar que convidou
 * quando o e-mail não saiu — sem chave do Brevo ou com falha de
 * envio, o convite fica criado e dá para reenviar. A resposta nunca
 * revela se o e-mail convidado já tem conta no FinTrack.
 */
public record InviteCreatedResponse(
        Long inviteId,
        String email,
        ShareRole role,
        LocalDateTime expiresAt,
        boolean emailSent
) {}
