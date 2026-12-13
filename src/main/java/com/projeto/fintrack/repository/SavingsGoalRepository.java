package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.SavingsGoal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface SavingsGoalRepository extends JpaRepository<SavingsGoal, Long> {

    // Prazo mais próximo primeiro; metas sem prazo vão para o fim
    // (no PostgreSQL, NULL é considerado maior que qualquer data na
    // ordenação crescente). Nome desempata para a ordem ser estável.
    List<SavingsGoal> findByUserIdOrderByTargetDateAscNameAsc(Long userId);

    // Buscar já filtrando pelo dono é o que faz meta de outro
    // usuário responder 404, sem confirmar que ela existe.
    Optional<SavingsGoal> findByIdAndUserId(Long id, Long userId);
}
