package com.projeto.fintrack.repository.spec;

import com.projeto.fintrack.domain.entity.AccountShare;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Subquery;
import org.springframework.data.jpa.domain.Specification;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Filtros da listagem (e da exportação, que usa os mesmos) de
 * transações.
 *
 * <p>O predicado que manda é o de visibilidade: uma transação aparece
 * para quem tem acesso à <b>conta</b> dela — dono, editor ou leitor —
 * e não só para quem a lançou. É a separação entre autoria
 * ({@code createdBy}, quem lançou) e visibilidade (acesso à conta):
 * se o editor lança na conta do dono, os dois veem o lançamento no
 * extrato; se a listagem filtrasse pelo autor, o dono veria o saldo
 * mudar sem ver a transação que mudou.
 *
 * <p>Conta desativada pelo dono some para os convidados (desativar
 * encerra o compartilhamento na prática), mas o dono continua vendo
 * as transações das próprias contas inativas, como já era.
 */
public class TransactionSpec {

    public static Specification<Transaction> filter(
            Long userId,
            LocalDate startDate,
            LocalDate endDate,
            TransactionType type,
            Long categoryId,
            Long accountId
    ) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            // Conta própria (ativa ou não) OU conta ativa compartilhada
            // com a pessoa. O EXISTS mantém a regra dentro da consulta,
            // sem montar lista de ids em memória.
            Subquery<Long> shared = query.subquery(Long.class);
            var share = shared.from(AccountShare.class);
            shared.select(share.get("id"))
                    .where(cb.equal(share.get("account").get("id"), root.get("account").get("id")),
                            cb.equal(share.get("user").get("id"), userId));
            predicates.add(cb.or(
                    cb.equal(root.get("account").get("user").get("id"), userId),
                    cb.and(cb.isTrue(root.get("account").get("active")), cb.exists(shared))));

            if (startDate != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("date"), startDate));
            }
            if (endDate != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("date"), endDate));
            }
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (categoryId != null) {
                predicates.add(cb.equal(root.get("category").get("id"), categoryId));
            }
            if (accountId != null) {
                predicates.add(cb.equal(root.get("account").get("id"), accountId));
            }

            query.orderBy(
                    cb.desc(root.get("date")),
                    cb.desc(root.get("createdAt"))
            );

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
