package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.SavingsGoal;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.SavingsGoalDepositRequest;
import com.projeto.fintrack.dto.request.SavingsGoalRequest;
import com.projeto.fintrack.dto.response.SavingsGoalResponse;
import com.projeto.fintrack.repository.SavingsGoalRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Regras das metas de economia.
 *
 * <p>A meta guarda só o essencial (alvo, já guardado e prazo
 * opcional); percentual, restante e aporte mensal sugerido são
 * calculados na leitura, com o relógio injetável decidindo em que
 * mês estamos. Assim a sugestão acompanha o calendário sem precisar
 * de nenhum job atualizando linhas todo mês.
 */
@Service
@RequiredArgsConstructor
public class SavingsGoalService {

    private final SavingsGoalRepository savingsGoalRepository;
    private final UserService userService;
    private final Clock clock;

    @Transactional
    public SavingsGoalResponse create(SavingsGoalRequest request) {
        User user = userService.getAuthenticatedUser();
        SavingsGoal goal = SavingsGoal.builder()
                .user(user)
                .name(request.name().trim())
                .targetAmount(request.targetAmount())
                .currentAmount(request.currentAmount())
                .targetDate(request.targetDate())
                .build();
        return toResponse(savingsGoalRepository.save(goal));
    }

    @Transactional(readOnly = true)
    public List<SavingsGoalResponse> listAll() {
        User user = userService.getAuthenticatedUser();
        return savingsGoalRepository
                .findByUserIdOrderByTargetDateAscNameAsc(user.getId())
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public SavingsGoalResponse getById(Long id) {
        User user = userService.getAuthenticatedUser();
        return toResponse(getGoalOfUser(id, user.getId()));
    }

    @Transactional
    public SavingsGoalResponse update(Long id, SavingsGoalRequest request) {
        User user = userService.getAuthenticatedUser();
        SavingsGoal goal = getGoalOfUser(id, user.getId());
        goal.setName(request.name().trim());
        goal.setTargetAmount(request.targetAmount());
        goal.setCurrentAmount(request.currentAmount());
        goal.setTargetDate(request.targetDate());
        return toResponse(savingsGoalRepository.save(goal));
    }

    @Transactional
    public void delete(Long id) {
        User user = userService.getAuthenticatedUser();
        savingsGoalRepository.delete(getGoalOfUser(id, user.getId()));
    }

    /**
     * Registra um aporte (positivo) ou uma retirada (negativo).
     *
     * <p>Guardar além da meta é permitido — o percentual passa de
     * 100 e o restante fica em zero. Retirar mais do que já foi
     * guardado não é: o valor guardado nunca fica negativo, porque
     * ele representa dinheiro reservado, e reserva negativa não
     * significa nada.
     */
    @Transactional
    public SavingsGoalResponse deposit(Long id, SavingsGoalDepositRequest request) {
        User user = userService.getAuthenticatedUser();
        SavingsGoal goal = getGoalOfUser(id, user.getId());

        if (request.amount().signum() == 0) {
            throw new BusinessException("Valor do aporte não pode ser zero.");
        }
        BigDecimal newAmount = goal.getCurrentAmount().add(request.amount());
        if (newAmount.signum() < 0) {
            throw new BusinessException(
                    "Não é possível retirar mais do que já foi guardado nesta meta.");
        }

        goal.setCurrentAmount(newAmount);
        return toResponse(savingsGoalRepository.save(goal));
    }

    private SavingsGoalResponse toResponse(SavingsGoal goal) {
        BigDecimal target = goal.getTargetAmount();
        BigDecimal current = goal.getCurrentAmount();

        // Percentual com uma casa decimal (ex.: 75.0). Pode passar
        // de 100 quando guardou além da meta — nada de travar aqui.
        BigDecimal progressPercent = current
                .multiply(BigDecimal.valueOf(100))
                .divide(target, 1, RoundingMode.HALF_UP);

        // Restante nunca negativo: meta alcançada ou superada
        // mostra zero faltando, não um valor "sobrando".
        BigDecimal remaining = target.subtract(current).max(BigDecimal.ZERO);

        Long monthsRemaining = null;
        BigDecimal suggestedMonthly = null;
        if (goal.getTargetDate() != null) {
            monthsRemaining = monthsRemaining(goal.getTargetDate());
            suggestedMonthly = suggestedMonthlyAmount(remaining, monthsRemaining);
        }

        return new SavingsGoalResponse(
                goal.getId(),
                goal.getName(),
                target,
                current,
                goal.getTargetDate(),
                progressPercent,
                remaining,
                monthsRemaining,
                suggestedMonthly,
                goal.getCreatedAt(),
                goal.getUpdatedAt());
    }

    /**
     * Meses-calendário entre o mês corrente e o mês do prazo.
     *
     * <p>Conta por mês, não por dia: prazo em qualquer dia do mês
     * que vem significa um aporte mensal pela frente. Prazo neste
     * mês ou já vencido devolve zero — não há mês futuro para
     * espalhar o restante.
     */
    private long monthsRemaining(LocalDate targetDate) {
        long months = ChronoUnit.MONTHS.between(
                YearMonth.now(clock), YearMonth.from(targetDate));
        return Math.max(months, 0);
    }

    private BigDecimal suggestedMonthlyAmount(BigDecimal remaining, long monthsRemaining) {
        if (remaining.signum() == 0) {
            return BigDecimal.ZERO.setScale(2);
        }
        if (monthsRemaining == 0) {
            // Vencida ou vencendo neste mês: para chegar lá, é
            // guardar tudo o que falta de uma vez.
            return remaining;
        }
        // Arredonda para cima em centavos: sugerir um centavo a
        // menos por mês faria a meta fechar faltando dinheiro.
        return remaining.divide(
                BigDecimal.valueOf(monthsRemaining), 2, RoundingMode.CEILING);
    }

    private SavingsGoal getGoalOfUser(Long goalId, Long userId) {
        return savingsGoalRepository.findByIdAndUserId(goalId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Meta de economia", goalId));
    }
}
