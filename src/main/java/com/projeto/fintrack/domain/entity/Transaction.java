package com.projeto.fintrack.domain.entity;

import com.projeto.fintrack.domain.enums.TransactionType;
import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "transactions")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Transaction {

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

    @Column(nullable = false)
    private LocalDate date;

    /**
     * Regra recorrente que gerou esta transação, quando for o caso.
     * Transação manual tem este campo nulo. Se a regra for excluída,
     * o banco zera o vínculo (ON DELETE SET NULL) e o histórico fica.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "recurring_id")
    private RecurringTransaction recurring;

    /**
     * Mês (yyyy-MM) que esta ocorrência representa. Junto com
     * {@code recurring} forma a chave única que impede gerar a mesma
     * ocorrência duas vezes.
     */
    @Column(name = "reference_month", length = 7)
    private String referenceMonth;

    /**
     * Grupo do parcelamento ao qual esta parcela pertence (UUID
     * gerado na criação da compra parcelada). Transação comum tem
     * este campo e os dois abaixo nulos. É pelo grupo que se exclui
     * o parcelamento inteiro de uma vez.
     */
    @Column(name = "installment_group_id", length = 36)
    private String installmentGroupId;

    /** Número desta parcela dentro do grupo, começando em 1. */
    @Column(name = "installment_number")
    private Integer installmentNumber;

    /** Quantidade total de parcelas do grupo. */
    @Column(name = "installment_total")
    private Integer installmentTotal;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
