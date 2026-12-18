package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AccountRepository extends JpaRepository<Account, Long> {

    // Contas próprias ativas, já com o dono carregado (a resposta da
    // listagem mostra o nome dele) e em ordem estável de criação.
    @Query("""
            SELECT a FROM Account a
            JOIN FETCH a.user
            WHERE a.user.id = :userId
              AND a.active = true
            ORDER BY a.id
            """)
    List<Account> findByUserIdAndActiveTrue(@Param("userId") Long userId);

    Optional<Account> findByIdAndUserId(Long id, Long userId);

    // Conta pelo id, com o dono carregado, sem filtrar por quem pede:
    // quem decide se a pessoa pode ver é o AccountAccessService, que
    // precisa enxergar também a conta compartilhada com ela.
    @Query("""
            SELECT a FROM Account a
            JOIN FETCH a.user
            WHERE a.id = :id
            """)
    Optional<Account> findByIdWithOwner(@Param("id") Long id);

    // Ids das contas ativas que a pessoa enxerga: as dela ou aquelas
    // em que ela é convidada. O EXISTS mantém a regra de visibilidade
    // dentro da consulta — as fatias seguintes (transações, relatórios)
    // reusam este mesmo predicado nas consultas delas, em vez de cada
    // uma montar a própria lista de ids em memória.
    @Query("""
            SELECT a.id FROM Account a
            WHERE a.active = true
              AND (a.user.id = :userId
                   OR EXISTS (SELECT s FROM AccountShare s
                              WHERE s.account = a
                                AND s.user.id = :userId))
            ORDER BY a.id
            """)
    List<Long> findAccessibleAccountIds(@Param("userId") Long userId);

    boolean existsByNameAndUserIdAndActiveTrue(String name, Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    // Saldo = receitas - despesas + transferências recebidas
    // - transferências enviadas. As subconsultas correlacionadas
    // resolvem tudo numa ida ao banco só, sem N+1, e conta sem
    // nenhum lançamento aparece com zero em vez de sumir do resultado.
    @Query("""
            SELECT COALESCE((SELECT SUM(CASE WHEN t.type = 'INCOME' THEN t.amount ELSE -t.amount END)
                             FROM Transaction t WHERE t.account.id = a.id), 0)
                 + COALESCE((SELECT SUM(tr.amount) FROM Transfer tr
                             WHERE tr.toAccount.id = a.id), 0)
                 - COALESCE((SELECT SUM(tr.amount) FROM Transfer tr
                             WHERE tr.fromAccount.id = a.id), 0)
            FROM Account a
            WHERE a.id = :accountId
            """)
    BigDecimal calculateBalance(@Param("accountId") Long accountId);

    @Query("""
            SELECT a.id,
                   COALESCE((SELECT SUM(CASE WHEN t.type = 'INCOME' THEN t.amount ELSE -t.amount END)
                             FROM Transaction t WHERE t.account.id = a.id), 0)
                 + COALESCE((SELECT SUM(tr.amount) FROM Transfer tr
                             WHERE tr.toAccount.id = a.id), 0)
                 - COALESCE((SELECT SUM(tr.amount) FROM Transfer tr
                             WHERE tr.fromAccount.id = a.id), 0)
            FROM Account a
            WHERE a.id IN :accountIds
            """)
    List<Object[]> calculateBalances(@Param("accountIds") Collection<Long> accountIds);

    @Query("""
            SELECT COUNT(t) > 0
            FROM Transaction t
            WHERE t.account.id = :accountId
            """)
    boolean hasTransactions(@Param("accountId") Long accountId);
}