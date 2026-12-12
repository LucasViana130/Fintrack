package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Dados para criar uma compra (ou receita) parcelada.
 *
 * <p>Diferenças para {@link TransactionRequest}: aqui o valor é o
 * TOTAL da compra, que o servidor divide entre as parcelas, e a data
 * é a da PRIMEIRA parcela, sem proibição de data futura — parcela
 * futura é justamente o ponto do parcelamento. As demais parcelas
 * vencem mês a mês a partir dela.
 */
public record InstallmentRequest(
        @NotNull(message = "Conta é obrigatória")
        Long accountId,

        @NotNull(message = "Categoria é obrigatória")
        Long categoryId,

        @NotNull(message = "Tipo é obrigatório")
        TransactionType type,

        @NotNull(message = "Valor total é obrigatório")
        @Positive(message = "Valor total deve ser maior que zero")
        // No máximo 2 casas decimais: a divisão entre parcelas é feita
        // em centavos inteiros para a soma bater exatamente com o total.
        @Digits(integer = 13, fraction = 2, message = "Valor total deve ter no máximo 2 casas decimais")
        BigDecimal totalAmount,

        @NotNull(message = "Número de parcelas é obrigatório")
        @Min(value = 2, message = "Parcelamento deve ter entre 2 e 48 parcelas")
        @Max(value = 48, message = "Parcelamento deve ter entre 2 e 48 parcelas")
        Integer installments,

        // 240 e não 255: cada parcela ganha o sufixo " (i/N)" na
        // descrição e a coluna comporta 255 caracteres.
        @Size(max = 240, message = "Descrição deve ter no máximo 240 caracteres")
        String description,

        @NotNull(message = "Data da primeira parcela é obrigatória")
        LocalDate firstDate
) {}
