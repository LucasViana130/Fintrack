package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

public record BudgetRequest(
        @NotNull(message = "Categoria é obrigatória")
        Long categoryId,

        @NotNull(message = "Limite mensal é obrigatório")
        @Positive(message = "Limite mensal deve ser maior que zero")
        BigDecimal monthlyLimit
) {}
