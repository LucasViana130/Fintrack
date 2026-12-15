package com.projeto.fintrack.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Registro de um alerta por e-mail já enviado (ou reservado para
 * envio).
 *
 * <p>A {@code dedupKey} identifica o alerta de forma única para o
 * usuário — por exemplo, {@code BUDGET:7:2026-12:80} é o aviso de
 * 80% do orçamento da categoria 7 em dezembro de 2026. Junto com a
 * UNIQUE(user_id, dedup_key) do banco, é ela que garante que o mesmo
 * alerta nunca saia duas vezes, mesmo com checagens simultâneas ou
 * com o gasto oscilando para baixo e para cima da faixa no mês.
 */
@Entity
@Table(name = "email_alert_sends",
        uniqueConstraints = @UniqueConstraint(columnNames = {"user_id", "dedup_key"}))
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class EmailAlertSend {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    /** Tipo do alerta, ex.: {@code BUDGET}. Texto livre para as próximas fatias. */
    @Column(name = "alert_type", nullable = false, length = 40)
    private String alertType;

    @Column(name = "dedup_key", nullable = false, length = 160)
    private String dedupKey;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private LocalDateTime sentAt;

    @PrePersist
    protected void onCreate() {
        sentAt = LocalDateTime.now();
    }
}
