package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.RecurringTransaction;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface RecurringTransactionRepository extends JpaRepository<RecurringTransaction, Long> {

    // EntityGraph traz conta e categoria juntas: a resposta mostra os
    // nomes dos dois, e sem isso cada regra da lista dispararia
    // consultas extras (N+1).
    @EntityGraph(attributePaths = {"account", "category"})
    List<RecurringTransaction> findByCreatedByIdOrderByDayOfMonthAscIdAsc(Long createdById);

    // Só as ativas entram na geração preguiçosa; pausada não gera.
    @EntityGraph(attributePaths = {"account", "category"})
    List<RecurringTransaction> findByCreatedByIdAndActiveTrue(Long createdById);

    @EntityGraph(attributePaths = {"account", "category"})
    Optional<RecurringTransaction> findByIdAndCreatedById(Long id, Long createdById);
}
