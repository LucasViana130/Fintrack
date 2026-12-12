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

    List<Account> findByUserIdAndActiveTrue(Long userId);

    Optional<Account> findByIdAndUserId(Long id, Long userId);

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