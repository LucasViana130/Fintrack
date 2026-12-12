package com.projeto.fintrack.dto.response;

import java.math.BigDecimal;

/**
 * Orçamento como a interface o exibe: além do limite, já vão o gasto
 * do mês corrente, o restante e o percentual usado, calculados no
 * servidor. Assim a tela só desenha a barra de progresso, sem
 * precisar somar transações nem saber em que mês estamos.
 *
 * <p>{@code remaining} pode ser negativo quando o limite já estourou,
 * e {@code percentageUsed} pode passar de 100 — é justamente o sinal
 * que a interface usa para pintar a barra de vermelho.
 */
public record BudgetResponse(
        Long id,
        Long categoryId,
        String categoryName,
        BigDecimal monthlyLimit,
        BigDecimal spentThisMonth,
        BigDecimal remaining,
        BigDecimal percentageUsed
) {}
