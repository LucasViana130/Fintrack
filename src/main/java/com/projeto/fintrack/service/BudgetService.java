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
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Regras dos orçamentos por categoria.
 *
 * <p>Um orçamento é um limite mensal recorrente: vale para todo mês.
 * O gasto do mês corrente nunca é guardado — é calculado na leitura,
 * somando as despesas da categoria no mês atual (relógio injetável,
 * para o teste poder fixar "hoje" e para o fuso configurado valer).
 */
@Service
@RequiredArgsConstructor
public class BudgetService {

    private final BudgetRepository budgetRepository;
    private final CategoryRepository categoryRepository;
    private final TransactionRepository transactionRepository;
    private final UserService userService;
    private final Clock clock;

    @Transactional
    public BudgetResponse create(BudgetRequest request) {
        User user = userService.getAuthenticatedUser();
        Category category = getCategoryAvailableForUser(request.categoryId(), user.getId());
        validateExpenseCategory(category);

        if (budgetRepository.existsByUserIdAndCategoryId(user.getId(), category.getId())) {
            throw new BusinessException(
                    "Já existe um orçamento para a categoria \"" + category.getName() + "\".");
        }

        Budget budget = Budget.builder()
                .user(user)
                .category(category)
                .monthlyLimit(request.monthlyLimit())
                .build();

        return toResponseWithCurrentMonthSpending(budgetRepository.save(budget), user.getId());
    }

    @Transactional(readOnly = true)
    public List<BudgetResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        List<Budget> budgets = budgetRepository.findByUserIdOrderByCategoryNameAsc(user.getId());
        if (budgets.isEmpty()) {
            return List.of();
        }

        // Uma consulta agrupada traz o gasto de todas as categorias
        // orçadas; sem isso seria uma consulta por orçamento.
        Map<Long, BigDecimal> spentByCategory = spentThisMonthByCategory(
                user.getId(),
                budgets.stream().map(b -> b.getCategory().getId()).toList());

        return budgets.stream()
                .map(budget -> toResponse(budget,
                        spentByCategory.getOrDefault(budget.getCategory().getId(), BigDecimal.ZERO)))
                .toList();
    }

    @Transactional
    public BudgetResponse update(Long id, BudgetRequest request) {
        User user = userService.getAuthenticatedUser();
        Budget budget = getBudgetOfUser(id, user.getId());
        Category category = getCategoryAvailableForUser(request.categoryId(), user.getId());
        validateExpenseCategory(category);

        if (budgetRepository.existsByUserIdAndCategoryIdAndIdNot(
                user.getId(), category.getId(), budget.getId())) {
            throw new BusinessException(
                    "Já existe um orçamento para a categoria \"" + category.getName() + "\".");
        }

        budget.setCategory(category);
        budget.setMonthlyLimit(request.monthlyLimit());

        return toResponseWithCurrentMonthSpending(budgetRepository.save(budget), user.getId());
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        budgetRepository.delete(getBudgetOfUser(id, user.getId()));
    }

    /**
     * Soma das despesas do mês corrente por categoria. O mês vem do
     * relógio injetável (fuso America/Sao_Paulo por padrão): perto da
     * virada do mês, é esse fuso que decide a qual mês uma despesa
     * pertence para fins de orçamento.
     */
    private Map<Long, BigDecimal> spentThisMonthByCategory(Long userId, List<Long> categoryIds) {
        LocalDate start = YearMonth.now(clock).atDay(1);
        LocalDate endExclusive = start.plusMonths(1);
        return transactionRepository
                .sumExpensesByCategoryIdsAndPeriod(userId, categoryIds, start, endExclusive)
                .stream()
                .collect(Collectors.toMap(
                        row -> ((Number) row[0]).longValue(),
                        row -> (BigDecimal) row[1]));
    }

    private BudgetResponse toResponseWithCurrentMonthSpending(Budget budget, Long userId) {
        BigDecimal spent = spentThisMonthByCategory(userId, List.of(budget.getCategory().getId()))
                .getOrDefault(budget.getCategory().getId(), BigDecimal.ZERO);
        return toResponse(budget, spent);
    }

    private BudgetResponse toResponse(Budget budget, BigDecimal spentThisMonth) {
        BigDecimal limit = budget.getMonthlyLimit();
        // Percentual com uma casa decimal (ex.: 83.3). Pode passar de
        // 100 quando o limite estoura — a interface usa isso para
        // pintar a barra de vermelho, então nada de travar em 100 aqui.
        BigDecimal percentageUsed = spentThisMonth
                .multiply(BigDecimal.valueOf(100))
                .divide(limit, 1, RoundingMode.HALF_UP);
        return new BudgetResponse(
                budget.getId(),
                budget.getCategory().getId(),
                budget.getCategory().getName(),
                limit,
                spentThisMonth,
                limit.subtract(spentThisMonth),
                percentageUsed);
    }

    private void validateExpenseCategory(Category category) {
        // Orçamento limita gasto; categoria de receita não tem o que
        // limitar. Sem esta trava, o usuário criaria um orçamento que
        // nunca enche, porque o cálculo só soma despesas.
        if (category.getType() != TransactionType.EXPENSE) {
            throw new BusinessException(
                    "Orçamento só pode ser criado para categoria de despesa.");
        }
    }

    private Budget getBudgetOfUser(Long budgetId, Long userId) {
        return budgetRepository.findByIdAndUserId(budgetId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Orçamento", budgetId));
    }

    private Category getCategoryAvailableForUser(Long categoryId, Long userId) {
        // Categoria padrão do sistema (user null) ou do próprio
        // usuário, seguindo o mesmo acesso do restante da API.
        // Categoria de outro usuário responde como "não encontrada".
        return categoryRepository.findAvailableByIdForUser(categoryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Categoria", categoryId));
    }
}
