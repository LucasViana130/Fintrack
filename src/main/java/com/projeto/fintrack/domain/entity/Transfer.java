package com.projeto.fintrack.domain.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Movimentação de dinheiro entre duas contas do mesmo usuário.
 *
 * <p>Não é receita nem despesa: o patrimônio total não muda, só a
 * distribuição entre as contas. Por isso ela não entra nos relatórios
 * mensais, mas entra no cálculo do saldo de cada conta envolvida.
 */
@Entity
@Table(name = "transfers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Transfer {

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

    /** Conta de onde o dinheiro sai. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "from_account_id", nullable = false)
    private Account fromAccount;

    /** Conta onde o dinheiro entra. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "to_account_id", nullable = false)
    private Account toAccount;

    @Column(nullable = false, precision = 15, scale = 2)
    private BigDecimal amount;

    private String description;

    @Column(nullable = false)
    private LocalDate date;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
