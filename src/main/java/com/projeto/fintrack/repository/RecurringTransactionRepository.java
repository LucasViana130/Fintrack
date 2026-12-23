package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.RecurringTransaction;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface RecurringTransactionRepository extends JpaRepository<RecurringTransaction, Long> {

    // Visibilidade por acesso à conta da regra (dono, editor ou
    // leitor), não pelo autor dela: a regra que o dono criou na conta
    // conjunta aparece para os convidados, e a que o editor criou
    // aparece para o dono. Conta desativada some para os convidados,
    // mas o dono continua vendo as regras das próprias contas
    // inativas. Os JOIN FETCH trazem conta, dono, categoria e autor
    // juntos: a resposta mostra os nomes, e sem eles cada regra da
    // lista dispararia consultas extras (N+1).
    @Query("""
            SELECT r FROM RecurringTransaction r
            JOIN FETCH r.account a
            JOIN FETCH a.user
            JOIN FETCH r.category
            JOIN FETCH r.createdBy
            WHERE a.user.id = :userId
               OR (a.active = true AND EXISTS (SELECT s FROM AccountShare s
                                               WHERE s.account = a
                                                 AND s.user.id = :userId))
            ORDER BY r.dayOfMonth ASC, r.id ASC
            """)
    List<RecurringTransaction> findVisibleToUser(@Param("userId") Long userId);

    // As regras ativas das contas que a pessoa enxerga, para a
    // geração preguiçosa: quem visita a tela (dono, editor ou leitor)
    // materializa as ocorrências vencidas daquelas contas, de
    // qualquer autor. Se a geração fosse só pelas regras do autor,
    // o editor abrir a tela não colocaria em dia as ocorrências do
    // dono e o saldo da conta conjunta ficaria defasado.
    @Query("""
            SELECT r FROM RecurringTransaction r
            JOIN FETCH r.account a
            JOIN FETCH a.user
            JOIN FETCH r.category
            JOIN FETCH r.createdBy
            WHERE r.active = true
              AND (a.user.id = :userId
                   OR (a.active = true AND EXISTS (SELECT s FROM AccountShare s
                                                   WHERE s.account = a
                                                     AND s.user.id = :userId)))
            ORDER BY r.id ASC
            """)
    List<RecurringTransaction> findActiveVisibleToUser(@Param("userId") Long userId);

    // Pelo id, sem filtrar por quem pede: quem decide se a pessoa
    // pode ver/mexer é o RecurringTransactionService, via
    // AccountAccessService — terceiro recebe o mesmo 404 de regra
    // inexistente, leitor recebe 403 ao tentar escrever.
    @Query("""
            SELECT r FROM RecurringTransaction r
            JOIN FETCH r.account a
            JOIN FETCH a.user
            JOIN FETCH r.category
            JOIN FETCH r.createdBy
            WHERE r.id = :id
            """)
    Optional<RecurringTransaction> findByIdWithDetails(@Param("id") Long id);

    // As regras ativas das contas de que a pessoa é DONA entram no
    // alerta diário de recorrente (RecurringAlertService): quem
    // recebe o aviso é o dono da conta, conforme o toggle dele —
    // inclusive de regra que um editor criou na conta conjunta.
    // Avisar o autor, como era antes, deixaria o dono sem saber do
    // vencimento na própria conta e avisaria o convidado de uma
    // conta que não é dele.
    @Query("""
            SELECT r FROM RecurringTransaction r
            JOIN FETCH r.account a
            JOIN FETCH r.category
            WHERE a.user.id = :ownerId
              AND r.active = true
            """)
    List<RecurringTransaction> findActiveByAccountOwnerId(
            @Param("ownerId") Long ownerId);

    // Limpeza da revogação: desativa as regras ativas que o convidado
    // criou naquela conta, para elas não continuarem gerando
    // lançamento na conta do dono depois que ele perder o acesso.
    // Regras do dono e de outros convidados não são tocadas, e regra
    // já pausada não conta. Devolve quantas foram desativadas.
    @Modifying
    @Query("""
            UPDATE RecurringTransaction r
            SET r.active = false
            WHERE r.account.id = :accountId
              AND r.createdBy.id = :createdById
              AND r.active = true
            """)
    int deactivateByAccountIdAndCreatedById(@Param("accountId") Long accountId,
                                            @Param("createdById") Long createdById);
}
