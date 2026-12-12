package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Dados para criar ou editar uma regra recorrente.
 *
 * <p>{@code startMonth} é opcional: sem ele, a regra começa no mês
 * corrente. Informando um mês passado, as ocorrências vencidas desde
 * então são geradas na criação (útil para cadastrar um aluguel que
 * já vem acontecendo). {@code active} também é opcional e permite
 * pausar/reativar pela mesma edição.
 */
public record RecurringTransactionRequest(
        @NotNull(message = "Conta é obrigatória")
        Long accountId,

        @NotNull(message = "Categoria é obrigatória")
        Long categoryId,

        @NotNull(message = "Tipo é obrigatório")
        TransactionType type,

        @NotNull(message = "Valor é obrigatório")
        @Positive(message = "Valor deve ser maior que zero")
        BigDecimal amount,

        @Size(max = 255, message = "Descrição deve ter no máximo 255 caracteres")
        String description,

        @NotNull(message = "Dia do mês é obrigatório")
        @Min(value = 1, message = "Dia do mês deve ser entre 1 e 31")
        @Max(value = 31, message = "Dia do mês deve ser entre 1 e 31")
        Integer dayOfMonth,

        @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "Mês inicial deve estar no formato yyyy-MM")
        String startMonth,

        Boolean active
) {}
