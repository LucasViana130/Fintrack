package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.response.BalanceEvolutionResponse;
import com.projeto.fintrack.dto.response.CategoryReportResponse;
import com.projeto.fintrack.dto.response.MonthlySummaryResponse;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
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
import java.util.stream.IntStream;

@Service
@RequiredArgsConstructor
public class ReportService {

    private final TransactionRepository transactionRepository;
    private final UserService userService;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MonthlySummaryResponse getMonthlySummary(int year, int month) {
        User user = userService.getAuthenticatedUser();

        LocalDate start = YearMonth.of(year, month).atDay(1);
        LocalDate endExclusive = start.plusMonths(1);

        BigDecimal income = transactionRepository.sumByUserAndTypeAndPeriod(
                user.getId(), TransactionType.INCOME, start, endExclusive);

        BigDecimal expense = transactionRepository.sumByUserAndTypeAndPeriod(
                user.getId(), TransactionType.EXPENSE, start, endExclusive);

        BigDecimal balance = income.subtract(expense);

        return new MonthlySummaryResponse(year, month, income, expense, balance);
    }

    @Transactional(readOnly = true)
    public List<CategoryReportResponse> getExpensesByCategory(LocalDate startDate, LocalDate endDate) {
        if (startDate.isAfter(endDate)) {
            throw new BusinessException("startDate deve ser anterior ou igual a endDate.");
        }

        User user = userService.getAuthenticatedUser();

        List<Object[]> results = transactionRepository.sumExpensesByCategory(
                user.getId(), startDate, endDate);

        BigDecimal totalExpenses = results.stream()
                .map(row -> (BigDecimal) row[3])
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return results.stream()
                .map(row -> {
                    Long categoryId = (Long) row[0];
                    String categoryName = (String) row[1];
                    String color = (String) row[2];
                    BigDecimal total = (BigDecimal) row[3];

                    double percentage = totalExpenses.compareTo(BigDecimal.ZERO) == 0
                            ? 0
                            : total.divide(totalExpenses, 4, RoundingMode.HALF_UP)
                            .multiply(BigDecimal.valueOf(100))
                            .doubleValue();

                    return new CategoryReportResponse(categoryId, categoryName, color, total, percentage);
                })
                .toList();
    }

    @Transactional(readOnly = true)
    public List<BalanceEvolutionResponse> getBalanceEvolution() {
        User user = userService.getAuthenticatedUser();

        YearMonth current = YearMonth.now(clock);
        YearMonth first = current.minusMonths(11);
        LocalDate startDate = first.atDay(1);

        Map<YearMonth, BalanceEvolutionResponse> byMonth = transactionRepository
                .findMonthlyEvolution(user.getId(), startDate)
                .stream()
                .collect(Collectors.toMap(
                        row -> YearMonth.of(((Number) row[0]).intValue(), ((Number) row[1]).intValue()),
                        row -> {
                            int year = ((Number) row[0]).intValue();
                            int month = ((Number) row[1]).intValue();
                            BigDecimal income = (BigDecimal) row[2];
                            BigDecimal expense = (BigDecimal) row[3];
                            return new BalanceEvolutionResponse(
                                    year, month, income, expense, income.subtract(expense));
                        }));

        return IntStream.range(0, 12)
                .mapToObj(first::plusMonths)
                .map(yearMonth -> byMonth.getOrDefault(yearMonth, new BalanceEvolutionResponse(
                        yearMonth.getYear(), yearMonth.getMonthValue(),
                        BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)))
                .toList();
    }
}
