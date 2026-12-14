package com.projeto.fintrack.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Um token de recuperação de senha emitido para um usuário.
 *
 * <p>O valor do token em si nunca é guardado: {@code tokenHash} é o
 * SHA-256 (hex) dele, como nos refresh tokens. O valor em claro só
 * existe no link enviado por e-mail.
 *
 * <p>{@code usedAt} nulo significa "ainda vale" (respeitada a
 * validade). Ele é preenchido quando a senha é redefinida e também
 * quando um pedido novo invalida os links anteriores — nos dois
 * casos, aquele link nunca mais funciona.
 */
@Entity
@Table(name = "password_reset_tokens")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PasswordResetToken {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** Nulo enquanto o link vale; preenchido no uso ou na invalidação. */
    @Column(name = "used_at")
    private LocalDateTime usedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
