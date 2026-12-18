package com.projeto.fintrack.dto.response;

import com.projeto.fintrack.domain.enums.AccountRole;
import com.projeto.fintrack.domain.enums.AccountType;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Conta como a API devolve.
 *
 * <p>Os três últimos campos existem por causa do compartilhamento:
 * {@code role} é o papel de quem está chamando nesta conta (dono,
 * editor ou leitor) e é com ele que a tela decide quais ações
 * oferecer; {@code ownerName} diz de quem a conta é; e {@code shared}
 * marca que há pelo menos um convidado nela — para o dono, é o selo
 * de "conta compartilhada"; para o convidado, é sempre verdadeiro.
 *
 * <p>Quando a conta vem aninhada dentro de outra resposta (ex.: numa
 * transação), {@code role} vem nulo: ali o papel de quem chama não é
 * resolvido. Nas respostas do próprio recurso de contas ele sempre
 * vem preenchido.
 */
public record AccountResponse(
        Long id,
        String name,
        AccountType type,
        String description,
        Boolean active,
        BigDecimal balance,
        LocalDateTime createdAt,
        AccountRole role,
        String ownerName,
        boolean shared
) {}
