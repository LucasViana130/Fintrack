package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import com.projeto.fintrack.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Resumo mensal por e-mail, enviado no começo do mês seguinte.
 *
 * <p><b>Quando:</b> a checagem diária chama este serviço todo dia,
 * mas ele só age nos dias 1 a 3 do mês, resumindo o mês anterior.
 * A janela de três dias é a recuperação: se a rodada do dia 1º
 * falhar (GitHub fora do ar, deploy no meio), a do dia 2 ou 3 ainda
 * manda. A chave {@code MONTHLY_SUMMARY:{mês}} em
 * {@code email_alert_sends} garante um resumo só por mês, mesmo com
 * a janela aberta três dias ou a checagem rodando duas vezes.
 * Passou do dia 3, não mandamos mais: resumo de mês fechado
 * chegando no meio do mês seguinte perdeu a utilidade.
 *
 * <p><b>O que entra:</b> receitas, despesas e saldo do mês
 * (receitas menos despesas), mais as cinco categorias de despesa
 * que mais pesaram. Transferências entre contas ficam fora, igual
 * aos relatórios: mover dinheiro de uma conta para outra não é
 * ganhar nem gastar. Como transferência vive em tabela própria e
 * as somas aqui olham só transações, ela nem aparece.
 *
 * <p><b>Só o pessoal:</b> o resumo soma as contas de que a pessoa é
 * dona, de qualquer autor — gasto do editor na conta conjunta entra
 * no resumo do dono, e conta compartilhada com a pessoa não entra
 * no resumo pessoal dela. É a mesma regra do relatório sem filtro.
 *
 * <p><b>Mês sem movimento:</b> pulamos o envio. Resumo zerado todo
 * mês para quem não usou o sistema é ruído, não informação — e sem
 * registrar envio, se a pessoa lançar algo do mês anterior ainda
 * dentro da janela, a próxima rodada manda o resumo de verdade.
 */
@Slf4j
@Service
public class MonthlySummaryAlertService {

    /** Último dia do mês em que o resumo ainda pode sair. */
    static final int LAST_SEND_DAY = 3;

    /** Quantas categorias de despesa o resumo lista. */
    static final int TOP_CATEGORIES = 5;

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PT_BR);

    private final AlertPreferenceRepository preferenceRepository;
    private final UserRepository userRepository;
    private final TransactionRepository transactionRepository;
    private final EmailAlertSendRepository sendRepository;
    private final BrevoEmailSender emailSender;
    private final Clock clock;
    private final String frontendUrl;

    public MonthlySummaryAlertService(
            AlertPreferenceRepository preferenceRepository,
            UserRepository userRepository,
            TransactionRepository transactionRepository,
            EmailAlertSendRepository sendRepository,
            BrevoEmailSender emailSender,
            Clock clock,
            @Value("${application.mail.frontend-url:https://fintrack-web-rosy.vercel.app}")
            String frontendUrl) {
        this.preferenceRepository = preferenceRepository;
        this.userRepository = userRepository;
        this.transactionRepository = transactionRepository;
        this.sendRepository = sendRepository;
        this.emailSender = emailSender;
        this.clock = clock;
        this.frontendUrl = semBarrasFinais(frontendUrl);
    }

    /** Resumo de uma rodada, para o endpoint interno responder. */
    public record Result(int usersChecked, int emailsSent) {
    }

    /**
     * Roda a checagem do dia. Fora da janela (dia 4 em diante) nem
     * consulta quem ligou a preferência. Falha de um usuário não
     * impede os demais.
     */
    @Transactional
    public Result checkMonthlySummary() {
        LocalDate today = LocalDate.now(clock);
        if (today.getDayOfMonth() > LAST_SEND_DAY) {
            return new Result(0, 0);
        }
        YearMonth summarizedMonth = YearMonth.from(today).minusMonths(1);

        List<AlertPreference> preferences =
                preferenceRepository.findByMonthlySummaryEnabledTrue();
        if (preferences.isEmpty()) {
            return new Result(0, 0);
        }
        if (!emailSender.isConfigured()) {
            // Mesmo cuidado dos outros alertas: sem Brevo não
            // gravamos envio como feito, para o resumo não ser
            // consumido em silêncio antes de a chave existir.
            log.warn("Resumo mensal de {} com {} usuário(s) optante(s), mas o "
                    + "e-mail não está configurado (BREVO_API_KEY/MAIL_FROM_EMAIL).",
                    summarizedMonth, preferences.size());
            return new Result(preferences.size(), 0);
        }

        Map<Long, User> usersById = userRepository
                .findAllById(preferences.stream().map(AlertPreference::getUserId).toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));

        int emails = 0;
        for (AlertPreference preference : preferences) {
            User user = usersById.get(preference.getUserId());
            if (user == null) {
                continue;
            }
            try {
                if (sendSummaryIfNeeded(user, summarizedMonth)) {
                    emails++;
                }
            } catch (Exception e) {
                log.error("Falha no resumo mensal do usuário {}: {}",
                        user.getId(), e.getMessage());
            }
        }
        return new Result(preferences.size(), emails);
    }

    /** Manda o resumo se ainda não foi; devolve se mandou. */
    private boolean sendSummaryIfNeeded(User user, YearMonth month) {
        String dedupKey = "MONTHLY_SUMMARY:" + month;
        boolean alreadySent = !sendRepository
                .findByUserIdAndDedupKeyIn(user.getId(), List.of(dedupKey))
                .isEmpty();
        if (alreadySent) {
            return false;
        }

        LocalDate start = month.atDay(1);
        LocalDate endExclusive = month.plusMonths(1).atDay(1);
        BigDecimal income = transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                user.getId(), TransactionType.INCOME, start, endExclusive);
        BigDecimal expenses = transactionRepository.sumByOwnAccountsAndTypeAndPeriod(
                user.getId(), TransactionType.EXPENSE, start, endExclusive);

        if (income.signum() == 0 && expenses.signum() == 0) {
            // Mês sem movimento: sem e-mail e sem registrar envio
            // (ver o comentário da classe).
            return false;
        }

        List<CategoryTotal> topCategories = transactionRepository
                .sumExpensesByCategoryOwnAccounts(user.getId(), start, month.atEndOfMonth())
                .stream()
                .limit(TOP_CATEGORIES)
                .map(row -> new CategoryTotal((String) row[1], (BigDecimal) row[3]))
                .toList();

        // Registra antes de enviar, na mesma transação: é a trava
        // contra a rodada de amanhã mandar o mesmo resumo de novo.
        sendRepository.save(EmailAlertSend.builder()
                .user(user)
                .alertType("MONTHLY_SUMMARY")
                .dedupKey(dedupKey)
                .build());

        Summary summary = new Summary(month, income, expenses,
                income.subtract(expenses), topCategories);
        sendAfterCommit(user, summary);
        return true;
    }

    // E-mail só depois do commit, igual aos outros alertas.
    private void sendAfterCommit(User user, Summary summary) {
        Runnable send = () -> emailSender.sendEmail(
                user.getEmail(), user.getName(),
                subject(summary),
                textBody(user, summary),
                htmlBody(user, summary),
                "resumo mensal");
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCommit() {
                            send.run();
                        }
                    });
        } else {
            send.run();
        }
    }

    private String subject(Summary summary) {
        return "FinTrack — seu resumo de " + monthLabel(summary.month());
    }

    private String textBody(User user, Summary summary) {
        StringBuilder body = new StringBuilder();
        body.append("Olá, ").append(user.getName()).append(".\n\n");
        body.append("Fechou ").append(monthLabel(summary.month()))
                .append(". Como foi o mês:\n\n");
        body.append("- Receitas: ").append(money(summary.income())).append("\n");
        body.append("- Despesas: ").append(money(summary.expenses())).append("\n");
        body.append("- Saldo do mês: ").append(money(summary.balance())).append("\n");
        if (!summary.topCategories().isEmpty()) {
            body.append("\nOnde mais pesou:\n\n");
            for (CategoryTotal category : summary.topCategories()) {
                body.append("- ").append(category.name())
                        .append(": ").append(money(category.total())).append("\n");
            }
        }
        body.append("\nVeja os relatórios completos em ")
                .append(frontendUrl).append("/reports\n");
        body.append("\nVocê recebe este resumo porque ativou o resumo mensal "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.\n");
        return body.toString();
    }

    private String htmlBody(User user, Summary summary) {
        StringBuilder body = new StringBuilder();
        body.append("<p>Olá, ").append(BrevoEmailSender.escapeHtml(user.getName()))
                .append(".</p>");
        body.append("<p>Fechou ").append(monthLabel(summary.month()))
                .append(". Como foi o mês:</p><ul>");
        body.append("<li>Receitas: ").append(money(summary.income())).append("</li>");
        body.append("<li>Despesas: ").append(money(summary.expenses())).append("</li>");
        body.append("<li><strong>Saldo do mês: ").append(money(summary.balance()))
                .append("</strong></li></ul>");
        if (!summary.topCategories().isEmpty()) {
            body.append("<p>Onde mais pesou:</p><ul>");
            for (CategoryTotal category : summary.topCategories()) {
                body.append("<li>")
                        .append(BrevoEmailSender.escapeHtml(category.name()))
                        .append(": ").append(money(category.total())).append("</li>");
            }
            body.append("</ul>");
        }
        body.append("<p><a href=\"").append(frontendUrl)
                .append("/reports\">Ver relatórios no FinTrack</a></p>");
        body.append("<p>Você recebe este resumo porque ativou o resumo mensal "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.</p>");
        return body.toString();
    }

    private String monthLabel(YearMonth month) {
        return MONTH_FORMAT.format(month.atDay(1));
    }

    private String money(BigDecimal value) {
        return NumberFormat.getCurrencyInstance(PT_BR).format(value);
    }

    private record CategoryTotal(String name, BigDecimal total) {
    }

    private record Summary(YearMonth month, BigDecimal income, BigDecimal expenses,
                           BigDecimal balance, List<CategoryTotal> topCategories) {
    }

    // Remove as barras do fim da URL sem regex: o padrão "/+$" tem
    // custo super-linear em entradas longas (apontamento do Sonar).
    private static String semBarrasFinais(String url) {
        int fim = url.length();
        while (fim > 0 && url.charAt(fim - 1) == '/') {
            fim--;
        }
        return url.substring(0, fim);
    }
}
