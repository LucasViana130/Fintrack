package com.projeto.fintrack.domain.entity;

import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Regra de um lançamento que se repete todo mês: salário, aluguel,
 * assinatura.
 *
 * <p>A regra em si não é dinheiro movimentado — quem movimenta são
 * as transações geradas a partir dela, uma por mês, ligadas de volta
 * por {@code Transaction.recurring}. Editar a regra (valor, dia,
 * descrição) só afeta ocorrências futuras; o histórico já gerado
 * fica como está, porque ele representa o que de fato aconteceu.
 *
 * <p>{@code startMonth} (yyyy-MM) marca a partir de qual mês a regra
 * gera. {@code dayOfMonth} pode ser 31: em meses mais curtos a
 * ocorrência cai no último dia do mês.
 */
@Entity
@Table(name = "recurring_transactions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RecurringTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // Quem lançou (autoria), não quem é dono da conta: com o
    // compartilhamento, editor lança na conta do dono e o extrato
    // precisa continuar sabendo quem foi. Visibilidade é por
    // acesso à conta, não por este campo.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", nullable = false)
    private User createdBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "account_id", nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TransactionType type;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    private String description;

    @Column(name = "day_of_month", nullable = false)
    private Integer dayOfMonth;

    /** Pausada (false) não gera ocorrências novas; as já geradas ficam. */
    @Column(nullable = false)
    @Builder.Default
    private Boolean active = true;

    @Column(name = "start_month", nullable = false, length = 7)
    private String startMonth;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
