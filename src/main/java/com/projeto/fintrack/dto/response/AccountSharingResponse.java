package com.projeto.fintrack.dto.response;

import java.util.List;

/**
 * O estado do compartilhamento de uma conta para a tela do dono:
 * quem já tem acesso e quais convites ainda estão pendentes.
 */
public record AccountSharingResponse(
        List<AccountShareMemberResponse> members,
        List<AccountShareInviteResponse> invites
) {}
