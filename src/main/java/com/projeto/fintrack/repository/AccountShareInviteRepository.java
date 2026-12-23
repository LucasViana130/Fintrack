package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.AccountShareInvite;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Convites de compartilhamento. O token em claro nunca é gravado: o
 * aceite pelo link localiza o convite pelo hash, como na recuperação
 * de senha.
 *
 * <p>"Pendente" aqui é sempre {@code acceptedAt} e {@code revokedAt}
 * nulos; quem chama ainda confere o {@code expiresAt}, porque um
 * convite vencido continua pendente no papel até alguém olhar para
 * ele — e a resposta para ele é o mesmo erro genérico dos demais.
 */
public interface AccountShareInviteRepository extends JpaRepository<AccountShareInvite, Long> {

    /**
     * Busca pelo hash do token, com conta, dono e quem convidou
     * carregados (a prévia e o aceite precisam deles).
     *
     * <p>O bloqueio pessimista faz dois aceites simultâneos com o
     * mesmo link esperarem um pelo outro: o primeiro aceita, o
     * segundo enxerga o {@code acceptedAt} preenchido e é recusado.
     * Sem ele, o mesmo convite poderia ser aceito duas vezes.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"account", "account.user", "invitedBy"})
    Optional<AccountShareInvite> findByTokenHash(String tokenHash);

    /**
     * Mesma busca para a prévia pública, sem bloqueio: prévia é só
     * leitura (transação read-only nem aceita lock de escrita) e não
     * muda estado nenhum — quem precisa do bloqueio é o aceite.
     */
    @EntityGraph(attributePaths = {"account", "account.user", "invitedBy"})
    @Query("SELECT i FROM AccountShareInvite i WHERE i.tokenHash = :tokenHash")
    Optional<AccountShareInvite> findByTokenHashForPreview(
            @Param("tokenHash") String tokenHash);

    /** Mesmo bloqueio do aceite pelo link, para o aceite dentro do app. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"account", "account.user", "invitedBy"})
    @Query("SELECT i FROM AccountShareInvite i WHERE i.id = :id")
    Optional<AccountShareInvite> findByIdForUpdate(@Param("id") Long id);

    /** O convite pendente da conta para aquele e-mail, se houver. */
    Optional<AccountShareInvite> findByAccountIdAndInvitedEmailAndAcceptedAtIsNullAndRevokedAtIsNull(
            Long accountId, String invitedEmail);

    /** Convites pendentes da conta, para a tela do dono. */
    List<AccountShareInvite> findByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNullOrderByCreatedAtAsc(
            Long accountId);

    /** Quantos convites pendentes a conta tem (teto por conta). */
    long countByAccountIdAndAcceptedAtIsNullAndRevokedAtIsNull(Long accountId);

    /**
     * Quantos convites o dono criou desde um instante. É a base do
     * teto diário por dono: convite dispara e-mail e consome a mesma
     * quota gratuita da recuperação de senha e dos alertas.
     */
    long countByInvitedByIdAndCreatedAtAfter(Long invitedById, LocalDateTime since);

    /**
     * Convites pendentes e ainda válidos para um e-mail, com conta e
     * quem convidou carregados — a lista de "convites para mim"
     * dentro do app. Conta desativada não aparece: desativar encerra
     * o compartilhamento, e os convites dela são invalidados junto.
     */
    @Query("""
            SELECT i FROM AccountShareInvite i
            JOIN FETCH i.account a
            JOIN FETCH i.invitedBy
            WHERE i.invitedEmail = :email
              AND i.acceptedAt IS NULL
              AND i.revokedAt IS NULL
              AND i.expiresAt > :now
              AND a.active = true
            ORDER BY i.createdAt, i.id
            """)
    List<AccountShareInvite> findPendingForEmail(
            @Param("email") String email, @Param("now") LocalDateTime now);

    /**
     * Invalida os convites pendentes de uma conta (desativação da
     * conta pelo dono). Os já aceitos ficam como histórico.
     *
     * @return quantos convites foram invalidados agora
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE AccountShareInvite i SET i.revokedAt = :now
            WHERE i.account.id = :accountId
              AND i.acceptedAt IS NULL
              AND i.revokedAt IS NULL
            """)
    int revokePendingForAccount(@Param("accountId") Long accountId,
                                @Param("now") LocalDateTime now);

    /**
     * Invalida o convite pendente de uma conta para um e-mail
     * (revogação/saída do convidado: nenhum link antigo pode
     * ressuscitar o acesso).
     *
     * @return quantos convites foram invalidados agora
     */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE AccountShareInvite i SET i.revokedAt = :now
            WHERE i.account.id = :accountId
              AND i.invitedEmail = :email
              AND i.acceptedAt IS NULL
              AND i.revokedAt IS NULL
            """)
    int revokePendingForAccountAndEmail(@Param("accountId") Long accountId,
                                        @Param("email") String email,
                                        @Param("now") LocalDateTime now);
}
