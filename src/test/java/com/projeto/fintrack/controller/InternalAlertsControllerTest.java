package com.projeto.fintrack.controller;

import com.projeto.fintrack.service.DailyAlertsService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes do endpoint interno das checagens diárias: a credencial é o
 * segredo compartilhado, então o que importa é quem passa e quem não
 * passa — sem segredo configurado a rota nem existe (404), segredo
 * errado ou ausente é 401, e só o segredo certo dispara a rodada.
 */
@ExtendWith(MockitoExtension.class)
class InternalAlertsControllerTest {

    @Mock
    private DailyAlertsService dailyAlertsService;

    @Test
    @DisplayName("sem segredo configurado o endpoint responde 404")
    void runDaily_secretNotConfigured_returns404() {
        InternalAlertsController controller =
                new InternalAlertsController(dailyAlertsService, "");

        ResponseEntity<DailyAlertsService.Result> response = controller.runDaily("qualquer");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        verify(dailyAlertsService, never()).runDailyChecks();
    }

    @Test
    @DisplayName("segredo ausente ou errado responde 401 e não dispara")
    void runDaily_wrongOrMissingSecret_returns401() {
        InternalAlertsController controller =
                new InternalAlertsController(dailyAlertsService, "segredo-certo");

        assertThat(controller.runDaily(null).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(controller.runDaily("segredo-errado").getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(dailyAlertsService, never()).runDailyChecks();
    }

    @Test
    @DisplayName("segredo certo dispara a checagem e devolve o resumo")
    void runDaily_correctSecret_runsChecks() {
        InternalAlertsController controller =
                new InternalAlertsController(dailyAlertsService, "segredo-certo");
        DailyAlertsService.Result expected = new DailyAlertsService.Result(1, 1, 2, 1, 1);
        when(dailyAlertsService.runDailyChecks()).thenReturn(expected);

        ResponseEntity<DailyAlertsService.Result> response =
                controller.runDaily("segredo-certo");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(expected);
    }
}
