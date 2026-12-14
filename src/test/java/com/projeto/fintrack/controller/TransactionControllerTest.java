package com.projeto.fintrack.controller;

import com.projeto.fintrack.dto.request.TransactionFilterRequest;
import com.projeto.fintrack.service.TransactionExportService;
import com.projeto.fintrack.service.TransactionImportService;
import com.projeto.fintrack.service.TransactionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * A exportação precisa sair como download: tipo CSV com charset e
 * nome de arquivo no Content-Disposition, senão o navegador tenta
 * abrir o arquivo na tela em vez de baixar.
 */
@ExtendWith(MockitoExtension.class)
class TransactionControllerTest {

    @Mock
    private TransactionService transactionService;
    @Mock
    private TransactionImportService transactionImportService;
    @Mock
    private TransactionExportService transactionExportService;

    @InjectMocks
    private TransactionController controller;

    @Test
    @DisplayName("export devolve CSV para download com nome do servidor")
    void export_cabecalhosDeDownload() {
        TransactionFilterRequest filter = new TransactionFilterRequest(
                null, null, null, null, null, null, null);
        byte[] content = "Data;Valor\r\n".getBytes(StandardCharsets.UTF_8);
        given(transactionExportService.export(filter)).willReturn(
                new TransactionExportService.ExportedCsv(
                        "fintrack-transacoes-2026-03-15.csv", content));

        ResponseEntity<byte[]> response = controller.export(filter);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(response.getHeaders().getContentType().toString())
                .isEqualTo("text/csv;charset=UTF-8");
        assertThat(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment")
                .contains("fintrack-transacoes-2026-03-15.csv");
        assertThat(response.getBody()).isEqualTo(content);
    }
}
