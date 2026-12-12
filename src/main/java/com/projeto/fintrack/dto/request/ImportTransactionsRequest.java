package com.projeto.fintrack.dto.request;

import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Linhas confirmadas na tela de prévia, para importar de uma vez.
 *
 * <p>A importação não guarda estado no servidor entre a prévia e a
 * confirmação: a tela devolve exatamente as linhas que a pessoa
 * marcou, já com a categoria escolhida para cada uma. Por isso cada
 * linha é validada de novo aqui, como numa transação comum.
 */
public record ImportTransactionsRequest(
        @NotNull(message = "Conta é obrigatória")
        Long accountId,

        @NotEmpty(message = "Nenhuma linha selecionada para importar")
        @Size(max = 1000, message = "Importe no máximo 1000 linhas por vez")
        @Valid
        List<ImportRowRequest> rows
) {
    /** Uma linha do extrato já revisada, com a categoria escolhida. */
    public record ImportRowRequest(
            @NotNull(message = "Data é obrigatória")
            @PastOrPresent(message = "A data não pode ser futura")
            LocalDate date,

            @Size(max = 255, message = "Descrição deve ter no máximo 255 caracteres")
            String description,

            @NotNull(message = "Valor é obrigatório")
            @DecimalMin(value = "0.01", message = "Valor deve ser maior que zero")
            BigDecimal amount,

            @NotNull(message = "Tipo é obrigatório")
            TransactionType type,

            @NotNull(message = "Categoria é obrigatória")
            Long categoryId
    ) {}
}
