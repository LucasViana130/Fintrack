package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);

    // E-mail é identidade e não distingue caixa: cadastro grava
    // normalizado (trim + minúsculas) e toda busca compara ignorando
    // caixa, para "Maria@x.com" e "maria@x.com" serem a mesma conta
    // — pré-requisito do convite de compartilhamento por e-mail.
    Optional<User> findByEmailIgnoreCase(String email);

    boolean existsByEmailIgnoreCase(String email);
}
