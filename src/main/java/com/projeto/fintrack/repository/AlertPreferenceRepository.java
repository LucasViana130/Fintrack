package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.AlertPreference;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AlertPreferenceRepository extends JpaRepository<AlertPreference, Long> {
}
