package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.dto.request.AlertPreferencesRequest;
import com.projeto.fintrack.dto.response.AlertPreferencesResponse;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

/**
 * Preferências de alertas: padrão desligado, atualização parcial e
 * isolamento pelo usuário autenticado (não há id na API).
 */
@ExtendWith(MockitoExtension.class)
class AlertPreferenceServiceTest {

    @Mock
    private AlertPreferenceRepository preferenceRepository;
    @Mock
    private UserService userService;

    private AlertPreferenceService service;
    private User user;

    @BeforeEach
    void setUp() {
        service = new AlertPreferenceService(preferenceRepository, userService);
        user = TestFixtures.user(1L);
        given(userService.getAuthenticatedUser()).willReturn(user);
    }

    @Test
    @DisplayName("sem linha salva, tudo desligado")
    void getMine_withoutSavedRow_allOff() {
        given(preferenceRepository.findById(1L)).willReturn(Optional.empty());

        AlertPreferencesResponse response = service.getMine();

        assertThat(response.budgetAlertsEnabled()).isFalse();
        assertThat(response.recurringAlertsEnabled()).isFalse();
        assertThat(response.monthlySummaryEnabled()).isFalse();
    }

    @Test
    @DisplayName("primeira alteração cria a linha só com o que foi ligado")
    void updateMine_firstTime_createsRow() {
        given(preferenceRepository.findById(1L)).willReturn(Optional.empty());
        given(preferenceRepository.save(any(AlertPreference.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        AlertPreferencesResponse response = service.updateMine(
                new AlertPreferencesRequest(true, null, null));

        assertThat(response.budgetAlertsEnabled()).isTrue();
        assertThat(response.recurringAlertsEnabled()).isFalse();
        ArgumentCaptor<AlertPreference> captor = ArgumentCaptor.forClass(AlertPreference.class);
        verify(preferenceRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo(1L);
    }

    @Test
    @DisplayName("campo ausente mantém o valor atual")
    void updateMine_partial_keepsOtherValues() {
        AlertPreference existing = AlertPreference.builder()
                .userId(1L)
                .budgetAlertsEnabled(true)
                .recurringAlertsEnabled(true)
                .build();
        given(preferenceRepository.findById(1L)).willReturn(Optional.of(existing));
        given(preferenceRepository.save(any(AlertPreference.class)))
                .willAnswer(invocation -> invocation.getArgument(0));

        AlertPreferencesResponse response = service.updateMine(
                new AlertPreferencesRequest(false, null, null));

        assertThat(response.budgetAlertsEnabled()).isFalse();
        assertThat(response.recurringAlertsEnabled()).isTrue();
    }
}
