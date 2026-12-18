package com.projeto.fintrack.domain.entity;

import com.projeto.fintrack.domain.enums.ShareRole;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Convite para uma pessoa passar a ter acesso a uma conta.
 *
 * <p>Convite e acesso vigente são tabelas separadas de propósito:
 * o convite é um token com validade (aceitar cria a linha em
 * {@code account_shares}), enquanto o acesso é um fato vigente que
 * toda consulta de autorização lê. Como nos refresh tokens e na
 * recuperação de senha, só o SHA-256 do token é guardado — o valor
 * em claro só existe no link enviado por e-mail.
 *
 * <p>{@code acceptedAt} e {@code revokedAt} nulos significam
 * "pendente" (respeitado o {@code expiresAt}). O índice parcial
 * {@code uq_invite_pending} garante no máximo um pendente por
 * conta+e-mail; os encerrados ficam como histórico.
 *
 * <p>Os endpoints que criam e aceitam convites chegam numa fatia
 * posterior do compartilhamento; a entidade nasce junto da tabela
 * para o Hibernate validar o schema inteiro desde já.
 */
@Entity
@Table(name = "account_share_invites")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AccountShareInvite {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    /** E-mail convidado, normalizado (trim + minúsculas) na escrita. */
    @Column(name = "invited_email", nullable = false)
    private String invitedEmail;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ShareRole role;

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    private String tokenHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    /** Nulo enquanto pendente; preenchido quando o convite é aceito. */
    @Column(name = "accepted_at")
    private LocalDateTime acceptedAt;

    /** Nulo enquanto pendente; preenchido no cancelamento/reenvio. */
    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    /** Quem convidou (o dono da conta). */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invited_by", nullable = false)
    private User invitedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
