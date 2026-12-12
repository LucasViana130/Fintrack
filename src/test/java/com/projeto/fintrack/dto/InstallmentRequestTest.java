package com.projeto.fintrack.dto;

import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.support.TestFixtures;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Validação de entrada do parcelamento, sem Spring: o Bean Validation
 * é o mesmo que o {@code @Valid} do controller dispara, então o que
 * falha aqui falharia com 400 na API.
 */
class InstallmentRequestTest {

    private final Validator validator =
            Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    @DisplayName("número de parcelas fora de 2..48 falha na validação")
    void installments_outOfRange_failsValidation() {
        InstallmentRequest one = requestWithInstallments(1);
        InstallmentRequest many = requestWithInstallments(49);

        assertThat(validator.validate(one))
                .anyMatch(v -> v.getPropertyPath().toString().equals("installments"));
        assertThat(validator.validate(many))
                .anyMatch(v -> v.getPropertyPath().toString().equals("installments"));
    }

    @Test
    @DisplayName("requisição válida de parcelamento passa na validação")
    void installments_validRequest_passesValidation() {
        assertThat(validator.validate(TestFixtures.installmentRequest(10L, 20L))).isEmpty();
        assertThat(validator.validate(requestWithInstallments(2))).isEmpty();
        assertThat(validator.validate(requestWithInstallments(48))).isEmpty();
    }

    private InstallmentRequest requestWithInstallments(int installments) {
        return new InstallmentRequest(10L, 20L, TransactionType.EXPENSE,
                new BigDecimal("100.00"), installments, "Notebook", LocalDate.of(2026, 3, 10));
    }
}
