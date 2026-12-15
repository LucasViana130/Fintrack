package com.projeto.fintrack.repository;

import com.projeto.fintrack.domain.entity.EmailAlertSend;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface EmailAlertSendRepository extends JpaRepository<EmailAlertSend, Long> {

    // Chaves já enviadas entre as candidatas: uma consulta só, em vez
    // de perguntar ao banco alerta por alerta na hora de checar.
    List<EmailAlertSend> findByUserIdAndDedupKeyIn(Long userId, Collection<String> dedupKeys);
}
