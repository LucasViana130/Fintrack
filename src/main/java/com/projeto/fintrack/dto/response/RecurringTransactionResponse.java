package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Regra recorrente como a interface a exibe. {@code nextOccurrence}
 * é calculada no servidor (próxima data em que um lançamento será
 * gerado, ou nula se a regra estiver pausada), para a tela não
 * precisar reproduzir a regra do dia 31 em mês curto.
 *
 * <p>{@code createdByName} é a autoria da regra (quem a criou pode
 * não ser o dono da conta) e {@code accountRole} é o papel de quem
 * está chamando na conta da regra — é com ele que a tela decide se
 * oferece editar/pausar/excluir (leitor só vê a regra).
 */
public record RecurringTransactionResponse(
        Long id,
        Long accountId,
        String accountName,
        Long categoryId,
        String categoryName,
        TransactionType type,
        BigDecimal amount,
        String description,
        Integer dayOfMonth,
        Boolean active,
        String startMonth,
        LocalDate nextOccurrence,
        String createdByName,
        AccountRole accountRole
) {}
