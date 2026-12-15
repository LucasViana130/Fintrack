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
 * das checagens do dia: recorrentes vencendo e, nos primeiros dias
 * do mês, o resumo do mês anterior.
 */
@Service
@RequiredArgsConstructor
public class DailyAlertsService {

    private final RecurringAlertService recurringAlertService;
    private final MonthlySummaryAlertService monthlySummaryAlertService;

    /** Resumo da rodada, devolvido ao workflow que disparou. */
    public record Result(
            int recurringUsersChecked,
            int recurringEmailsSent,
            int recurringOccurrencesAlerted,
            int monthlySummaryUsersChecked,
            int monthlySummaryEmailsSent) {
    }

    public Result runDailyChecks() {
        RecurringAlertService.Result recurring = recurringAlertService.checkDueSoon();
        MonthlySummaryAlertService.Result summary =
                monthlySummaryAlertService.checkMonthlySummary();
        return new Result(
                recurring.usersChecked(),
                recurring.emailsSent(),
                recurring.occurrencesAlerted(),
                summary.usersChecked(),
                summary.emailsSent());
    }
}
