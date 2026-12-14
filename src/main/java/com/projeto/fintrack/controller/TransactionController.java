package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.ImportTransactionsRequest;
import com.projeto.fintrack.dto.request.InstallmentRequest;
import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.dto.request.TransactionRequest;
import com.projeto.fintrack.dto.response.ImportPreviewResponse;
import com.projeto.fintrack.dto.response.ImportResultResponse;
import com.projeto.fintrack.dto.response.PageResponse;
import com.projeto.fintrack.dto.response.TransactionResponse;
import com.projeto.fintrack.service.TransactionExportService;
import com.projeto.fintrack.service.TransactionImportService;
import com.projeto.fintrack.service.TransactionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/transactions")
@RequiredArgsConstructor
@Tag(name = "Transações", description = "Gerenciamento de receitas e despesas")
@SecurityRequirement(name = "Bearer Authentication")
public class TransactionController {

    private final TransactionService transactionService;
    private final TransactionImportService transactionImportService;
    private final TransactionExportService transactionExportService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Registrar nova transação")
    public TransactionResponse create(@Valid @RequestBody TransactionRequest request) {
        return transactionService.create(request);
    }

    @GetMapping
    @Operation(summary = "Listar transações com filtros e paginação",
            description = "Parâmetros: startDate, endDate, type, categoryId, accountId, page, size")
    public PageResponse<TransactionResponse> listWithFilters(@Valid @ModelAttribute TransactionFilterRequest filter) {
        return transactionService.listWithFilters(filter);
    }

    // Exportação em CSV com os mesmos filtros da listagem (sem
    // paginação: o arquivo leva tudo que os filtros pegam, até o
    // teto documentado no serviço). Fica antes de /{id} para
    // "export" não ser lido como um id.
    @GetMapping("/export")
    @Operation(summary = "Exportar transações em CSV",
            description = "Download em CSV pt-BR (separador ;, despesa negativa), "
                    + "com os filtros startDate, endDate, type, categoryId e accountId. "
                    + "O arquivo pode ser reimportado pela importação de extrato.")
    public ResponseEntity<byte[]> export(@Valid @ModelAttribute TransactionFilterRequest filter) {
        TransactionExportService.ExportedCsv csv = transactionExportService.export(filter);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(csv.filename())
                                .build()
                                .toString())
                .body(csv.content());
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

    // Importação de extrato em duas etapas: primeiro a prévia (nada é
    // gravado), depois a confirmação com as linhas revisadas.
    @PostMapping(value = "/import/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "Prévia da importação de extrato CSV",
            description = "Interpreta o arquivo (colunas data, descrição e valor; separador ; ou ,) "
                    + "e devolve cada linha como OK, DUPLICATE ou ERROR, sem gravar nada.")
    public ImportPreviewResponse importPreview(
            @RequestParam("file") MultipartFile file,
            @RequestParam("accountId") Long accountId) {
        return transactionImportService.preview(file, accountId);
    }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Importar linhas confirmadas do extrato",
            description = "Grava todas as linhas de uma vez, ou nenhuma se alguma estiver inválida.")
    public ImportResultResponse importRows(@Valid @RequestBody ImportTransactionsRequest request) {
        return transactionImportService.importRows(request);
    }

    @DeleteMapping("/installments/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Deletar parcelamento inteiro",
            description = "Apaga todas as parcelas do grupo. Para apagar uma parcela só, use DELETE /api/transactions/{id}.")
    public void deleteInstallmentGroup(@PathVariable String groupId) {
        transactionService.deleteInstallmentGroup(groupId);
    }
}
