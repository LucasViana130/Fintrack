package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.enums.TransactionType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TransactionRepository extends JpaRepository<Transaction, Long>,
        JpaSpecificationExecutor<Transaction> {

    // Transação pelo id, com conta, dono da conta, categoria e autor
    // já carregados. Não filtra por quem pede de propósito: quem
    // decide se a pessoa pode ver/mexer é o AccountAccessService a
    // partir da conta (dono, editor e leitor enxergam; terceiro
    // recebe 404 no service, sem vazar existência).
    @EntityGraph(attributePaths = {"account", "account.user", "category", "createdBy"})
    @Query("SELECT t FROM Transaction t WHERE t.id = :id")
    Optional<Transaction> findByIdWithDetails(@Param("id") Long id);

    // Todas as parcelas de um parcelamento, em ordem. Como acima,
    // a autorização é pela conta de cada parcela, no service: grupo
    // de conta sem acesso parece inexistente (404).
    @EntityGraph(attributePaths = {"account", "account.user", "category", "createdBy"})
    List<Transaction> findByInstallmentGroupIdOrderByInstallmentNumberAsc(
            String installmentGroupId);

    // Meses (yyyy-MM) que já têm ocorrência gerada para esta regra.
    // A geração preguiçosa consulta isto para saber o que falta
    // gerar, sem tentar inserir duplicado.
    @Query("SELECT t.referenceMonth FROM Transaction t WHERE t.recurring.id = :recurringId")
    List<String> findReferenceMonthsByRecurringId(@Param("recurringId") Long recurringId);

    @Override
    @EntityGraph(attributePaths = {"account", "account.user", "category", "createdBy"})
    Page<Transaction> findAll(Specification<Transaction> spec, Pageable pageable);

    // Transações já lançadas na conta dentro do período do extrato,
    // só com os campos que identificam uma linha. A prévia da
    // importação usa isto para marcar duplicadas sem uma consulta
    // por linha do arquivo.
    @Query("""
            SELECT t.date, t.amount, t.type, t.description FROM Transaction t
            WHERE t.createdBy.id = :createdById
            AND t.account.id = :accountId
            AND t.date >= :start
            AND t.date <= :end
            """)
    List<Object[]> findExistingForImport(
            @Param("createdById") Long createdById,
            @Param("accountId") Long accountId,
            @Param("start") LocalDate start,
            @Param("end") LocalDate end
    );

    @Query("""
            SELECT COALESCE(SUM(t.amount), 0) FROM Transaction t
            WHERE t.createdBy.id = :createdById
            AND t.type = :type
            AND t.date >= :start
            AND t.date < :endExclusive
            """)
    BigDecimal sumByUserAndTypeAndPeriod(
            @Param("createdById") Long createdById,
            @Param("type") TransactionType type,
            @Param("start") LocalDate start,
            @Param("endExclusive") LocalDate endExclusive
    );

    @Query("""
            SELECT t.category.id, t.category.name, t.category.color, COALESCE(SUM(t.amount), 0)
            FROM Transaction t
            WHERE t.createdBy.id = :createdById
            AND t.type = 'EXPENSE'
            AND t.date BETWEEN :startDate AND :endDate
            GROUP BY t.category.id, t.category.name, t.category.color
            ORDER BY SUM(t.amount) DESC
            """)
    List<Object[]> sumExpensesByCategory(
            @Param("createdById") Long createdById,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate
    );

    // Gasto do período agrupado por categoria, só das categorias
    // pedidas. É a consulta dos orçamentos: uma ida ao banco traz o
    // gasto de todas as categorias orçadas de uma vez, em vez de uma
    // consulta por orçamento. Categoria sem gasto no período
    // simplesmente não aparece no resultado (quem chama trata como 0).
    @Query("""
            SELECT t.category.id, COALESCE(SUM(t.amount), 0)
            FROM Transaction t
            WHERE t.createdBy.id = :createdById
            AND t.type = 'EXPENSE'
            AND t.category.id IN :categoryIds
            AND t.date >= :start
            AND t.date < :endExclusive
            GROUP BY t.category.id
            """)
    List<Object[]> sumExpensesByCategoryIdsAndPeriod(
            @Param("createdById") Long createdById,
            @Param("categoryIds") Collection<Long> categoryIds,
            @Param("start") LocalDate start,
            @Param("endExclusive") LocalDate endExclusive
    );

    @Query("""
            SELECT EXTRACT(YEAR FROM t.date), EXTRACT(MONTH FROM t.date),
                   COALESCE(SUM(CASE WHEN t.type = 'INCOME' THEN t.amount ELSE 0 END), 0),
                   COALESCE(SUM(CASE WHEN t.type = 'EXPENSE' THEN t.amount ELSE 0 END), 0)
            FROM Transaction t
            WHERE t.createdBy.id = :createdById
            AND t.date >= :startDate
            GROUP BY EXTRACT(YEAR FROM t.date), EXTRACT(MONTH FROM t.date)
            ORDER BY EXTRACT(YEAR FROM t.date), EXTRACT(MONTH FROM t.date)
            """)
    List<Object[]> findMonthlyEvolution(
            @Param("createdById") Long createdById,
            @Param("startDate") LocalDate startDate
    );
}