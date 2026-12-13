package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.RefreshToken;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    /**
     * Busca o token pelo hash, já trazendo o dono junto (a resposta da
     * renovação inclui os dados do usuário).
     *
     * <p>O bloqueio pessimista de escrita faz duas renovações
     * simultâneas com o mesmo token esperarem uma pela outra: a
     * primeira rotaciona e revoga; a segunda, ao destravar, enxerga o
     * token revogado e cai na detecção de reuso. Sem o bloqueio, as
     * duas poderiam passar juntas e emitir dois pares válidos a partir
     * do mesmo token, furando a rotação.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "user")
    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /**
     * Revoga todos os tokens ainda válidos de uma família de uma vez.
     * Usado no logout e na detecção de reuso.
     *
     * @return quantos tokens foram revogados agora
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now "
            + "WHERE t.familyId = :familyId AND t.revokedAt IS NULL")
    int revokeFamily(@Param("familyId") String familyId, @Param("now") LocalDateTime now);

    /**
     * Revoga todas as sessões de um usuário. Usado na troca de senha:
     * quem trocou a senha não quer nenhuma sessão antiga viva.
     *
     * @return quantos tokens foram revogados agora
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now "
            + "WHERE t.user.id = :userId AND t.revokedAt IS NULL")
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now);
}
