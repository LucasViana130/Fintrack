package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.RecurringTransactionRequest;
import com.projeto.fintrack.dto.response.RecurringTransactionResponse;
import com.projeto.fintrack.service.RecurringTransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/recurring-transactions")
@RequiredArgsConstructor
@Tag(name = "Transações recorrentes",
        description = "Lançamentos mensais automáticos (salário, aluguel, assinaturas). "
                + "As ocorrências são geradas quando vencem, na leitura das listagens.")
@SecurityRequirement(name = "Bearer <redacted>")
public class RecurringTransactionController {

    private final RecurringTransactionService recurringService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Criar transação recorrente")
    public RecurringTransactionResponse create(@Valid @RequestBody RecurringTransactionRequest request) {
        return recurringService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar transações recorrentes")
    public List<RecurringTransactionResponse> listAll() {
        return recurringService.listAll();
    }

    // Pausar/reativar é pelo campo "active" deste PUT: um endpoint
    // separado só para isso seria peça a mais sem ganho, já que a
    // tela de edição envia a regra inteira de qualquer forma.
    @PutMapping("/{id}")
    @Operation(summary = "Atualizar transação recorrente (inclusive pausar/reativar via campo active)")
    public RecurringTransactionResponse update(@PathVariable Long id,
                                               @Valid @RequestBody RecurringTransactionRequest request) {
        return recurringService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Excluir transação recorrente (mantém os lançamentos já gerados)")
    public void delete(@PathVariable Long id) {
        recurringService.delete(id);
    }
}
