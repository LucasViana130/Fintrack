package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Transfer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TransferRepository extends JpaRepository<Transfer, Long> {

    // Visibilidade pelos dois lados: a transferência aparece para
    // quem tem acesso à conta de origem OU à de destino (dono, editor
    // ou leitor de qualquer uma), não só para quem a lançou. Sem isso,
    // o editor transferir da conta conjunta para a pessoal dele seria
    // uma drenagem invisível para o dono da conjunta: o saldo mudaria
    // sem nenhum registro no extrato dele.
    //
    // Conta desativada some para os convidados (desativar encerra o
    // compartilhamento na prática), mas o dono continua vendo as
    // transferências das próprias contas inativas, como já era. Os
    // JOIN FETCH trazem contas, donos e autor na mesma consulta: a
    // resposta mostra nomes e autoria, e sem eles cada linha da lista
    // dispararia consultas extras (N+1).
    @Query("""
            SELECT t FROM Transfer t
            JOIN FETCH t.fromAccount fa
            JOIN FETCH fa.user
            JOIN FETCH t.toAccount ta
            JOIN FETCH ta.user
            JOIN FETCH t.createdBy
            WHERE (fa.user.id = :userId
                   OR (fa.active = true AND EXISTS (SELECT s FROM AccountShare s
                                                    WHERE s.account = fa
                                                      AND s.user.id = :userId)))
               OR (ta.user.id = :userId
                   OR (ta.active = true AND EXISTS (SELECT s FROM AccountShare s
                                                    WHERE s.account = ta
                                                      AND s.user.id = :userId)))
            ORDER BY t.date DESC, t.id DESC
            """)
    List<Transfer> findVisibleToUser(@Param("userId") Long userId);

    // Pelo id, sem filtrar por quem pede: quem decide se a pessoa
    // pode ver (e com que papel em cada lado) é o TransferService,
    // via AccountAccessService — terceiro recebe o mesmo 404 de
    // transferência inexistente.
    @Query("""
            SELECT t FROM Transfer t
            JOIN FETCH t.fromAccount fa
            JOIN FETCH fa.user
            JOIN FETCH t.toAccount ta
            JOIN FETCH ta.user
            JOIN FETCH t.createdBy
            WHERE t.id = :id
            """)
    Optional<Transfer> findByIdWithDetails(@Param("id") Long id);
}
