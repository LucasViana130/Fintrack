package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.TransferRequest;
import com.projeto.fintrack.dto.response.TransferResponse;
import com.projeto.fintrack.service.TransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/transfers")
@RequiredArgsConstructor
@Tag(name = "Transferências", description = "Movimentações entre contas onde a pessoa é dona ou editora; visíveis para quem tem acesso a qualquer um dos lados")
@SecurityRequirement(name = "Bearer Authentication")
public class TransferController {

    private final TransferService transferService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Criar transferência entre contas")
    public TransferResponse create(@Valid @RequestBody TransferRequest request) {
        return transferService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar transferências visíveis para o usuário")
    public List<TransferResponse> listAll() {
        return transferService.listAll();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Buscar transferência por ID")
    public TransferResponse findById(@PathVariable Long id) {
        return transferService.findById(id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar transferência")
    public TransferResponse update(@PathVariable Long id, @Valid @RequestBody TransferRequest request) {
        return transferService.update(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Excluir transferência")
    public void delete(@PathVariable Long id) {
        transferService.delete(id);
    }
}
