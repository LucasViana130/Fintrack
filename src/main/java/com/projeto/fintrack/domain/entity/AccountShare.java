package com.projeto.fintrack.domain.entity;

import com.projeto.fintrack.domain.enums.ShareRole;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Acesso vigente de uma pessoa convidada a uma conta que não é dela.
 *
 * <p>O dono nunca aparece aqui: dono é o {@code user} da própria
 * conta, com papel implícito de {@code OWNER}. Esta linha só existe
 * para convidados, como {@link ShareRole#VIEWER} (só lê) ou
 * {@link ShareRole#EDITOR} (lê e lança). Revogar o acesso apaga a
 * linha, e como a permissão é consultada no banco a cada requisição
 * (nunca vai no JWT), a revogação vale já na requisição seguinte.
 */
@Entity
@Table(name = "account_shares")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AccountShare {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    /** A pessoa convidada — nunca o dono da conta. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ShareRole role;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    /** Última troca de papel; na criação, igual ao {@code createdAt}. */
    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = now;
        }
        if (updatedAt == null) {
            updatedAt = now;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
