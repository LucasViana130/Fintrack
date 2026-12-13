package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.SavingsGoal;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.SavingsGoalDepositRequest;
import com.projeto.fintrack.dto.request.SavingsGoalRequest;
import com.projeto.fintrack.dto.response.SavingsGoalResponse;
import com.projeto.fintrack.repository.SavingsGoalRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link SavingsGoalService} (repositório mockado).
 *
 * <p>O relógio é fixo em 15/03/2026: os cenários de prazo contam os
 * meses a partir de março/2026, sem depender do dia em que o teste
 * roda.
 */
@ExtendWith(MockitoExtension.class)
class SavingsGoalServiceTest {

    @Mock
    private SavingsGoalRepository savingsGoalRepository;
    @Mock
    private UserService userService;

    private SavingsGoalService service;
    private User user;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new SavingsGoalService(savingsGoalRepository, userService, fixedClock);
        user = TestFixtures.user(1L);
    }

    // ---------- create / list / get ----------

    @Test
    @DisplayName("criar: meta sem prazo volta com percentual e restante, sem sugestão mensal")
    void create_withoutTargetDate_returnsProgressAndRemaining() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.save(any(SavingsGoal.class))).willAnswer(invocation -> {
            SavingsGoal goal = invocation.getArgument(0);
            goal.setId(100L);
            return goal;
        });

        SavingsGoalResponse response = service.create(TestFixtures.savingsGoalRequest());

        assertThat(response.id()).isEqualTo(100L);
        assertThat(response.name()).isEqualTo("Entrada da casa");
        assertThat(response.progressPercent()).isEqualByComparingTo("75.0");
        assertThat(response.remainingAmount()).isEqualByComparingTo("20000.00");
        // Sem prazo não há aporte mensal a sugerir.
        assertThat(response.monthsRemaining()).isNull();
        assertThat(response.suggestedMonthlyAmount()).isNull();
    }

    @Test
    @DisplayName("listar: percentual pode passar de 100 e restante não fica negativo")
    void listAll_goalExceeded_capsRemainingAtZero() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        goal.setCurrentAmount(new BigDecimal("88000.00"));
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByUserIdOrderByTargetDateAscNameAsc(1L))
                .willReturn(List.of(goal));

        List<SavingsGoalResponse> responses = service.listAll();

        assertThat(responses).hasSize(1);
        assertThat(responses.get(0).progressPercent()).isEqualByComparingTo("110.0");
        assertThat(responses.get(0).remainingAmount()).isEqualByComparingTo("0");
    }

    @Test
    @DisplayName("consultar: meta de outro usuário responde como não encontrada")
    void getById_withOtherUsersGoal_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(999L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.getById(999L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- update / delete ----------

    @Test
    @DisplayName("atualizar: troca nome, alvo, guardado e prazo")
    void update_withValidRequest_updatesGoal() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SavingsGoalResponse response = service.update(100L, new SavingsGoalRequest(
                "Casamento", new BigDecimal("30000.00"), new BigDecimal("15000.00"),
                LocalDate.of(2026, 9, 30)));

        assertThat(response.name()).isEqualTo("Casamento");
        assertThat(response.progressPercent()).isEqualByComparingTo("50.0");
        assertThat(response.remainingAmount()).isEqualByComparingTo("15000.00");
        // Março -> setembro são 6 meses: 15.000 / 6 = 2.500 por mês.
        assertThat(response.monthsRemaining()).isEqualTo(6);
        assertThat(response.suggestedMonthlyAmount()).isEqualByComparingTo("2500.00");
    }

    @Test
    @DisplayName("excluir: remove a meta do usuário")
    void delete_withOwnGoal_removesIt() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));

        service.delete(100L);

        verify(savingsGoalRepository).delete(goal);
    }

    @Test
    @DisplayName("excluir: meta inexistente responde como não encontrada")
    void delete_withMissingGoal_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(999L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(999L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(savingsGoalRepository, never()).delete(any());
    }

    // ---------- deposit ----------

    @Test
    @DisplayName("aportar: valor positivo soma ao guardado e recalcula o progresso")
    void deposit_positiveAmount_addsToCurrentAmount() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SavingsGoalResponse response = service.deposit(100L,
                new SavingsGoalDepositRequest(new BigDecimal("5000.00")));

        assertThat(response.currentAmount()).isEqualByComparingTo("65000.00");
        assertThat(response.progressPercent()).isEqualByComparingTo("81.3");
        assertThat(response.remainingAmount()).isEqualByComparingTo("15000.00");
    }

    @Test
    @DisplayName("retirar: valor negativo diminui o guardado")
    void deposit_negativeAmount_withdrawsFromCurrentAmount() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SavingsGoalResponse response = service.deposit(100L,
                new SavingsGoalDepositRequest(new BigDecimal("-10000.00")));

        assertThat(response.currentAmount()).isEqualByComparingTo("50000.00");
    }

    @Test
    @DisplayName("retirar: mais do que foi guardado é recusado e nada é salvo")
    void deposit_withdrawalAboveCurrentAmount_throwsBusinessException() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));

        assertThatThrownBy(() -> service.deposit(100L,
                new SavingsGoalDepositRequest(new BigDecimal("-60000.01"))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("retirar mais do que já foi guardado");
        verify(savingsGoalRepository, never()).save(any());
    }

    @Test
    @DisplayName("aportar: zero é recusado")
    void deposit_zeroAmount_throwsBusinessException() {
        SavingsGoal goal = TestFixtures.savingsGoal(user);
        goal.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(goal));

        assertThatThrownBy(() -> service.deposit(100L,
                new SavingsGoalDepositRequest(BigDecimal.ZERO)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("não pode ser zero");
        verify(savingsGoalRepository, never()).save(any());
    }

    @Test
    @DisplayName("aportar: meta de outro usuário responde como não encontrada")
    void deposit_withOtherUsersGoal_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.findByIdAndUserId(999L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.deposit(999L,
                new SavingsGoalDepositRequest(new BigDecimal("100.00"))))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- aporte mensal sugerido ----------

    @Test
    @DisplayName("sugerido: restante dividido pelos meses, arredondando para cima em centavos")
    void create_withTargetDate_suggestsMonthlyAmountRoundedUp() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        // Faltam 1.000 e o prazo é daqui a 3 meses (março -> junho):
        // 333,333... vira 333,34 para a meta fechar sem faltar.
        SavingsGoalResponse response = service.create(new SavingsGoalRequest(
                "Viagem", new BigDecimal("1000.00"), BigDecimal.ZERO,
                LocalDate.of(2026, 6, 20)));

        assertThat(response.monthsRemaining()).isEqualTo(3);
        assertThat(response.suggestedMonthlyAmount()).isEqualByComparingTo("333.34");
    }

    @Test
    @DisplayName("sugerido: prazo neste mês sugere guardar tudo o que falta")
    void create_withTargetDateThisMonth_suggestsFullRemaining() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SavingsGoalResponse response = service.create(new SavingsGoalRequest(
                "Viagem", new BigDecimal("1000.00"), new BigDecimal("250.00"),
                LocalDate.of(2026, 3, 31)));

        assertThat(response.monthsRemaining()).isZero();
        assertThat(response.suggestedMonthlyAmount()).isEqualByComparingTo("750.00");
    }

    @Test
    @DisplayName("sugerido: meta vencida sugere guardar tudo o que falta")
    void create_withPastTargetDate_suggestsFullRemaining() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        // Data passada é aceita de propósito: a meta nasce vencida
        // e a sugestão é o restante inteiro, sem meses pela frente.
        SavingsGoalResponse response = service.create(new SavingsGoalRequest(
                "Viagem", new BigDecimal("1000.00"), new BigDecimal("250.00"),
                LocalDate.of(2026, 1, 10)));

        assertThat(response.monthsRemaining()).isZero();
        assertThat(response.suggestedMonthlyAmount()).isEqualByComparingTo("750.00");
    }

    @Test
    @DisplayName("sugerido: meta já alcançada sugere zero, mesmo com prazo")
    void create_goalAlreadyReached_suggestsZero() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(savingsGoalRepository.save(any(SavingsGoal.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        SavingsGoalResponse response = service.create(new SavingsGoalRequest(
                "Reserva", new BigDecimal("1000.00"), new BigDecimal("1000.00"),
                LocalDate.of(2026, 12, 31)));

        assertThat(response.remainingAmount()).isEqualByComparingTo("0");
        assertThat(response.suggestedMonthlyAmount()).isEqualByComparingTo("0.00");
    }
}
