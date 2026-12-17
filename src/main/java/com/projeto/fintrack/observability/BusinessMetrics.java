package com.projeto.fintrack.observability;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Métricas de negócio do FinTrack, além das automáticas do
 * Micrometer (HTTP, JVM, pool de conexões).
 *
 * <p>Centralizar aqui evita espalhar nomes de métrica pelos
 * services: quem lê o dashboard e quem escreve o código enxergam o
 * mesmo vocabulário. No Prometheus os contadores aparecem como
 * {@code fintrack_transactions_created_total} e
 * {@code fintrack_emails_sent_total}.
 *
 * <p>Contador só cresce e nunca carrega dado de usuário: nada de
 * e-mail, valor ou descrição como tag, porque tag com valor único
 * explode a cardinalidade e vaza informação no dashboard.
 */
@Component
public class BusinessMetrics {

    private final MeterRegistry meterRegistry;

    public BusinessMetrics(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /** Uma transação manual criada pela tela/API. */
    public void transactionCreated() {
        meterRegistry.counter("fintrack.transactions.created").increment();
    }

    /** Um e-mail aceito pelo Brevo (alerta ou recuperação de senha). */
    public void emailSent() {
        meterRegistry.counter("fintrack.emails.sent").increment();
    }
}
