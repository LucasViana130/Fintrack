package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.ShareRole;
import jakarta.validation.constraints.NotNull;

// Troca de papel de quem já tem acesso à conta (leitor <-> editor),
// sem precisar de um convite novo.
public record ShareRoleRequest(
        @NotNull(message = "Papel é obrigatório")
        ShareRole role
) {}
