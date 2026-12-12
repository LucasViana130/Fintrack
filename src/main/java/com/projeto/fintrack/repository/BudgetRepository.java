package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Budget;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface BudgetRepository extends JpaRepository<Budget, Long> {

    // O EntityGraph traz a categoria junto: a resposta inclui o nome
    // dela, e sem isso cada orçamento da lista dispararia uma
    // consulta extra só para buscar esse nome (o famoso N+1).
    @EntityGraph(attributePaths = "category")
    List<Budget> findByUserIdOrderByCategoryNameAsc(Long userId);

    @EntityGraph(attributePaths = "category")
    Optional<Budget> findByIdAndUserId(Long id, Long userId);

    boolean existsByUserIdAndCategoryId(Long userId, Long categoryId);

    // Na edição, o próprio orçamento não conta como duplicado:
    // trocar só o limite mantendo a categoria precisa ser permitido.
    boolean existsByUserIdAndCategoryIdAndIdNot(Long userId, Long categoryId, Long id);
}
