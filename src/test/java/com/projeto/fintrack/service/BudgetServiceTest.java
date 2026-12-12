package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Budget;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.BudgetRequest;
import com.projeto.fintrack.dto.response.BudgetResponse;
import com.projeto.fintrack.repository.BudgetRepository;
import com.projeto.fintrack.repository.CategoryRepository;
import com.projeto.fintrack.repository.TransactionRepository;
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
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link BudgetService} (repositórios mockados).
 *
 * <p>O relógio é fixo em 15/03/2026: "mês corrente" nos cenários é
 * sempre março/2026, ou seja, o intervalo [01/03, 01/04). Assim o
 * teste não muda de comportamento conforme o dia em que roda.
 */
@ExtendWith(MockitoExtension.class)
class BudgetServiceTest {

    @Mock
    private BudgetRepository budgetRepository;
    @Mock
    private CategoryRepository categoryRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private UserService userService;

    private BudgetService service;
    private User user;
    private Category expenseCategory;

    @BeforeEach
    void setUp() {
        Clock fixedClock = Clock.fixed(
                Instant.parse("2026-03-15T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new BudgetService(budgetRepository, categoryRepository,
                transactionRepository, userService, fixedClock);
        user = TestFixtures.user(1L);
        expenseCategory = TestFixtures.category(10L, user);
    }

    // ---------- create ----------

    @Test
    @DisplayName("criar: orçamento válido já volta com gasto, restante e percentual do mês")
    void create_withExpenseCategory_returnsBudgetWithCurrentMonthSpending() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(budgetRepository.existsByUserIdAndCategoryId(1L, 10L)).willReturn(false);
        given(budgetRepository.save(any(Budget.class))).willAnswer(invocation -> {
            Budget budget = invocation.getArgument(0);
            budget.setId(100L);
            return budget;
        });
        given(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                eq(1L), eq(List.of(10L)), eq(LocalDate.of(2026, 3, 1)), eq(LocalDate.of(2026, 4, 1))))
                .willReturn(List.<Object[]>of(new Object[]{10L, new BigDecimal("200.00")}));

        BudgetResponse response = service.create(TestFixtures.budgetRequest(10L));

        assertThat(response.id()).isEqualTo(100L);
        assertThat(response.categoryName()).isEqualTo("Alimentação");
        assertThat(response.monthlyLimit()).isEqualByComparingTo("800.00");
        assertThat(response.spentThisMonth()).isEqualByComparingTo("200.00");
        assertThat(response.remaining()).isEqualByComparingTo("600.00");
        assertThat(response.percentageUsed()).isEqualByComparingTo("25.0");
    }

    @Test
    @DisplayName("criar: categoria padrão do sistema também pode ter orçamento")
    void create_withDefaultCategory_succeeds() {
        Category defaultCategory = TestFixtures.defaultCategory(20L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(categoryRepository.findAvailableByIdForUser(20L, 1L))
                .willReturn(Optional.of(defaultCategory));
        given(budgetRepository.existsByUserIdAndCategoryId(1L, 20L)).willReturn(false);
        given(budgetRepository.save(any(Budget.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                eq(1L), eq(List.of(20L)), any(), any()))
                .willReturn(List.of());

        BudgetResponse response = service.create(TestFixtures.budgetRequest(20L));

        // Sem gasto no mês, a categoria nem aparece na consulta
        // agrupada — e isso precisa virar zero, não erro.
        assertThat(response.spentThisMonth()).isEqualByComparingTo("0");
        assertThat(response.percentageUsed()).isEqualByComparingTo("0.0");
    }

    @Test
    @DisplayName("criar: categoria de receita é rejeitada")
    void create_withIncomeCategory_throwsBusinessException() {
        Category incomeCategory = TestFixtures.category(11L, user);
        incomeCategory.setType(TransactionType.INCOME);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(categoryRepository.findAvailableByIdForUser(11L, 1L))
                .willReturn(Optional.of(incomeCategory));

        assertThatThrownBy(() -> service.create(TestFixtures.budgetRequest(11L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("categoria de despesa");
        verify(budgetRepository, never()).save(any());
    }

    @Test
    @DisplayName("criar: segundo orçamento para a mesma categoria é rejeitado")
    void create_withDuplicateCategory_throwsBusinessException() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(budgetRepository.existsByUserIdAndCategoryId(1L, 10L)).willReturn(true);

        assertThatThrownBy(() -> service.create(TestFixtures.budgetRequest(10L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Já existe um orçamento");
        verify(budgetRepository, never()).save(any());
    }

    @Test
    @DisplayName("criar: categoria de outro usuário responde como não encontrada")
    void create_withOtherUsersCategory_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(categoryRepository.findAvailableByIdForUser(99L, 1L))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.create(TestFixtures.budgetRequest(99L)))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(budgetRepository, never()).save(any());
    }

    // ---------- listAll ----------

    @Test
    @DisplayName("listar: calcula gasto, restante e percentual de cada orçamento, inclusive estourado")
    void listAll_withBudgets_calculatesSpendingRemainingAndPercentage() {
        Category transport = TestFixtures.category(12L, user);
        transport.setName("Transporte");
        Budget food = TestFixtures.budget(user, expenseCategory);
        food.setId(100L);
        Budget transportBudget = TestFixtures.budget(user, transport);
        transportBudget.setId(101L);
        transportBudget.setMonthlyLimit(new BigDecimal("300.00"));

        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByUserIdOrderByCategoryNameAsc(1L))
                .willReturn(List.of(food, transportBudget));
        given(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                eq(1L), eq(List.of(10L, 12L)), eq(LocalDate.of(2026, 3, 1)), eq(LocalDate.of(2026, 4, 1))))
                .willReturn(List.of(
                        new Object[]{10L, new BigDecimal("666.66")},
                        new Object[]{12L, new BigDecimal("450.00")}));

        List<BudgetResponse> responses = service.listAll();

        assertThat(responses).hasSize(2);
        // 666,66 de 800 = 83,3325% -> 83.3 com uma casa decimal.
        assertThat(responses.get(0).spentThisMonth()).isEqualByComparingTo("666.66");
        assertThat(responses.get(0).remaining()).isEqualByComparingTo("133.34");
        assertThat(responses.get(0).percentageUsed()).isEqualByComparingTo("83.3");
        // Estourado: restante negativo e percentual acima de 100,
        // sem travar em nenhum dos dois.
        assertThat(responses.get(1).remaining()).isEqualByComparingTo("-150.00");
        assertThat(responses.get(1).percentageUsed()).isEqualByComparingTo("150.0");
    }

    @Test
    @DisplayName("listar: sem orçamentos devolve lista vazia sem consultar gastos")
    void listAll_withoutBudgets_returnsEmpty() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByUserIdOrderByCategoryNameAsc(1L)).willReturn(List.of());

        assertThat(service.listAll()).isEmpty();
        verify(transactionRepository, never())
                .sumExpensesByCategoryIdsAndPeriod(any(), any(), any(), any());
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualizar: trocar só o limite mantendo a categoria é permitido")
    void update_keepingSameCategory_succeeds() {
        Budget budget = TestFixtures.budget(user, expenseCategory);
        budget.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(budget));
        given(categoryRepository.findAvailableByIdForUser(10L, 1L))
                .willReturn(Optional.of(expenseCategory));
        given(budgetRepository.existsByUserIdAndCategoryIdAndIdNot(1L, 10L, 100L))
                .willReturn(false);
        given(budgetRepository.save(any(Budget.class))).willAnswer(invocation -> invocation.getArgument(0));
        given(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                eq(1L), eq(List.of(10L)), any(), any()))
                .willReturn(List.<Object[]>of(new Object[]{10L, new BigDecimal("400.00")}));

        BudgetResponse response = service.update(100L,
                new BudgetRequest(10L, new BigDecimal("1000.00")));

        assertThat(response.monthlyLimit()).isEqualByComparingTo("1000.00");
        assertThat(response.percentageUsed()).isEqualByComparingTo("40.0");
    }

    @Test
    @DisplayName("atualizar: mover para categoria que já tem orçamento é rejeitado")
    void update_toCategoryWithBudget_throwsBusinessException() {
        Budget budget = TestFixtures.budget(user, expenseCategory);
        budget.setId(100L);
        Category transport = TestFixtures.category(12L, user);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(budget));
        given(categoryRepository.findAvailableByIdForUser(12L, 1L))
                .willReturn(Optional.of(transport));
        given(budgetRepository.existsByUserIdAndCategoryIdAndIdNot(1L, 12L, 100L))
                .willReturn(true);

        assertThatThrownBy(() -> service.update(100L, TestFixtures.budgetRequest(12L)))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Já existe um orçamento");
        verify(budgetRepository, never()).save(any());
    }

    @Test
    @DisplayName("atualizar: orçamento de outro usuário responde como não encontrado")
    void update_withOtherUsersBudget_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByIdAndUserId(999L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.update(999L, TestFixtures.budgetRequest(10L)))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------- delete ----------

    @Test
    @DisplayName("excluir: remove o orçamento do usuário")
    void delete_withOwnBudget_removesIt() {
        Budget budget = TestFixtures.budget(user, expenseCategory);
        budget.setId(100L);
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByIdAndUserId(100L, 1L)).willReturn(Optional.of(budget));

        service.delete(100L);

        verify(budgetRepository).delete(budget);
    }

    @Test
    @DisplayName("excluir: orçamento inexistente responde como não encontrado")
    void delete_withMissingBudget_throwsNotFound() {
        given(userService.getAuthenticatedUser()).willReturn(user);
        given(budgetRepository.findByIdAndUserId(999L, 1L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(999L))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(budgetRepository, never()).delete(any());
    }
}
