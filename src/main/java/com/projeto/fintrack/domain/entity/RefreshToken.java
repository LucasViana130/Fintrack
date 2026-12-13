package com.projeto.fintrack.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Um refresh token emitido para um usuário.
 *
 * <p>O valor do token em si nunca é guardado: {@code tokenHash} é o
 * SHA-256 (hex) dele. Quem apresenta o token é identificado
 * recalculando o hash e procurando a linha correspondente.
 *
 * <p>{@code familyId} agrupa os tokens de uma mesma sessão (um login e
 * todas as rotações dele). Revogar a família derruba a sessão inteira,
 * que é a resposta ao logout, à troca de senha e à detecção de reuso
 * de um token já rotacionado.
 */
@Entity
@Table(name = "refresh_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RefreshToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "family_id", nullable = false, length = 36)
    private String familyId;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** Nulo enquanto o token vale; preenchido na revogação. */
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
