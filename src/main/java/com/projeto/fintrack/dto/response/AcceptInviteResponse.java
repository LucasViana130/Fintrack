package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ShareRole;

/** Resultado de aceitar um convite: a conta que acabou de abrir. */
public record AcceptInviteResponse(
        Long accountId,
        String accountName,
        ShareRole role
) {}
