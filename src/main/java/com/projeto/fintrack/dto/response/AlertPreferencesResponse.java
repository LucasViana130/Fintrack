package com.projeto.fintrack.dto.response;

/**
 * Preferências de alertas por e-mail do usuário autenticado.
 * Sem linha salva no banco, tudo volta desligado (opt-in).
 */
public record AlertPreferencesResponse(
        boolean budgetAlertsEnabled,
        boolean recurringAlertsEnabled,
        boolean monthlySummaryEnabled
) {}
