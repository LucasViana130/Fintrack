package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Dados para criar ou editar uma meta de economia.
 *
 * <p>A data alvo pode ficar no passado de propósito: em vez de
 * recusar, a resposta trata a meta como vencida e sugere guardar
 * todo o restante de uma vez. Isso também permite registrar uma
 * meta antiga só para acompanhar o progresso.
 */
public record SavingsGoalRequest(
        @NotBlank(message = "Nome da meta é obrigatório")
        @Size(max = 100, message = "Nome da meta deve ter no máximo 100 caracteres")
        String name,

        @NotNull(message = "Valor da meta é obrigatório")
        @Positive(message = "Valor da meta deve ser maior que zero")
        @Digits(integer = 17, fraction = 2,
                message = "Valor da meta deve ter no máximo duas casas decimais")
        BigDecimal targetAmount,

        @NotNull(message = "Valor já guardado é obrigatório")
        @PositiveOrZero(message = "Valor já guardado não pode ser negativo")
        @Digits(integer = 17, fraction = 2,
                message = "Valor já guardado deve ter no máximo duas casas decimais")
        BigDecimal currentAmount,

        LocalDate targetDate
) {}
