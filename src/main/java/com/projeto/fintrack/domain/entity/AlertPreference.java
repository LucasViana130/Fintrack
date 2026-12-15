package com.projeto.fintrack.domain.entity;

import jakarta.persistence.*;
import org.springframework.data.domain.Persistable;
import lombok.*;

import java.time.LocalDateTime;

/**
 * Preferências de alertas por e-mail de um usuário.
 *
 * <p>Uma linha por usuário, criada só quando ele altera algo nas
 * configurações. Usuário sem linha está com tudo desligado: alerta é
 * opt-in, ninguém recebe e-mail que não pediu. As opções de
 * recorrentes e resumo mensal já existem aqui para as próximas
 * fatias; por enquanto só o alerta de orçamento dispara envio.
 */
@Entity
@Table(name = "alert_preferences")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AlertPreference implements Persistable<Long> {

    // Como o id é o do usuário (atribuído, não gerado), o Spring Data
    // não sabe sozinho se a linha já existe: sem esta marca ele
    // tentaria merge numa linha nova e o Hibernate recusaria como
    // entidade detached. Quem cria a preferência marca newRow=true;
    // linha lida do banco nasce com false.
    @Transient
    @Builder.Default
    private boolean newRow = false;

    @Override
    public Long getId() {
        return userId;
    }

    @Override
    public boolean isNew() {
        return newRow;
    }


    // O próprio usuário é a chave: não faz sentido duas linhas de
    // preferência para a mesma pessoa. Guardamos só o id, sem
    // associação JPA: ninguém navega da preferência para o usuário,
    // e associar a entidade detached do principal quebraria o
    // persist da linha nova. A FK continua existindo no banco.
    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "budget_alerts_enabled", nullable = false)
    private boolean budgetAlertsEnabled;

    @Column(name = "recurring_alerts_enabled", nullable = false)
    private boolean recurringAlertsEnabled;

    @Column(name = "monthly_summary_enabled", nullable = false)
    private boolean monthlySummaryEnabled;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    @PreUpdate
    protected void onSave() {
        updatedAt = LocalDateTime.now();
    }
}
