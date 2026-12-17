package com.projeto.fintrack.observability;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trava a decisão do ADR 0007 na configuração: o endpoint de
 * métricas do Prometheus só é exposto no perfil dev. Se alguém
 * afrouxar o arquivo comum ou o de produção, este teste quebra
 * antes de a métrica ir para a internet.
 */
class ActuatorExposureTest {

    private String read(String file) throws IOException {
        return Files.readString(Path.of("src/main/resources", file));
    }

    @Test
    @DisplayName("perfil dev expõe o endpoint prometheus")
    void dev_expoePrometheus() throws IOException {
        assertThat(read("application-dev.yml"))
                .contains("include: health,info,prometheus");
    }

    @Test
    @DisplayName("arquivo comum e produção expõem só health e info")
    void comumEProd_naoExpoemPrometheus() throws IOException {
        assertThat(read("application.yml")).contains("include: health,info");
        assertThat(read("application.yml")).doesNotContain("include: health,info,prometheus");
        assertThat(read("application-prod.yml")).contains("include: health,info");
        assertThat(read("application-prod.yml"))
                .doesNotContain("include: health,info,prometheus");
    }
}
