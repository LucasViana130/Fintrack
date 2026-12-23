package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.TransactionRepository;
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

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Testes do resumo mensal por e-mail.
 *
 * <p>Relógio padrão em 01/01/2027 (fuso de São Paulo): o mês
 * resumido é dezembro de 2026. As somas vêm mockadas do repositório
 * de transações — transferência vive em tabela própria e nunca entra
 * nessas consultas, igual aos relatórios.
 */
@ExtendWith(MockitoExtension.class)
class MonthlySummaryAlertServiceTest {

    @Mock
    private AlertPreferenceRepository preferenceRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private EmailAlertSendRepository sendRepository;
    @Mock
    private BrevoEmailSender emailSender;

    private User user;

    @BeforeEach
    void setUp() {
        user = TestFixtures.user(1L);
    }

    private MonthlySummaryAlertService serviceOn(String instant) {
        return serviceOn(instant, "https://fintrack-web-rosy.vercel.app");
    }

    private MonthlySummaryAlertService serviceOn(String instant, String frontendUrl) {
        Clock clock = Clock.fixed(Instant.parse(instant), ZoneId.of("America/Sao_Paulo"));
        return new MonthlySummaryAlertService(preferenceRepository, userRepository,
                transactionRepository, sendRepository, emailSender, clock,
                frontendUrl);
    }

    private void optedIn() {
        lenient().when(preferenceRepository.findByMonthlySummaryEnabledTrue())
                .thenReturn(List.of(AlertPreference.builder()
                        .userId(1L).monthlySummaryEnabled(true).build()));
        lenient().when(emailSender.isConfigured()).thenReturn(true);
        lenient().when(userRepository.findAllById(anyCollection()))
                .thenReturn(List.of(user));
        lenient().when(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .thenReturn(List.of());
    }

    private void decemberTotals(String income, String expenses) {
        lenient().when(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                        eq(1L), eq(TransactionType.INCOME),
                        eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2027, 1, 1))))
                .thenReturn(new BigDecimal(income));
        lenient().when(transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                        eq(1L), eq(TransactionType.EXPENSE),
                        eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2027, 1, 1))))
                .thenReturn(new BigDecimal(expenses));
        lenient().when(transactionRepository.sumExpensesByCategoryOwnAccounts(
                        eq(1L), eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2026, 12, 31))))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("dia 1º envia o resumo do mês anterior com os números certos")
    void checkMonthlySummary_firstDay_sendsSummary() {
        optedIn();
        decemberTotals("5000.00", "3200.50");

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-01T15:00:00Z").checkMonthlySummary();

        assertThat(result.emailsSent()).isEqualTo(1);
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendEmail(eq(user.getEmail()), eq(user.getName()),
                contains("dezembro de 2026"), body.capture(),
                anyString(), eq("resumo mensal"));
        // Valores pt-BR e saldo = receitas - despesas.
        assertThat(body.getValue())
                .contains("Receitas: R$ 5.000,00")
                .contains("Despesas: R$ 3.200,50")
                .contains("Saldo do mês: R$ 1.799,50");

        ArgumentCaptor<EmailAlertSend> captor = ArgumentCaptor.forClass(EmailAlertSend.class);
        verify(sendRepository).save(captor.capture());
        assertThat(captor.getValue().getDedupKey()).isEqualTo("MONTHLY_SUMMARY:2026-12");
        assertThat(captor.getValue().getAlertType()).isEqualTo("MONTHLY_SUMMARY");
    }

    @Test
    @DisplayName("top categorias ordenado, limitado a cinco")
    void checkMonthlySummary_topCategories_limitedToFiveInOrder() {
        optedIn();
        decemberTotals("5000.00", "3200.50");
        when(transactionRepository.sumExpensesByCategoryOwnAccounts(
                eq(1L), eq(LocalDate.of(2026, 12, 1)), eq(LocalDate.of(2026, 12, 31))))
                .thenReturn(List.of(
                        row(1L, "Moradia", "1500.00"),
                        row(2L, "Mercado", "800.00"),
                        row(3L, "Transporte", "400.00"),
                        row(4L, "Lazer", "300.00"),
                        row(5L, "Saúde", "200.50"),
                        row(6L, "Outros", "10.00")));

        serviceOn("2027-01-01T15:00:00Z").checkMonthlySummary();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendEmail(anyString(), anyString(), anyString(),
                body.capture(), anyString(), anyString());
        String text = body.getValue();
        assertThat(text).contains("Onde mais pesou:")
                .doesNotContain("Outros");
        assertThat(text.indexOf("Moradia")).isLessThan(text.indexOf("Mercado"));
        assertThat(text.indexOf("Mercado")).isLessThan(text.indexOf("Transporte"));
        assertThat(text).contains("Moradia: R$ 1.500,00");
    }

    @Test
    @DisplayName("dia 3 ainda envia (janela de recuperação)")
    void checkMonthlySummary_thirdDay_stillSends() {
        optedIn();
        decemberTotals("1000.00", "400.00");

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-03T15:00:00Z").checkMonthlySummary();

        assertThat(result.emailsSent()).isEqualTo(1);
    }

    @Test
    @DisplayName("dia 4 em diante não envia nem consulta optantes")
    void checkMonthlySummary_outsideWindow_doesNothing() {
        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-04T15:00:00Z").checkMonthlySummary();

        assertThat(result.usersChecked()).isZero();
        assertThat(result.emailsSent()).isZero();
        verify(preferenceRepository, never()).findByMonthlySummaryEnabledTrue();
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("segunda rodada não duplica o resumo do mesmo mês")
    void checkMonthlySummary_alreadySent_doesNotDuplicate() {
        optedIn();
        when(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .thenReturn(List.of(EmailAlertSend.builder()
                        .user(user).alertType("MONTHLY_SUMMARY")
                        .dedupKey("MONTHLY_SUMMARY:2026-12").build()));

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-02T15:00:00Z").checkMonthlySummary();

        assertThat(result.emailsSent()).isZero();
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
        verify(sendRepository, never()).save(any());
    }

    @Test
    @DisplayName("preferência desligada (ninguém optante) não envia")
    void checkMonthlySummary_noOptIn_doesNotSend() {
        when(preferenceRepository.findByMonthlySummaryEnabledTrue())
                .thenReturn(List.of());

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-01T15:00:00Z").checkMonthlySummary();

        assertThat(result.usersChecked()).isZero();
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("mês sem movimento pula o envio e não registra")
    void checkMonthlySummary_emptyMonth_skips() {
        optedIn();
        decemberTotals("0", "0");

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-01T15:00:00Z").checkMonthlySummary();

        assertThat(result.emailsSent()).isZero();
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
        verify(sendRepository, never()).save(any());
    }

    @Test
    @DisplayName("sem Brevo configurado não registra envio")
    void checkMonthlySummary_emailNotConfigured_doesNotRecord() {
        optedIn();
        when(emailSender.isConfigured()).thenReturn(false);

        MonthlySummaryAlertService.Result result =
                serviceOn("2027-01-01T15:00:00Z").checkMonthlySummary();

        assertThat(result.usersChecked()).isEqualTo(1);
        assertThat(result.emailsSent()).isZero();
        verify(sendRepository, never()).save(any());
        verify(emailSender, never()).sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString());
    }

    private Object[] row(long id, String name, String total) {
        return new Object[]{id, name, "#000000", new BigDecimal(total)};
    }

    // A URL do front vem de variável de ambiente e pode vir com
    // barra no fim; o link do e-mail não pode sair com barra dupla.
    @ParameterizedTest
    @ValueSource(strings = {"/", "///"})
    @DisplayName("URL do front com barra no fim não gera link com barra dupla")
    void checkMonthlySummary_frontendUrlWithTrailingSlashes_linkHasNoDoubleSlash(
            String slashes) {
        optedIn();
        decemberTotals("5000.00", "3200.50");

        serviceOn("2027-01-01T15:00:00Z",
                "https://fintrack-web-rosy.vercel.app" + slashes)
                .checkMonthlySummary();

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emailSender).sendEmail(anyString(), anyString(), anyString(),
                text.capture(), html.capture(), anyString());
        assertThat(text.getValue())
                .contains("https://fintrack-web-rosy.vercel.app/reports")
                .doesNotContain("vercel.app//");
        assertThat(html.getValue())
                .contains("href=\"https://fintrack-web-rosy.vercel.app/reports\"")
                .doesNotContain("vercel.app//");
    }
}
