package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.PasswordResetToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, Long> {

    /**
     * Busca o token pelo hash, já trazendo o dono junto (a redefinição
     * troca a senha dele).
     *
     * <p>O bloqueio pessimista de escrita faz duas redefinições
     * simultâneas com o mesmo link esperarem uma pela outra: a
     * primeira usa o token; a segunda, ao destravar, enxerga o
     * {@code used_at} preenchido e é recusada. Sem o bloqueio, o
     * mesmo link poderia trocar a senha duas vezes.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "user")
    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    /**
     * Invalida todos os links ainda não usados de um usuário. Chamado
     * a cada pedido novo: só o link mais recente funciona, então um
     * e-mail antigo encaminhado ou vazado não serve mais.
     *
     * @return quantos tokens foram invalidados agora
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE PasswordResetToken t SET t.usedAt = :now "
            + "WHERE t.user.id = :userId AND t.usedAt IS NULL")
    int invalidateUnusedForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    /**
     * Quantos links foram emitidos para o usuário desde um instante.
     * É a base do limite por e-mail: sem ele, alguém poderia pedir
     * recuperação para o e-mail de outra pessoa repetidamente,
     * trocando de IP para furar o rate limit, e encher a caixa de
     * entrada dela de links.
     */
    long countByUserIdAndCreatedAtAfter(Long userId, LocalDateTime since);
}
