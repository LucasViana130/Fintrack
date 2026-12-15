package com.projeto.fintrack.controller;

import com.projeto.fintrack.service.DailyAlertsService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Endpoint interno que dispara as checagens diárias de alerta.
 *
 * <p>Quem chama é o workflow agendado do GitHub Actions, uma vez por
 * dia: a instância gratuita do Render hiberna e não tem agendador
 * confiável, então o "relógio" mora fora da aplicação. A rota fica
 * fora de {@code /api} de propósito — não é API pública nem faz
 * parte do contrato com o frontend.
 *
 * <p><b>Autenticação:</b> segredo compartilhado no cabeçalho
 * {@code X-Internal-Secret}, vindo da variável de ambiente
 * {@code INTERNAL_ALERT_SECRET} (o mesmo valor vai como secret do
 * repositório no GitHub). Use um valor longo e aleatório: ele é a
 * única credencial da rota. A comparação é em tempo constante para
 * não vazar o segredo por timing. Sem segredo configurado, a rota
 * responde 404 como se não existisse — deploy sem a variável não
 * expõe endpoint interno nenhum. Segredo errado responde 401.
 *
 * <p>Chamar duas vezes no mesmo dia é seguro: as checagens são
 * idempotentes pelo controle de envios, então uma repetição do
 * workflow não manda e-mail duplicado.
 */
@Slf4j
@RestController
@RequestMapping("/internal/alerts")
public class InternalAlertsController {

    private final DailyAlertsService dailyAlertsService;
    private final String internalSecret;

    public InternalAlertsController(
            DailyAlertsService dailyAlertsService,
            @Value("${application.internal.alert-secret:}") String internalSecret) {
        this.dailyAlertsService = dailyAlertsService;
        this.internalSecret = internalSecret;
    }

    @PostMapping("/daily")
    public ResponseEntity<DailyAlertsService.Result> runDaily(
            @RequestHeader(value = "X-Internal-Secret", required = false) String provided) {
        if (internalSecret == null || internalSecret.isBlank()) {
            // Sem segredo no ambiente, o endpoint simplesmente não
            // existe para quem olha de fora.
            return ResponseEntity.notFound().build();
        }
        if (provided == null || !MessageDigest.isEqual(
                internalSecret.getBytes(StandardCharsets.UTF_8),
                provided.getBytes(StandardCharsets.UTF_8))) {
            log.warn("Chamada ao endpoint interno de alertas com segredo ausente ou inválido.");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        DailyAlertsService.Result result = dailyAlertsService.runDailyChecks();
        log.info("Checagem diária de alertas concluída: {} usuário(s), {} e-mail(s), "
                        + "{} ocorrência(s).",
                result.recurringUsersChecked(),
                result.recurringEmailsSent(),
                result.recurringOccurrencesAlerted());
        return ResponseEntity.ok(result);
    }
}
