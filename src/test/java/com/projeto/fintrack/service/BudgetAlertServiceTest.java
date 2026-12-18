package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.Budget;
import com.projeto.fintrack.domain.entity.Category;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.BudgetRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.service.BudgetAlertService.AffectedCategoryMonth;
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
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Testes da checagem centralizada de alertas de orçamento.
 *
 * <p>Relógio fixo em 14/12/2026: o mês corrente é dezembro/2026, o
 * mês passado é novembro e o próximo é janeiro/2027. O orçamento de
 * referência é R$ 1.000 na categoria 7, então a faixa de aviso fica
 * em R$ 800.
 */
@ExtendWith(MockitoExtension.class)
class BudgetAlertServiceTest {

    private static final YearMonth DECEMBER = YearMonth.of(2026, 12);
    private static final YearMonth JANUARY = YearMonth.of(2027, 1);

    @Mock
    private AlertPreferenceRepository preferenceRepository;
    @Mock
    private BudgetRepository budgetRepository;
    @Mock
    private TransactionRepository transactionRepository;
    @Mock
    private EmailAlertSendRepository sendRepository;
    @Mock
    private BrevoEmailSender emailSender;

    private BudgetAlertService service;
    private User user;
    private Category category;
    private Budget budget;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-14T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        service = new BudgetAlertService(preferenceRepository, budgetRepository,
                transactionRepository, sendRepository, emailSender, clock,
                "https://fintrack-web-rosy.vercel.app");
        user = TestFixtures.user(1L);
        category = TestFixtures.category(7L, user);
        budget = TestFixtures.budget(user, category);
        budget.setMonthlyLimit(new BigDecimal("1000.00"));
    }

    private void alertsEnabled() {
        lenient().when(preferenceRepository.findById(1L)).thenReturn(Optional.of(
                AlertPreference.builder().userId(1L)
                        .budgetAlertsEnabled(true).build()));
        lenient().when(emailSender.isConfigured()).thenReturn(true);
        lenient().when(budgetRepository.findByUserIdAndCategoryIdIn(eq(1L), anyCollection()))
                .thenReturn(List.of(budget));
        lenient().when(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .thenReturn(List.of());
    }

    private void spentIn(YearMonth month, String amount) {
        given(transactionRepository.sumExpensesByCategoryIdsAndPeriod(
                eq(1L), eq(List.of(7L)), eq(month.atDay(1)), eq(month.plusMonths(1).atDay(1))))
                .willReturn(List.<Object[]>of(new Object[]{7L, new BigDecimal(amount)}));
    }

    private List<EmailAlertSend> recordedSends() {
        ArgumentCaptor<Collection<EmailAlertSend>> captor = ArgumentCaptor.forClass(Collection.class);
        verify(sendRepository).saveAll(captor.capture());
        return List.copyOf(captor.getValue());
    }

    @Test
    @DisplayName("cruzar 80% envia um e-mail e registra a faixa do mês")
    void check_crossing80_sendsOneEmail() {
        alertsEnabled();
        spentIn(DECEMBER, "850.00");

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(emailSender, times(1)).sendEmail(
                eq(user.getEmail()), eq(user.getName()), subject.capture(),
                text.capture(), anyString(), anyString());
        assertThat(subject.getValue()).contains("80%");
        assertThat(text.getValue()).contains("Alimentação").contains("85,0%");
        assertThat(recordedSends()).extracting(EmailAlertSend::getDedupKey)
                .containsExactly("BUDGET:7:2026-12:80");
    }

    @Test
    @DisplayName("saltar direto para além de 100% envia só o alerta maior e registra as duas faixas")
    void check_jumpingPast100_sendsOnlyLimitEmail() {
        alertsEnabled();
        spentIn(DECEMBER, "1200.00");

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, times(1)).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        assertThat(recordedSends()).extracting(EmailAlertSend::getDedupKey)
                .containsExactlyInAnyOrder("BUDGET:7:2026-12:100", "BUDGET:7:2026-12:80");
    }

    @Test
    @DisplayName("faixa já avisada no mês não repete, mesmo cruzando de novo")
    void check_alreadySentThreshold_doesNotRepeat() {
        alertsEnabled();
        spentIn(DECEMBER, "850.00");
        given(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .willReturn(List.of(EmailAlertSend.builder().user(user)
                        .alertType("BUDGET").dedupKey("BUDGET:7:2026-12:80").build()));

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(sendRepository, never()).saveAll(anyCollection());
    }

    @Test
    @DisplayName("80% já avisado e depois estoura: envia o alerta de 100%")
    void check_after80_crossing100_sendsLimitEmail() {
        alertsEnabled();
        spentIn(DECEMBER, "1100.00");
        given(sendRepository.findByUserIdAndDedupKeyIn(eq(1L), anyCollection()))
                .willReturn(List.of(EmailAlertSend.builder().user(user)
                        .alertType("BUDGET").dedupKey("BUDGET:7:2026-12:80").build()));

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, times(1)).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        assertThat(recordedSends()).extracting(EmailAlertSend::getDedupKey)
                .containsExactly("BUDGET:7:2026-12:100");
    }

    @Test
    @DisplayName("abaixo de 80% não envia nada")
    void check_below80_sendsNothing() {
        alertsEnabled();
        spentIn(DECEMBER, "799.99");

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("preferência desligada (sem linha salva) não envia nada")
    void check_preferenceOff_sendsNothing() {
        given(preferenceRepository.findById(1L)).willReturn(Optional.empty());

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(budgetRepository, never()).findByUserIdAndCategoryIdIn(anyLong(), anyCollection());
    }

    @Test
    @DisplayName("vários meses afetados geram um e-mail consolidado por categoria")
    void check_multipleMonths_sendsOneConsolidatedEmail() {
        alertsEnabled();
        spentIn(DECEMBER, "850.00");
        spentIn(JANUARY, "1100.00");

        service.checkAfterExpenseChange(user, List.of(
                new AffectedCategoryMonth(7L, DECEMBER),
                new AffectedCategoryMonth(7L, JANUARY),
                new AffectedCategoryMonth(7L, DECEMBER)));

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        verify(emailSender, times(1)).sendEmail(
                anyString(), anyString(), anyString(), text.capture(), anyString(), anyString());
        assertThat(text.getValue()).contains("dezembro").contains("janeiro");
        assertThat(recordedSends()).extracting(EmailAlertSend::getDedupKey)
                .containsExactlyInAnyOrder(
                        "BUDGET:7:2026-12:80", "BUDGET:7:2027-01:100", "BUDGET:7:2027-01:80");
    }

    @Test
    @DisplayName("mês já fechado não gera alerta")
    void check_pastMonth_sendsNothing() {
        alertsEnabled();

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, YearMonth.of(2026, 11))));

        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
        verify(budgetRepository, never()).findByUserIdAndCategoryIdIn(anyLong(), anyCollection());
    }

    @Test
    @DisplayName("sem Brevo configurado, não envia e não consome o cruzamento")
    void check_emailNotConfigured_doesNotRecordSend() {
        given(preferenceRepository.findById(1L)).willReturn(Optional.of(
                AlertPreference.builder().userId(1L)
                        .budgetAlertsEnabled(true).build()));
        given(emailSender.isConfigured()).willReturn(false);

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(sendRepository, never()).saveAll(anyCollection());
        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("falha do Brevo não quebra a checagem nem a operação que a chamou")
    void check_senderFails_doesNotThrow() {
        alertsEnabled();
        spentIn(DECEMBER, "900.00");
        given(emailSender.sendEmail(anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString()))
                .willThrow(new RuntimeException("Brevo fora do ar"));

        assertThatCode(() -> service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER))))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("isolamento: orçamento de outro usuário não gera alerta para este")
    void check_otherUsersBudget_sendsNothing() {
        alertsEnabled();
        // A consulta é sempre pelo id do dono da operação; categoria
        // orçada só por outra pessoa simplesmente não volta.
        given(budgetRepository.findByUserIdAndCategoryIdIn(eq(1L), anyCollection()))
                .willReturn(List.of());

        service.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        verify(emailSender, never()).sendEmail(
                anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("affectedBy ignora receita e funde categoria/mês repetidos")
    void affectedBy_filtersIncomeAndDeduplicates() {
        Transaction expense = TestFixtures.transaction(user,
                TestFixtures.account(10L, user), category);
        expense.setDate(LocalDate.of(2026, 12, 10));
        Transaction sameMonth = TestFixtures.transaction(user,
                TestFixtures.account(10L, user), category);
        sameMonth.setDate(LocalDate.of(2026, 12, 20));
        Transaction income = TestFixtures.transaction(user,
                TestFixtures.account(10L, user), category);
        income.setType(TransactionType.INCOME);
        income.setDate(LocalDate.of(2026, 12, 5));

        assertThat(BudgetAlertService.affectedBy(List.of(expense, sameMonth, income)))
                .containsExactly(new AffectedCategoryMonth(7L, DECEMBER));
    }

    // A URL do front vem de variável de ambiente e pode vir com
    // barra no fim; o link do e-mail não pode sair com barra dupla.
    @ParameterizedTest
    @ValueSource(strings = {"/", "///"})
    @DisplayName("URL do front com barra no fim não gera link com barra dupla")
    void check_frontendUrlWithTrailingSlashes_linkHasNoDoubleSlash(String slashes) {
        alertsEnabled();
        spentIn(DECEMBER, "850.00");
        Clock clock = Clock.fixed(
                Instant.parse("2026-12-14T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        BudgetAlertService serviceWithSlashes = new BudgetAlertService(
                preferenceRepository, budgetRepository, transactionRepository,
                sendRepository, emailSender, clock,
                "https://fintrack-web-rosy.vercel.app" + slashes);

        serviceWithSlashes.checkAfterExpenseChange(user,
                List.of(new AffectedCategoryMonth(7L, DECEMBER)));

        ArgumentCaptor<String> text = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        verify(emailSender, times(1)).sendEmail(
                anyString(), anyString(), anyString(),
                text.capture(), html.capture(), anyString());
        assertThat(text.getValue())
                .contains("https://fintrack-web-rosy.vercel.app/budgets")
                .doesNotContain("vercel.app//");
        assertThat(html.getValue())
                .contains("href=\"https://fintrack-web-rosy.vercel.app/budgets\"")
                .doesNotContain("vercel.app//");
    }
}
