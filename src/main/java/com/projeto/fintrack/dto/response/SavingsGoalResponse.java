package com.projeto.fintrack.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Meta de economia como a interface a exibe, já com os cálculos
 * prontos: percentual do caminho, quanto falta e, havendo prazo,
 * quantos meses restam e quanto guardar por mês para chegar lá.
 *
 * <p>{@code progressPercent} pode passar de 100 quando a pessoa
 * guardou além da meta. {@code remainingAmount} nunca é negativo:
 * meta alcançada mostra zero faltando. Sem data alvo,
 * {@code monthsRemaining} e {@code suggestedMonthlyAmount} vêm
 * nulos — sem prazo não existe aporte mensal a sugerir.
 */
public record SavingsGoalResponse(
        Long id,
        String name,
        BigDecimal targetAmount,
        BigDecimal currentAmount,
        LocalDate targetDate,
        BigDecimal progressPercent,
        BigDecimal remainingAmount,
        Long monthsRemaining,
        BigDecimal suggestedMonthlyAmount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {}
