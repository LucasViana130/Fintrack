package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record TransferRequest(
        @NotNull(message = "Conta de origem é obrigatória")
        Long fromAccountId,

        @NotNull(message = "Conta de destino é obrigatória")
        Long toAccountId,

        // O valor é sempre positivo: a direção do dinheiro já está
        // dita pelas contas de origem e destino, sem sinal no número.
        @NotNull(message = "Valor é obrigatório")
        @Positive(message = "Valor deve ser maior que zero")
        BigDecimal amount,

        @Size(max = 255, message = "Descrição deve ter no máximo 255 caracteres")
        String description,

        @NotNull(message = "Data é obrigatória")
        @PastOrPresent(message = "A data não pode ser futura")
        LocalDate date
) {}
