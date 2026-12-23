package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Account;
import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.RecurringTransactionRepository;
import com.projeto.fintrack.repository.UserRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes do alerta de recorrentes vencendo em até 2 dias.
 *
 * <p>Relógio fixo em 14/12/2026 (segunda): a janela da rodada vai de
 * 14 a 16/12. A regra de referência é a do fixture — despesa de
 * R$ 100 todo dia 10 — então os testes mexem no dia do mês para
 * colocar o vencimento dentro ou fora da janela.
 */
@ExtendWith(MockitoExtension.class)
class RecurringAlertServiceTest {

    @Mock
    private AlertPreferenceRepository preferenceRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private RecurringTransactionRepository recurringRepository;
    @Mock
    private EmailAlertSendRepository sendRepository;
    @Mock
    private BrevoEmailSender emailSender;

    private RecurringAlertService service;
    private User user;
    private Account account;
    private Category category;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-14T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new RecurringAlertService(preferenceRepository, userRepository,
                recurringRepository, sendRepository, emailSender, clock,
                "https://fintrack-web-rosy.vercel.app");
        user = TestFixtures.user(1L);
        account = TestFixtures.account(2L, user);
        category = TestFixtures.category(7L, user);
    }

    private RecurringTransaction rule(long id, int dayOfMonth) {
        RecurringTransaction rule = TestFixtures.recurring(user, account, category);
        rule.setId(id);
        rule.setDayOfMonth(dayOfMonth);
        rule.setStartMonth("2026-03");
        return rule;
    }

    private void optedInWithRules(RecurringTransaction... rules) {
        lenient().when(preferenceRepository.findByRecurringAlertsEnabledTrue())
                .thenReturn(List.of(AlertPreference.builder()
                        .userId(1L).recurringAlertsEnabled(true).build()));
        lenient().when(emailSender.isConfigured()).thenReturn(true);
        lenient().when(userRepository.findAllById(anyCollection()))
                .thenReturn(List.of(user));
        lenient().when(recurringRepository.findActiveByAccountOwnerId(1L))
                .thenReturn(List.of(rules));
        lenient().when(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("vence em 2 dias envia um e-mail e registra a ocorrência")
    void checkDueSoon_dueInTwoDays_sendsEmail() {
        optedInWithRules(rule(10L, 16));

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isEqualTo(1);
        assertThat(result.occurrencesAlerted()).isEqualTo(1);
        verify(emailSender).sendEmail(eq(user.getEmail()), eq(user.getName()),
                contains("vence em 2 dias"), contains("16/12/2026"),
                anyString(), eq("alerta de recorrentes"));

        ArgumentCaptor<Collection<EmailAlertSend>> captor =
                ArgumentCaptor.forClass(Collection.class);
        verify(sendRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).singleElement()
                .extracting(EmailAlertSend::getDedupKey)
                .isEqualTo("RECURRING:10:2026-12");
    }

    @Test
    @DisplayName("preferência desligada para todo mundo não envia nada")
    void checkDueSoon_nobodyOptedIn_sendsNothing() {
        when(preferenceRepository.findByRecurringAlertsEnabledTrue())
                .thenReturn(List.of());

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.usersChecked()).isZero();
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(sendRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("segunda rodada no mesmo dia não duplica o aviso")
    void checkDueSoon_secondRunSameDay_doesNotDuplicate() {
        optedInWithRules(rule(10L, 16));
        // A rodada anterior já registrou esta ocorrência.
        when(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .thenReturn(List.of(EmailAlertSend.builder()
                        .user(user).alertType("RECURRING_DUE")
                        .dedupKey("RECURRING:10:2026-12").build()));

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isZero();
        assertThat(result.occurrencesAlerted()).isZero();
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(sendRepository, never()).saveAll(any());
    }

    @Test
    @DisplayName("regra pausada não alerta (consulta só traz ativas)")
    void checkDueSoon_pausedRule_doesNotAlert() {
        // Pausada nem aparece em findByUserIdAndActiveTrue.
        optedInWithRules();

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isZero();
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("várias ocorrências na janela viram um e-mail só agrupado")
    void checkDueSoon_multipleDue_sendsSingleGroupedEmail() {
        RecurringTransaction rent = rule(10L, 15);
        rent.setDescription("Aluguel");
        RecurringTransaction internet = rule(11L, 16);
        internet.setDescription("Internet");
        optedInWithRules(rent, internet);

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isEqualTo(1);
        assertThat(result.occurrencesAlerted()).isEqualTo(2);
        verify(emailSender, times(1)).sendEmail(
                eq(user.getEmail()), eq(user.getName()),
                contains("2 recorrentes vencendo"),
                contains("Aluguel"), anyString(), eq("alerta de recorrentes"));
    }

    @Test
    @DisplayName("fora da janela (3 dias ou já passou) não avisa")
    void checkDueSoon_outsideWindow_doesNotAlert() {
        // Dia 17 está a 3 dias; dia 10 já venceu neste mês e a
        // próxima ocorrência é só em janeiro.
        optedInWithRules(rule(10L, 17), rule(11L, 10));

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isZero();
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("vence hoje ainda avisa, para rodada atrasada não perder a ocorrência")
    void checkDueSoon_dueToday_stillAlerts() {
        optedInWithRules(rule(10L, 14));

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.occurrencesAlerted()).isEqualTo(1);
        verify(emailSender).sendEmail(anyString(), anyString(),
                contains("vence hoje"), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("sem Brevo configurado não registra envio nem manda e-mail")
    void checkDueSoon_emailNotConfigured_recordsNothing() {
        optedInWithRules(rule(10L, 16));
        when(emailSender.isConfigured()).thenReturn(false);

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.usersChecked()).isEqualTo(1);
        assertThat(result.emailsSent()).isZero();
        verify(sendRepository, never()).saveAll(any());
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    // A URL do front vem de variável de ambiente e pode vir com
    // barra no fim; o link do e-mail não pode sair com barra dupla.
    @ParameterizedTest
    @ValueSource(strings = {"/", "///"})
    @DisplayName("URL do front com barra no fim não gera link com barra dupla")
    void checkDueSoon_frontendUrlWithTrailingSlashes_linkHasNoDoubleSlash(String slashes) {
        optedInWithRules(rule(10L, 16));
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-14T12:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        RecurringAlertService serviceWithSlashes = new RecurringAlertService(
                preferenceRepository, userRepository, recurringRepository,
                sendRepository, emailSender, clock,
                "https://fintrack-web-rosy.vercel.app" + slashes);

        serviceWithSlashes.checkDueSoon();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emailSender, times(1)).sendEmail(
                anyString(), anyString(), anyString(),
                text.capture(), html.capture(), anyString());
        assertThat(text.getValue())
                .contains("https://fintrack-web-rosy.vercel.app/recurring")
                .doesNotContain("vercel.app//");
        assertThat(html.getValue())
                .contains("href=\"https://fintrack-web-rosy.vercel.app/recurring\"")
                .doesNotContain("vercel.app//");
    }

    @Test
    @DisplayName("regra criada por editor na conta do dono alerta o dono")
    void checkDueSoon_ruleCreatedByEditor_alertsAccountOwner() {
        User editor = TestFixtures.user(2L);
        RecurringTransaction byEditor = rule(10L, 16);
        byEditor.setCreatedBy(editor);
        optedInWithRules(byEditor);

        RecurringAlertService.Result result = service.checkDueSoon();

        assertThat(result.emailsSent()).isEqualTo(1);
        // Destinatário é o dono da conta; o editor não recebe nada.
        verify(emailSender).sendEmail(eq(user.getEmail()), eq(user.getName()),
                anyString(), anyString(), anyString(), eq("alerta de recorrentes"));
        verify(emailSender, never()).sendEmail(eq(editor.getEmail()), anyString(),
                anyString(), anyString(), anyString(), anyString());
        // A consulta é pelas contas do dono, não pelas regras do autor.
        verify(recurringRepository).findActiveByAccountOwnerId(1L);
    }
}
