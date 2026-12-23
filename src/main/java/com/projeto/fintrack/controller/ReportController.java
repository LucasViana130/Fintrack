package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.response.BalanceEvolutionResponse;
import com.projeto.fintrack.dto.response.CategoryReportResponse;
import com.projeto.fintrack.dto.response.MonthlySummaryResponse;
import com.projeto.fintrack.service.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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

    // accountId opcional nos três relatórios: sem ele, o relatório é
    // pessoal (só contas próprias); com ele, é o daquela conta, e
    // exige acesso a ela — conta compartilhada não mistura com o
    // pessoal de nenhum dos lados.
    @GetMapping("/monthly-summary")
    @Operation(summary = "Resumo financeiro mensal (receitas, despesas e saldo)",
            description = "Sem accountId, soma só as contas próprias. Com accountId, "
                    + "soma só aquela conta (exige acesso a ela).")
    public MonthlySummaryResponse getMonthlySummary(
            @RequestParam @Min(value = 2000, message = "year deve ser maior ou igual a 2000")
            @Max(value = 2100, message = "year deve ser menor ou igual a 2100") int year,
            @RequestParam @Min(value = 1, message = "month deve ser maior ou igual a 1")
            @Max(value = 12, message = "month deve ser menor ou igual a 12") int month,
            @Parameter(description = "Conta específica (própria ou compartilhada com você); "
                    + "sem ele, só contas próprias")
            @RequestParam(required = false) Long accountId) {
        return reportService.getMonthlySummary(year, month, accountId);
    }

    @GetMapping("/expenses-by-category")
    @Operation(summary = "Gastos agrupados por categoria no período",
            description = "Sem accountId, soma só as contas próprias. Com accountId, "
                    + "soma só aquela conta (exige acesso a ela).")
    public List<CategoryReportResponse> getExpensesByCategory(
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate startDate,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate endDate,
            @Parameter(description = "Conta específica (própria ou compartilhada com você); "
                    + "sem ele, só contas próprias")
            @RequestParam(required = false) Long accountId) {
        return reportService.getExpensesByCategory(startDate, endDate, accountId);
    }

    @GetMapping("/balance-evolution")
    @Operation(summary = "Evolução do saldo nos últimos 12 meses",
            description = "Retorna sempre os últimos 12 meses consecutivos, com zeros nos meses sem movimento. "
                    + "O campo balance é o resultado do mês (receitas menos despesas), não o saldo acumulado. "
                    + "Sem accountId, soma só as contas próprias; com accountId, só aquela conta "
                    + "(exige acesso a ela).")
    public List<BalanceEvolutionResponse> getBalanceEvolution(
            @Parameter(description = "Conta específica (própria ou compartilhada com você); "
                    + "sem ele, só contas próprias")
            @RequestParam(required = false) Long accountId) {
        return reportService.getBalanceEvolution(accountId);
    }
}
