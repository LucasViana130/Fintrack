package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Transfer;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TransferRepository extends JpaRepository<Transfer, Long> {

    // O EntityGraph traz as duas contas na mesma consulta: sem ele,
    // montar a resposta (que inclui os nomes) dispararia uma consulta
    // extra por transferência da lista.
    @EntityGraph(attributePaths = {"fromAccount", "toAccount"})
    List<Transfer> findByCreatedByIdOrderByDateDescIdDesc(Long createdById);

    @EntityGraph(attributePaths = {"fromAccount", "toAccount"})
    Optional<Transfer> findByIdAndCreatedById(Long id, Long createdById);
}
