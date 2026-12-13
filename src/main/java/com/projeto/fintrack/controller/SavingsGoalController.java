package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.SavingsGoalDepositRequest;
import com.projeto.fintrack.dto.request.SavingsGoalRequest;
import com.projeto.fintrack.dto.response.SavingsGoalResponse;
import com.projeto.fintrack.service.SavingsGoalService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/savings-goals")
@RequiredArgsConstructor
@Tag(name = "Metas de economia", description = "Objetivos de poupança com progresso e aporte mensal sugerido")
@SecurityRequirement(name = "Bearer <redacted>")
public class SavingsGoalController {

    private final SavingsGoalService savingsGoalService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Criar meta de economia")
    public SavingsGoalResponse create(@Valid @RequestBody SavingsGoalRequest request) {
        return savingsGoalService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar metas com progresso, restante e aporte mensal sugerido")
    public List<SavingsGoalResponse> listAll() {
        return savingsGoalService.listAll();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Consultar uma meta de economia")
    public SavingsGoalResponse getById(@PathVariable Long id) {
        return savingsGoalService.getById(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar meta de economia")
    public SavingsGoalResponse update(@PathVariable Long id,
                                      @Valid @RequestBody SavingsGoalRequest request) {
        return savingsGoalService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Excluir meta de economia")
    public void delete(@PathVariable Long id) {
        savingsGoalService.delete(id);
    }

    // Aporte positivo guarda, negativo retira (sem deixar o valor
    // guardado abaixo de zero). Devolve a meta já atualizada para a
    // tela redesenhar a barra sem uma segunda chamada.
    @PostMapping("/{id}/deposits")
    @Operation(summary = "Aportar ou retirar valor de uma meta")
    public SavingsGoalResponse deposit(@PathVariable Long id,
                                       @Valid @RequestBody SavingsGoalDepositRequest request) {
        return savingsGoalService.deposit(id, request);
    }
}
