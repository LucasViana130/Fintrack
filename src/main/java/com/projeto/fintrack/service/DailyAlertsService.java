package com.projeto.fintrack.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * As checagens de alerta que rodam uma vez por dia.
 *
 * <p>A instância gratuita do Render hiberna sem uso, então nenhum
 * agendador interno é confiável. Quem acorda a API e dispara a
 * rodada diária é o workflow agendado do GitHub Actions, chamando o
 * endpoint interno protegido. Este serviço é só o ponto de encontro
 * das checagens do dia: hoje, recorrentes vencendo; o resumo mensal
 * entra aqui quando existir, sem mudar o endpoint nem o workflow.
 */
@Service
@RequiredArgsConstructor
public class DailyAlertsService {

    private final RecurringAlertService recurringAlertService;

    /** Resumo da rodada, devolvido ao workflow que disparou. */
    public record Result(
            int recurringUsersChecked,
            int recurringEmailsSent,
            int recurringOccurrencesAlerted) {
    }

    public Result runDailyChecks() {
        RecurringAlertService.Result recurring = recurringAlertService.checkDueSoon();
        return new Result(
                recurring.usersChecked(),
                recurring.emailsSent(),
                recurring.occurrencesAlerted());
    }
}
