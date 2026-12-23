package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

import java.time.LocalDateTime;

/**
 * Uma pessoa com acesso vigente a uma conta compartilhada, como o
 * dono a vê na tela de compartilhamento. O dono nunca aparece nesta
 * lista: dono é o {@code user} da conta, não uma linha de
 * compartilhamento.
 */
public record AccountShareMemberResponse(
        Long userId,
        String name,
        String email,
        ShareRole role,
        LocalDateTime since
) {}
