package com.projeto.fintrack.dto.request;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/**
 * Aporte numa meta de economia.
 *
 * <p>O sinal carrega a intenção: valor positivo guarda, valor
 * negativo retira. Retirar mais do que já foi guardado é recusado
 * no serviço, porque o valor guardado nunca fica negativo. Zero
 * também é recusado: aporte sem valor não movimenta nada.
 */
public record SavingsGoalDepositRequest(
        @NotNull(message = "Valor do aporte é obrigatório")
        @Digits(integer = 17, fraction = 2,
                message = "Valor do aporte deve ter no máximo duas casas decimais")
        BigDecimal amount
) {}
