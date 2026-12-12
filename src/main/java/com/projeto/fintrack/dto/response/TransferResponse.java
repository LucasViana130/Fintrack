package com.projeto.fintrack.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Transferência como a interface a exibe: além dos ids, vão os nomes
 * das contas para a tela não precisar buscar cada conta separadamente
 * só para montar a linha "Conta Corrente → Poupança".
 */
public record TransferResponse(
        Long id,
        Long fromAccountId,
        String fromAccountName,
        Long toAccountId,
        String toAccountName,
        BigDecimal amount,
        String description,
        LocalDate date
) {}
