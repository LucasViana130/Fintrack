package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.AlertPreference;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AlertPreferenceRepository extends JpaRepository<AlertPreference, Long> {

    // Quem ligou o alerta de recorrentes: a checagem diária só olha
    // para essas pessoas, ninguém recebe aviso que não pediu.
    List<AlertPreference> findByRecurringAlertsEnabledTrue();

    // Quem ligou o resumo mensal: mesma lógica, a checagem do
    // começo do mês só olha para essas pessoas.
    List<AlertPreference> findByMonthlySummaryEnabledTrue();
}
