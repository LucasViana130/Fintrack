package com.projeto.fintrack.dto.request;

/**
 * Preferências de alertas por e-mail (PUT /api/alert-preferences).
 *
 * <p>Todos os campos são opcionais: campo ausente (null) mantém o
 * valor atual, para a tela poder salvar um toggle de cada vez sem
 * precisar mandar o estado inteiro.
 */
public record AlertPreferencesRequest(
        Boolean budgetAlertsEnabled,
        Boolean recurringAlertsEnabled,
        Boolean monthlySummaryEnabled
) {}
