package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.AccountShare;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface AccountShareRepository extends JpaRepository<AccountShare, Long> {

    /** O acesso de uma pessoa a uma conta, se ela for convidada nela. */
    Optional<AccountShare> findByAccountIdAndUserId(Long accountId, Long userId);

    boolean existsByAccountId(Long accountId);

    /** Quantas pessoas têm acesso vigente à conta (teto por conta). */
    long countByAccountId(Long accountId);

    /**
     * Quem tem acesso à conta, com a pessoa carregada junto para a
     * tela de compartilhamento do dono não disparar uma consulta
     * preguiçosa por membro.
     */
    @Query("""
            SELECT s FROM AccountShare s
            JOIN FETCH s.user
            WHERE s.account.id = :accountId
            ORDER BY s.createdAt, s.id
            """)
    List<AccountShare> findByAccountIdWithUser(@Param("accountId") Long accountId);

    /**
     * Compartilhamentos das contas ativas compartilhadas com a pessoa,
     * já com conta e dono carregados.
     *
     * <p>Os {@code JOIN FETCH} evitam o N+1 na listagem de contas: sem
     * eles, montar a resposta (nome da conta, nome do dono) dispararia
     * uma consulta preguiçosa por linha. Conta desativada pelo dono
     * some para os convidados, por isso o filtro {@code active}.
     */
    @Query("""
            SELECT s FROM AccountShare s
            JOIN FETCH s.account a
            JOIN FETCH a.user
            WHERE s.user.id = :userId
              AND a.active = true
            ORDER BY a.id
            """)
    List<AccountShare> findActiveSharedWithUser(@Param("userId") Long userId);

    /**
     * Dentre as contas dadas, quais têm pelo menos um convidado.
     *
     * <p>Serve para marcar o campo {@code shared} da listagem numa
     * consulta só, em vez de um {@code exists} por conta.
     */
    @Query("""
            SELECT DISTINCT s.account.id FROM AccountShare s
            WHERE s.account.id IN :accountIds
            """)
    List<Long> findSharedAccountIds(@Param("accountIds") Collection<Long> accountIds);
}
