package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.AccountShareInvite;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

/**
 * Convites de compartilhamento. Os endpoints de convite chegam numa
 * fatia posterior; por enquanto o repositório existe junto da tabela
 * e já expõe a busca pelo hash do token, que é como o aceite pelo
 * link vai localizar o convite (o valor em claro nunca é gravado).
 */
public interface AccountShareInviteRepository extends JpaRepository<AccountShareInvite, Long> {

    Optional<AccountShareInvite> findByTokenHash(String tokenHash);
}
