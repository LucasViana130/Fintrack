package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.dto.request.AlertPreferencesRequest;
import com.projeto.fintrack.dto.response.AlertPreferencesResponse;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Preferências de alertas por e-mail do usuário autenticado.
 *
 * <p>Sem linha no banco, tudo está desligado: a linha só nasce
 * quando a pessoa mexe em algum toggle nas configurações. Assim,
 * usuário antigo não ganha alerta novo sem pedir, e não precisamos
 * criar preferência para todo cadastro.
 */
@Service
@RequiredArgsConstructor
public class AlertPreferenceService {

    private final AlertPreferenceRepository preferenceRepository;
    private final UserService userService;

    @Transactional(readOnly = true)
    public AlertPreferencesResponse getMine() {
        User user = userService.getAuthenticatedUser();
        return preferenceRepository.findById(user.getId())
                .map(AlertPreferenceService::toResponse)
                .orElseGet(() -> new AlertPreferencesResponse(false, false, false));
    }

    @Transactional
    public AlertPreferencesResponse updateMine(AlertPreferencesRequest request) {
        User user = userService.getAuthenticatedUser();
        AlertPreference preference = preferenceRepository.findById(user.getId())
                .orElseGet(() -> AlertPreference.builder()
                        .userId(user.getId())
                        .newRow(true)
                        .build());

        // Campo ausente mantém o valor atual: a tela salva um toggle
        // de cada vez sem precisar conhecer o estado inteiro.
        if (request.budgetAlertsEnabled() != null) {
            preference.setBudgetAlertsEnabled(request.budgetAlertsEnabled());
        }
        if (request.recurringAlertsEnabled() != null) {
            preference.setRecurringAlertsEnabled(request.recurringAlertsEnabled());
        }
        if (request.monthlySummaryEnabled() != null) {
            preference.setMonthlySummaryEnabled(request.monthlySummaryEnabled());
        }

        return toResponse(preferenceRepository.save(preference));
    }

    private static AlertPreferencesResponse toResponse(AlertPreference preference) {
        return new AlertPreferencesResponse(
                preference.isBudgetAlertsEnabled(),
                preference.isRecurringAlertsEnabled(),
                preference.isMonthlySummaryEnabled());
    }
}
