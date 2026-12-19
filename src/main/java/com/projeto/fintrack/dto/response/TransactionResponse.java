package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.TransactionType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Transação como a API devolve.
 *
 * <p>Os três últimos campos só vêm preenchidos quando a transação é
 * uma parcela de compra parcelada: o grupo ao qual ela pertence e a
 * posição dela no grupo (ex.: parcela 2 de 10). Numa transação comum
 * eles são nulos, e é assim que a tela sabe se mostra o selo "i/N" e
 * se oferece excluir o parcelamento inteiro.
 *
 * <p>{@code createdByName} é a autoria ("lançado por"): numa conta
 * compartilhada, quem lançou pode não ser o dono da conta, e o
 * extrato precisa mostrar isso. {@code accountRole} é o papel de
 * quem está chamando na conta da transação — é com ele que a tela
 * decide se oferece editar/excluir (leitor não vê essas ações).
 */
public record TransactionResponse(
        Long id,
        TransactionType type,
        BigDecimal amount,
        String description,
        LocalDate date,
        AccountResponse account,
        CategoryResponse category,
        LocalDateTime createdAt,
        String installmentGroupId,
        Integer installmentNumber,
        Integer installmentTotal,
        String createdByName,
        AccountRole accountRole
) {}
