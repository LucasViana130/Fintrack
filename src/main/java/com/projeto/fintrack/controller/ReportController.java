package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.response.BalanceEvolutionResponse;
import com.projeto.fintrack.dto.response.CategoryReportResponse;
import com.projeto.fintrack.dto.response.MonthlySummaryResponse;
import com.projeto.fintrack.service.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/reports")
@Validated
@RequiredArgsConstructor
@Tag(name = "Relatórios", description = "Relatórios financeiros")
@SecurityRequirement(name = "Bearer Authentication")
public class ReportController {

    private final ReportService reportService;

    @GetMapping("/monthly-summary")
    @Operation(summary = "Resumo financeiro mensal (receitas, despesas e saldo)")
    public MonthlySummaryResponse getMonthlySummary(
            @RequestParam @Min(value = 2000, message = "year deve ser maior ou igual a 2000")
            @Max(value = 2100, message = "year deve ser menor ou igual a 2100") int year,
            @RequestParam @Min(value = 1, message = "month deve ser maior ou igual a 1")
            @Max(value = 12, message = "month deve ser menor ou igual a 12") int month) {
        return reportService.getMonthlySummary(year, month);
    }

    @GetMapping("/expenses-by-category")
    @Operation(summary = "Gastos agrupados por categoria no período")
    public List<CategoryReportResponse> getExpensesByCategory(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate) {
        return reportService.getExpensesByCategory(startDate, endDate);
    }

    @GetMapping("/balance-evolution")
    @Operation(summary = "Evolução do saldo nos últimos 12 meses",
            description = "Retorna sempre os últimos 12 meses consecutivos, com zeros nos meses sem movimento. "
                    + "O campo balance é o resultado do mês (receitas menos despesas), não o saldo acumulado.")
    public List<BalanceEvolutionResponse> getBalanceEvolution() {
        return reportService.getBalanceEvolution();
    }
}