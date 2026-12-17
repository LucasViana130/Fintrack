package com.projeto.fintrack.observability;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * As métricas de negócio são contadores simples: cada chamada soma
 * um, e o nome é o combinado com o dashboard do Grafana.
 */
class BusinessMetricsTest {

    @Test
    @DisplayName("transação criada incrementa o contador próprio")
    void transactionCreated_incrementaContador() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(registry);

        metrics.transactionCreated();
        metrics.transactionCreated();

        assertThat(registry.counter("fintrack.transactions.created").count())
                .isEqualTo(2.0);
    }

    @Test
    @DisplayName("e-mail enviado incrementa o contador próprio")
    void emailSent_incrementaContador() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        BusinessMetrics metrics = new BusinessMetrics(registry);

        metrics.emailSent();

        assertThat(registry.counter("fintrack.emails.sent").count())
                .isEqualTo(1.0);
    }
}
