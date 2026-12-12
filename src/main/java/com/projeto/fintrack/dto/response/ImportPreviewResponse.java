package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.ImportRowStatus;
import com.projeto.fintrack.domain.enums.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Prévia da importação: o que o servidor entendeu de cada linha do
 * arquivo, antes de gravar qualquer coisa.
 *
 * <p>Linha com erro vem com os campos que deu para ler (os demais
 * nulos) e a mensagem do problema, para a tela mostrar o motivo sem
 * derrubar o arquivo inteiro por causa de uma linha ruim.
 */
public record ImportPreviewResponse(
        List<ImportPreviewRowResponse> rows,
        Summary summary
) {
    /** Uma linha do arquivo já interpretada. Valor sempre positivo; o sinal vira o tipo. */
    public record ImportPreviewRowResponse(
            int line,
            LocalDate date,
            String description,
            BigDecimal amount,
            TransactionType type,
            ImportRowStatus status,
            String message
    ) {}

    /** Contagem por situação, para a tela resumir sem recontar. */
    public record Summary(int total, int ok, int duplicates, int errors) {}
}
