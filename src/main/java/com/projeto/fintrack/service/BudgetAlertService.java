package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.Budget;
import com.projeto.fintrack.domain.entity.EmailAlertSend;
import com.projeto.fintrack.domain.entity.Transaction;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.repository.AlertPreferenceRepository;
import com.projeto.fintrack.repository.BudgetRepository;
import com.projeto.fintrack.repository.EmailAlertSendRepository;
import com.projeto.fintrack.repository.TransactionRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Alerta por e-mail quando o gasto de uma categoria cruza 80% ou
 * 100% do orçamento mensal.
 *
 * <p><b>Checagem centralizada:</b> despesa entra e sai por vários
 * caminhos — transação manual, importação de CSV, parcelamento e
 * geração de recorrentes. Em vez de cada caminho ter sua própria
 * regra de alerta (e algum ficar esquecido), todos chamam
 * {@link #checkAfterExpenseChange} no fim da operação, informando as
 * categorias e meses que mexeram. Aqui recalculamos o gasto uma
 * única vez por categoria/mês afetado e enviamos só o cruzamento que
 * ainda não foi avisado naquele mês. É isso que impede uma
 * importação grande de virar uma enxurrada de e-mails: o lote inteiro
 * gera, no máximo, um e-mail consolidado por categoria.
 *
 * <p><b>Sem repetição:</b> cada faixa avisada vira uma linha em
 * {@code email_alert_sends} com chave única por usuário, categoria,
 * mês e faixa. Se o gasto cair abaixo da faixa e cruzar de novo no
 * mesmo mês, não avisamos outra vez — a pessoa já sabe. A linha é
 * gravada na mesma transação da despesa, antes do envio, então duas
 * checagens simultâneas não mandam o mesmo alerta em dobro; o e-mail
 * em si sai depois do commit, e se o Brevo falhar, vira log e a
 * operação financeira não é afetada.
 *
 * <p><b>Quem é alertado é o dono da conta</b>, não quem lançou:
 * orçamento é pessoal e o gasto que conta nele é o das contas do
 * dono, de qualquer autor. Se o editor lança na conta conjunta e
 * cruza a faixa, quem recebe o e-mail é o dono, conforme o toggle e
 * o dedup dele — o editor não recebe alerta de orçamento alheio nem
 * descobre limite ou faixa pelo comportamento do sistema. Por isso
 * cada categoria/mês afetado carrega o dono da conta onde a despesa
 * caiu, e a checagem agrupa por dono antes de avaliar.
 *
 * <p><b>Só mês corrente e futuro:</b> importar um extrato antigo ou
 * gerar recorrentes atrasadas mexe em meses já fechados, e avisar
 * hoje que o orçamento de três meses atrás estourou não ajuda
 * ninguém a agir. Meses futuros entram porque parcelamento
 * compromete o orçamento dos próximos meses na hora da compra.
 */
@Slf4j
@Service
public class BudgetAlertService {

    static final int WARNING_THRESHOLD = 80;
    static final int LIMIT_THRESHOLD = 100;

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter MONTH_FORMAT =
            DateTimeFormatter.ofPattern("MMMM 'de' yyyy", PT_BR);

    private final AlertPreferenceRepository preferenceRepository;
    private final BudgetRepository budgetRepository;
    private final TransactionRepository transactionRepository;
    private final EmailAlertSendRepository sendRepository;
    private final BrevoEmailSender emailSender;
    private final Clock clock;
    private final String frontendUrl;

    public BudgetAlertService(
            AlertPreferenceRepository preferenceRepository,
            BudgetRepository budgetRepository,
            TransactionRepository transactionRepository,
            EmailAlertSendRepository sendRepository,
            BrevoEmailSender emailSender,
            Clock clock,
            @Value("${application.mail.frontend-url:https://fintrack-web-rosy.vercel.app}")
            String frontendUrl) {
        this.preferenceRepository = preferenceRepository;
        this.budgetRepository = budgetRepository;
        this.transactionRepository = transactionRepository;
        this.sendRepository = sendRepository;
        this.emailSender = emailSender;
        this.clock = clock;
        this.frontendUrl = semBarrasFinais(frontendUrl);
    }

    /**
     * Categoria e mês que uma operação de despesa pode ter afetado,
     * junto do dono da conta onde ela caiu — é o orçamento dele que
     * pode ter cruzado a faixa, mesmo que quem lançou tenha sido um
     * editor convidado.
     */
    public record AffectedCategoryMonth(Long categoryId, YearMonth month, User accountOwner) {
    }

    /** Atalho para os caminhos que têm as transações em mãos. */
    public static List<AffectedCategoryMonth> affectedBy(Collection<Transaction> transactions) {
        // Só despesa conta para orçamento; receita na mesma categoria
        // nem existe (tipo da categoria é fixo), mas filtrar aqui
        // deixa a intenção explícita para quem chama. O dono vem da
        // conta de cada lançamento, nunca de quem chamou a operação.
        // Sem distinct aqui: User não tem equals por id, então pares
        // iguais de donos diferentes não fundiriam — quem funde é o
        // agrupamento por dono em checkAfterExpenseChange.
        return transactions.stream()
                .filter(t -> t != null && t.getType() == TransactionType.EXPENSE)
                .map(t -> new AffectedCategoryMonth(
                        t.getCategory().getId(), YearMonth.from(t.getDate()),
                        t.getAccount().getUser()))
                .toList();
    }

    /**
     * Recalcula as categorias/meses afetados e avisa os cruzamentos
     * novos de 80% e 100%. Deve ser chamado dentro da transação da
     * operação que mexeu na despesa, depois de salvar/excluir.
     *
     * <p>Nunca lança exceção por causa de e-mail: alerta é efeito
     * colateral, e a operação financeira não pode falhar porque o
     * Brevo está fora do ar.
     */
    public void checkAfterExpenseChange(Collection<AffectedCategoryMonth> affected) {
        if (affected == null || affected.isEmpty()) {
            return;
        }
        // Agrupa por dono de conta: uma operação pode tocar contas de
        // donos diferentes (mover lançamento da conta conjunta para a
        // pessoal, por exemplo), e cada dono é avaliado com o toggle,
        // os orçamentos e o dedup dele. Falha de um dono não impede
        // os demais nem a operação financeira.
        Map<Long, User> ownersById = new LinkedHashMap<>();
        Map<Long, List<AffectedCategoryMonth>> affectedByOwnerId = new LinkedHashMap<>();
        for (AffectedCategoryMonth item : affected) {
            User owner = item.accountOwner();
            ownersById.putIfAbsent(owner.getId(), owner);
            affectedByOwnerId.computeIfAbsent(owner.getId(), id -> new ArrayList<>()).add(item);
        }
        affectedByOwnerId.forEach((ownerId, ownerAffected) -> {
            try {
                doCheck(ownersById.get(ownerId), ownerAffected);
            } catch (Exception e) {
                // Sem dado financeiro no log: só o id do usuário e o erro.
                log.error("Falha na checagem de alertas de orçamento do usuário {}: {}",
                        ownerId, e.getMessage());
            }
        });
    }

    private void doCheck(User user, Collection<AffectedCategoryMonth> affected) {
        if (affected == null || affected.isEmpty()) {
            return;
        }

        boolean enabled = preferenceRepository.findById(user.getId())
                .map(p -> p.isBudgetAlertsEnabled())
                .orElse(false);
        if (!enabled) {
            return;
        }
        if (!emailSender.isConfigured()) {
            // Sem Brevo configurado não gravamos o envio como feito:
            // quando a chave entrar, o próximo lançamento ainda avisa
            // o cruzamento em vez de ele ter sido consumido em silêncio.
            log.warn("Alerta de orçamento do usuário {} não enviado: e-mail não "
                    + "configurado (BREVO_API_KEY/MAIL_FROM_EMAIL).", user.getId());
            return;
        }

        // Meses passados ficam de fora (ver javadoc da classe) e
        // duplicatas do mesmo par categoria/mês são fundidas aqui.
        YearMonth currentMonth = YearMonth.now(clock);
        Map<Long, Set<YearMonth>> monthsByCategory = new LinkedHashMap<>();
        for (AffectedCategoryMonth item : affected) {
            if (!item.month().isBefore(currentMonth)) {
                monthsByCategory
                        .computeIfAbsent(item.categoryId(), id -> new TreeSet<>())
                        .add(item.month());
            }
        }
        if (monthsByCategory.isEmpty()) {
            return;
        }

        // Garante que salvar/excluir da operação já foi para o banco
        // antes de somar o gasto; sem o flush, a soma poderia ler o
        // estado anterior à mudança dentro da mesma transação.
        transactionRepository.flush();

        List<Budget> budgets = budgetRepository
                .findByUserIdAndCategoryIdIn(user.getId(), monthsByCategory.keySet());
        for (Budget budget : budgets) {
            checkBudget(user, budget, monthsByCategory.get(budget.getCategory().getId()));
        }
    }

    private void checkBudget(User user, Budget budget, Set<YearMonth> months) {
        List<Crossing> crossings = new ArrayList<>();
        List<EmailAlertSend> toRecord = new ArrayList<>();

        for (YearMonth month : months) {
            BigDecimal spent = spentInMonth(user.getId(), budget.getCategory().getId(), month);
            int threshold = highestThresholdCrossed(spent, budget.getMonthlyLimit());
            if (threshold == 0) {
                continue;
            }

            // Se saltou direto para além de 100%, avisamos só a faixa
            // maior e registramos a de 80% como já avisada: dois
            // e-mails seguidos sobre o mesmo estouro seriam ruído.
            List<String> keys = new ArrayList<>();
            keys.add(dedupKey(budget, month, threshold));
            if (threshold == LIMIT_THRESHOLD) {
                keys.add(dedupKey(budget, month, WARNING_THRESHOLD));
            }
            Set<String> alreadySent = new HashSet<>(sendRepository
                    .findByUserIdAndDedupKeyIn(user.getId(), keys)
                    .stream().map(EmailAlertSend::getDedupKey).toList());
            if (alreadySent.contains(keys.get(0))) {
                continue;
            }

            crossings.add(new Crossing(month, threshold, spent));
            for (String key : keys) {
                if (!alreadySent.contains(key)) {
                    toRecord.add(EmailAlertSend.builder()
                            .user(user)
                            .alertType("BUDGET")
                            .dedupKey(key)
                            .build());
                }
            }
        }

        if (crossings.isEmpty()) {
            return;
        }

        // Grava o controle na mesma transação da despesa, antes de
        // enviar: é a trava contra duplicar nas próximas checagens.
        // Não forçamos flush aqui de propósito — se duas checagens
        // simultâneas colidissem na UNIQUE, o erro não pode derrubar
        // a operação financeira que disparou o alerta.
        sendRepository.saveAll(toRecord);

        crossings.sort(Comparator.comparing(Crossing::month));
        sendAfterCommit(user, budget, crossings);
    }

    private BigDecimal spentInMonth(Long userId, Long categoryId, YearMonth month) {
        LocalDate start = month.atDay(1);
        return transactionRepository
                .sumExpensesByCategoryIdsAndPeriod(userId, List.of(categoryId), start, start.plusMonths(1))
                .stream()
                .findFirst()
                .map(row -> (BigDecimal) row[1])
                .orElse(BigDecimal.ZERO);
    }

    // Comparação em valor, não em percentual arredondado: gastar
    // exatamente 80% do limite já é cruzar a faixa de aviso.
    private int highestThresholdCrossed(BigDecimal spent, BigDecimal limit) {
        if (spent.compareTo(limit) >= 0) {
            return LIMIT_THRESHOLD;
        }
        BigDecimal warningLine = limit.multiply(BigDecimal.valueOf(WARNING_THRESHOLD))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        return spent.compareTo(warningLine) >= 0 ? WARNING_THRESHOLD : 0;
    }

    private String dedupKey(Budget budget, YearMonth month, int threshold) {
        return "BUDGET:" + budget.getCategory().getId() + ":" + month + ":" + threshold;
    }

    // Mesmo cuidado da recuperação de senha: e-mail só depois do
    // commit, para nunca avisar um cruzamento de uma transação que
    // acabou revertida.
    private void sendAfterCommit(User user, Budget budget, List<Crossing> crossings) {
        Runnable send = () -> emailSender.sendEmail(
                user.getEmail(), user.getName(),
                subject(budget, crossings),
                textBody(user, budget, crossings),
                htmlBody(user, budget, crossings),
                "alerta de orçamento");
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

    private String subject(Budget budget, List<Crossing> crossings) {
        boolean exceeded = crossings.stream()
                .anyMatch(c -> c.threshold() == LIMIT_THRESHOLD);
        String category = budget.getCategory().getName();
        return exceeded
                ? "FinTrack — orçamento de " + category + " atingido"
                : "FinTrack — orçamento de " + category + " em 80%";
    }

    private String textBody(User user, Budget budget, List<Crossing> crossings) {
        StringBuilder body = new StringBuilder();
        body.append("Olá, ").append(user.getName()).append(".\n\n");
        for (Crossing crossing : crossings) {
            body.append("O gasto de ")
                    .append(budget.getCategory().getName())
                    .append(" em ").append(MONTH_FORMAT.format(crossing.month()))
                    .append(crossing.threshold() == LIMIT_THRESHOLD
                            ? " atingiu o orçamento: " : " chegou a 80% do orçamento: ")
                    .append(money(crossing.spent()))
                    .append(" de ").append(money(budget.getMonthlyLimit()))
                    .append(" (").append(percentage(crossing.spent(), budget.getMonthlyLimit()))
                    .append(").\n");
        }
        body.append("\nVeja os detalhes em ").append(frontendUrl).append("/budgets\n");
        body.append("\nVocê recebe este aviso porque ativou os alertas de orçamento "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.\n");
        return body.toString();
    }

    private String htmlBody(User user, Budget budget, List<Crossing> crossings) {
        StringBuilder body = new StringBuilder();
        body.append("<p>Olá, ").append(BrevoEmailSender.escapeHtml(user.getName())).append(".</p>");
        for (Crossing crossing : crossings) {
            body.append("<p>O gasto de <strong>")
                    .append(BrevoEmailSender.escapeHtml(budget.getCategory().getName()))
                    .append("</strong> em ").append(MONTH_FORMAT.format(crossing.month()))
                    .append(crossing.threshold() == LIMIT_THRESHOLD
                            ? " atingiu o orçamento: " : " chegou a 80% do orçamento: ")
                    .append(money(crossing.spent()))
                    .append(" de ").append(money(budget.getMonthlyLimit()))
                    .append(" (").append(percentage(crossing.spent(), budget.getMonthlyLimit()))
                    .append(").</p>");
        }
        body.append("<p><a href=\"").append(frontendUrl)
                .append("/budgets\">Ver orçamentos no FinTrack</a></p>");
        body.append("<p>Você recebe este aviso porque ativou os alertas de orçamento "
                + "nas configurações do FinTrack. Para desligar, é só voltar lá.</p>");
        return body.toString();
    }

    private String money(BigDecimal value) {
        return NumberFormat.getCurrencyInstance(PT_BR).format(value);
    }

    private String percentage(BigDecimal spent, BigDecimal limit) {
        BigDecimal percentage = spent.multiply(BigDecimal.valueOf(100))
                .divide(limit, 1, RoundingMode.HALF_UP);
        return percentage.toPlainString().replace('.', ',') + "%";
    }

    private record Crossing(YearMonth month, int threshold, BigDecimal spent) {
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
