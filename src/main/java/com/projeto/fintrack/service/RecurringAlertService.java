package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.AlertPreference;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.RecurringTransaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.RecurringTransactionRepository;
import com.projeto.fintrack.repository.UserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Alerta por e-mail de recorrentes vencendo em até 2 dias.
 *
 * <p><b>Quem dispara:</b> não há agendador dentro da aplicação — a
 * instância gratuita hiberna e um {@code @Scheduled} não rodaria.
 * Quem chama a checagem uma vez por dia é o workflow agendado do
 * GitHub Actions, pelo endpoint interno protegido (ver
 * {@code InternalAlertsController}). Este serviço só sabe responder
 * "o que vence na janela e ainda não foi avisado?".
 *
 * <p><b>Janela, não dia exato:</b> avisamos ocorrências com
 * vencimento entre hoje e daqui a 2 dias. Se a checagem de um dia
 * falhar (GitHub fora do ar, deploy no meio), a do dia seguinte ainda
 * pega a ocorrência — talvez com 1 dia de antecedência em vez de 2,
 * mas avisa. Passou da janela, não avisamos mais: e-mail dizendo que
 * algo "venceu ontem" não ajuda a se planejar, e o lançamento já foi
 * gerado pela geração preguiçosa de qualquer forma.
 *
 * <p><b>Quem recebe é o dono da conta</b>, conforme o toggle dele —
 * inclusive de regra que um editor criou na conta conjunta. Avisar
 * o autor da regra deixaria o dono sem saber do vencimento na
 * própria conta. Convidado não recebe aviso de conta alheia.
 *
 * <p><b>Um e-mail por usuário e rodada:</b> se três contas vencem na
 * janela, chega um e-mail só listando as três, não três e-mails. A
 * trava contra repetição continua por ocorrência: cada uma vira uma
 * linha em {@code email_alert_sends} com chave
 * {@code RECURRING:{regra}:{mês}}, gravada antes do envio na mesma
 * transação. Rodar a checagem duas vezes no mesmo dia não duplica
 * nada — na segunda, todas as ocorrências já constam como avisadas.
 */
@Slf4j
@Service
public class RecurringAlertService {

    /** Quantos dias à frente a janela de aviso alcança. */
    static final int DAYS_AHEAD = 2;

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final AlertPreferenceRepository preferenceRepository;
    private final UserRepository userRepository;
    private final RecurringTransactionRepository recurringRepository;
    private final EmailAlertSendRepository sendRepository;
    private final BrevoEmailSender emailSender;
    private final Clock clock;
    private final String frontendUrl;

    public RecurringAlertService(
            AlertPreferenceRepository preferenceRepository,
            UserRepository userRepository,
            RecurringTransactionRepository recurringRepository,
            EmailAlertSendRepository sendRepository,
            BrevoEmailSender emailSender,
            Clock clock,
            @Value("${application.mail.frontend-url:https://fintrack-web-rosy.vercel.app}")
            String frontendUrl) {
        this.preferenceRepository = preferenceRepository;
        this.userRepository = userRepository;
        this.recurringRepository = recurringRepository;
        this.sendRepository = sendRepository;
        this.emailSender = emailSender;
        this.clock = clock;
        this.frontendUrl = semBarrasFinais(frontendUrl);
    }

    /** Resumo de uma rodada, para o endpoint interno responder. */
    public record Result(int usersChecked, int emailsSent, int occurrencesAlerted) {
    }

    /**
     * Roda a checagem do dia para todo mundo que ligou o alerta.
     * Falha de um usuário não impede os demais: cada um é tratado
     * isolado e o erro vira log, sem dado financeiro.
     */
    @Transactional
    public Result checkDueSoon() {
        List<AlertPreference> preferences =
                preferenceRepository.findByRecurringAlertsEnabledTrue();
        if (preferences.isEmpty()) {
            return new Result(0, 0, 0);
        }
        if (!emailSender.isConfigured()) {
            // Mesmo cuidado do alerta de orçamento: sem Brevo não
            // gravamos envio como feito, para a ocorrência não ser
            // consumida em silêncio antes de a chave existir.
            log.warn("Checagem de recorrentes com {} usuário(s) optante(s), mas o "
                    + "e-mail não está configurado (BREVO_API_KEY/MAIL_FROM_EMAIL).",
                    preferences.size());
            return new Result(preferences.size(), 0, 0);
        }

        Map<Long, User> usersById = userRepository
                .findAllById(preferences.stream().map(AlertPreference::getUserId).toList())
                .stream().collect(Collectors.toMap(User::getId, Function.identity()));

        int emails = 0;
        int occurrences = 0;
        for (AlertPreference preference : preferences) {
            User user = usersById.get(preference.getUserId());
            if (user == null) {
                continue;
            }
            try {
                int alerted = checkUser(user);
                if (alerted > 0) {
                    emails++;
                    occurrences += alerted;
                }
            } catch (Exception e) {
                log.error("Falha na checagem de recorrentes do usuário {}: {}",
                        user.getId(), e.getMessage());
            }
        }
        return new Result(preferences.size(), emails, occurrences);
    }

    /** Avisa as ocorrências novas da janela; devolve quantas foram. */
    private int checkUser(User user) {
        LocalDate today = LocalDate.now(clock);
        LocalDate windowEnd = today.plusDays(DAYS_AHEAD);

        List<Occurrence> due = new ArrayList<>();
        for (RecurringTransaction rule
                : recurringRepository.findActiveByAccountOwnerId(user.getId())) {
            due.addAll(occurrencesInWindow(rule, today, windowEnd));
        }
        if (due.isEmpty()) {
            return 0;
        }

        List<String> keys = due.stream().map(Occurrence::dedupKey).toList();
        Set<String> alreadySent = new HashSet<>(sendRepository
                .findByUserIdAndDedupKeyIn(user.getId(), keys)
                .stream().map(EmailAlertSend::getDedupKey).toList());
        List<Occurrence> fresh = due.stream()
                .filter(o -> !alreadySent.contains(o.dedupKey()))
                .sorted(Comparator.comparing(Occurrence::date)
                        .thenComparing(o -> o.rule().getId()))
                .toList();
        if (fresh.isEmpty()) {
            return 0;
        }

        // Registra antes de enviar, na mesma transação: é a trava
        // contra a rodada de amanhã (ou uma repetida hoje) avisar a
        // mesma ocorrência de novo.
        sendRepository.saveAll(fresh.stream()
                .map(o -> EmailAlertSend.builder()
                        .user(user)
                        .alertType("RECURRING_DUE")
                        .dedupKey(o.dedupKey())
                        .build())
                .toList());

        sendAfterCommit(user, fresh, today);
        return fresh.size();
    }

    /**
     * Ocorrências da regra dentro da janela. Regra pausada nem chega
     * aqui (a consulta só traz ativas); regra que começa no futuro
     * só entra quando o mês inicial alcança a janela. Dia 31 cai
     * para o último dia do mês, igual à geração.
     */
    private List<Occurrence> occurrencesInWindow(
            RecurringTransaction rule, LocalDate today, LocalDate windowEnd) {
        List<Occurrence> occurrences = new ArrayList<>();
        YearMonth month = YearMonth.from(today);
        YearMonth start = YearMonth.parse(rule.getStartMonth());
        if (month.isBefore(start)) {
            month = start;
        }
        YearMonth lastMonth = YearMonth.from(windowEnd);
        while (!month.isAfter(lastMonth)) {
            LocalDate date = month.atDay(Math.min(rule.getDayOfMonth(), month.lengthOfMonth()));
            if (!date.isBefore(today) && !date.isAfter(windowEnd)) {
                occurrences.add(new Occurrence(rule, month, date));
            }
            month = month.plusMonths(1);
        }
        return occurrences;
    }

    // E-mail só depois do commit, igual aos outros alertas: nunca
    // avisar uma ocorrência cujo registro de envio foi revertido.
    private void sendAfterCommit(User user, List<Occurrence> occurrences, LocalDate today) {
        Runnable send = () -> emailSender.sendEmail(
                user.getEmail(), user.getName(),
                subject(occurrences, today),
                textBody(user, occurrences, today),
                htmlBody(user, occurrences, today),
                "alerta de recorrentes");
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

    private String subject(List<Occurrence> occurrences, LocalDate today) {
        if (occurrences.size() == 1) {
            Occurrence occurrence = occurrences.get(0);
            return "FinTrack — " + description(occurrence) + " vence "
                    + whenLabel(occurrence.date(), today);
        }
        return "FinTrack — " + occurrences.size() + " recorrentes vencendo";
    }

    private String textBody(User user, List<Occurrence> occurrences, LocalDate today) {
        StringBuilder body = new StringBuilder();
        body.append("Olá, ").append(user.getName()).append(".\n\n");
        body.append(occurrences.size() == 1
                ? "Um lançamento recorrente está para vencer:\n\n"
                : "Estes lançamentos recorrentes estão para vencer:\n\n");
        for (Occurrence occurrence : occurrences) {
            body.append("- ").append(description(occurrence))
                    .append(": ").append(money(occurrence))
                    .append(" (").append(typeLabel(occurrence)).append(")")
                    .append(", conta ").append(occurrence.rule().getAccount().getName())
                    .append(", categoria ").append(occurrence.rule().getCategory().getName())
                    .append(", vence ").append(whenLabel(occurrence.date(), today))
                    .append(" (").append(DATE_FORMAT.format(occurrence.date())).append(").\n");
        }
        body.append("\nVeja suas recorrentes em ").append(frontendUrl).append("/recurring\n");
        body.append("\nVocê recebe este aviso porque ativou os alertas de recorrentes "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.\n");
        return body.toString();
    }

    private String htmlBody(User user, List<Occurrence> occurrences, LocalDate today) {
        StringBuilder body = new StringBuilder();
        body.append("<p>Olá, ").append(BrevoEmailSender.escapeHtml(user.getName())).append(".</p>");
        body.append(occurrences.size() == 1
                ? "<p>Um lançamento recorrente está para vencer:</p><ul>"
                : "<p>Estes lançamentos recorrentes estão para vencer:</p><ul>");
        for (Occurrence occurrence : occurrences) {
            body.append("<li><strong>")
                    .append(BrevoEmailSender.escapeHtml(description(occurrence)))
                    .append("</strong>: ").append(money(occurrence))
                    .append(" (").append(typeLabel(occurrence)).append(")")
                    .append(", conta ")
                    .append(BrevoEmailSender.escapeHtml(occurrence.rule().getAccount().getName()))
                    .append(", categoria ")
                    .append(BrevoEmailSender.escapeHtml(occurrence.rule().getCategory().getName()))
                    .append(", vence ").append(whenLabel(occurrence.date(), today))
                    .append(" (").append(DATE_FORMAT.format(occurrence.date())).append(").</li>");
        }
        body.append("</ul>");
        body.append("<p><a href=\"").append(frontendUrl)
                .append("/recurring\">Ver recorrentes no FinTrack</a></p>");
        body.append("<p>Você recebe este aviso porque ativou os alertas de recorrentes "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.</p>");
        return body.toString();
    }

    // Descrição é opcional na regra; sem ela, a categoria nomeia o
    // lançamento no e-mail.
    private String description(Occurrence occurrence) {
        String description = occurrence.rule().getDescription();
        return description != null && !description.isBlank()
                ? description
                : occurrence.rule().getCategory().getName();
    }

    private String typeLabel(Occurrence occurrence) {
        return occurrence.rule().getType() == TransactionType.INCOME ? "receita" : "despesa";
    }

    private String whenLabel(LocalDate date, LocalDate today) {
        if (date.equals(today)) {
            return "hoje";
        }
        if (date.equals(today.plusDays(1))) {
            return "amanhã";
        }
        return "em 2 dias";
    }

    private String money(Occurrence occurrence) {
        return NumberFormat.getCurrencyInstance(PT_BR)
                .format(occurrence.rule().getAmount());
    }

    private record Occurrence(RecurringTransaction rule, YearMonth month, LocalDate date) {
        String dedupKey() {
            return "RECURRING:" + rule.getId() + ":" + month;
        }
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
