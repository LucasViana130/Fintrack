package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/transactions")
@RequiredArgsConstructor
@Tag(name = "Transações", description = "Gerenciamento de receitas e despesas")
@SecurityRequirement(name = "Bearer Authentication")
public class TransactionController {

    private final TransactionService transactionService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Registrar nova transação")
    public TransactionResponse create(@Valid @RequestBody TransactionRequest request) {
        return transactionService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar transações com filtros e paginação",
            description = "Parâmetros: startDate, endDate, type, categoryId, accountId, page, size")
    public Page<TransactionResponse> listWithFilters(@Valid @ModelAttribute TransactionFilterRequest filter) {
        return transactionService.listWithFilters(filter);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Buscar transação por ID")
    public TransactionResponse findById(@PathVariable Long id) {
        return transactionService.findById(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar transação")
    public TransactionResponse update(@PathVariable Long id, @Valid @RequestBody TransactionRequest request) {
        return transactionService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Deletar transação")
    public void delete(@PathVariable Long id) {
        transactionService.delete(id);
    }

    @PostMapping("/installments")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Registrar compra parcelada",
            description = "Cria todas as parcelas de uma vez, mês a mês a partir da primeira data. "
                    + "Parcelas futuras já contam no saldo da conta, como limite de cartão.")
    public List<TransactionResponse> createInstallments(@Valid @RequestBody InstallmentRequest request) {
        return transactionService.createInstallments(request);
    }

    @DeleteMapping("/installments/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Deletar parcelamento inteiro",
            description = "Apaga todas as parcelas do grupo. Para apagar uma parcela só, use DELETE /api/transactions/{id}.")
    public void deleteInstallmentGroup(@PathVariable String groupId) {
        transactionService.deleteInstallmentGroup(groupId);
    }
}
