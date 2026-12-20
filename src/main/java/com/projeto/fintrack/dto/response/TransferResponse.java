package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.AccountRole;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Transferência como a interface a exibe: além dos ids, vão os nomes
 * das contas para a tela não precisar buscar cada conta separadamente
 * só para montar a linha "Conta Corrente → Poupança".
 *
 * <p>Com o compartilhamento, uma transferência pode tocar uma conta
 * que quem chama não enxerga (o editor transfere da conta conjunta
 * para a conta pessoal dele, e o dono da conjunta vê a saída). Nesse
 * caso o nome desse lado vem mascarado como "Conta externa" e o
 * papel dele vem nulo: a pessoa vê valor, data e o lado que conhece
 * — o bastante para o extrato não ter drenagem invisível — sem
 * descobrir nome nem dono da conta do outro.
 *
 * <p>{@code createdByName} é a autoria ("lançado por") e os papéis
 * são os de quem chama em cada lado: é com eles que a tela decide se
 * oferece editar/excluir (só quem é editor nos dois lados pode).
 */
public record TransferResponse(
        Long id,
        Long fromAccountId,
        String fromAccountName,
        Long toAccountId,
        String toAccountName,
        BigDecimal amount,
        String description,
        LocalDate date,
        String createdByName,
        AccountRole fromAccountRole,
        AccountRole toAccountRole
) {}
