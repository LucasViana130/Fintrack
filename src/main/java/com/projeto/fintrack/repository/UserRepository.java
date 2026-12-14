package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByEmail(String email);

    // Para a recuperação de senha: quem pede o link pode digitar o
    // e-mail com caixa diferente da do cadastro e continua sendo a
    // mesma conta.
    Optional<User> findByEmailIgnoreCase(String email);
    boolean existsByEmail(String email);
}
