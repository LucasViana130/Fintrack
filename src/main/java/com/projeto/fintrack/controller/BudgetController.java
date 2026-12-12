package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.BudgetRequest;
import com.projeto.fintrack.dto.response.BudgetResponse;
import com.projeto.fintrack.service.BudgetService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/budgets")
@RequiredArgsConstructor
@Tag(name = "Orçamentos", description = "Limites mensais de gasto por categoria de despesa")
@SecurityRequirement(name = "Bearer <redacted>")
public class BudgetController {

    private final BudgetService budgetService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Criar orçamento para uma categoria de despesa")
    public BudgetResponse create(@Valid @RequestBody BudgetRequest request) {
        return budgetService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar orçamentos com o gasto do mês corrente")
    public List<BudgetResponse> listAll() {
        return budgetService.listAll();
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar orçamento")
    public BudgetResponse update(@PathVariable Long id, @Valid @RequestBody BudgetRequest request) {
        return budgetService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Excluir orçamento")
    public void delete(@PathVariable Long id) {
        budgetService.delete(id);
    }
}
