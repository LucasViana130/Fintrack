package com.projeto.fintrack.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Trava a configuração do Actuator lendo os arquivos YAML direto do
 * disco, sem subir o contexto do Spring.
 *
 * Por que assim: o risco aqui não é regra de negócio, é alguém um dia
 * afrouxar a exposição dos endpoints operacionais (env, beans,
 * heapdump...) ou ligar o show-details em produção sem perceber.
 * Este teste falha na hora se isso acontecer. Subir a aplicação
 * inteira só para conferir propriedade seria pesado e exigiria banco;
 * o comportamento em runtime (health respondendo UP com o banco) é
 * coberto pelo teste de integração e pelo smoke test do compose no CI.
 */
class ActuatorConfigTest {

    @Test
    @DisplayName("configuração comum expõe só health e info, sem detalhes, com probes ligados")
    void commonConfig_exposesOnlyHealthAndInfo() throws IOException {
        Map<String, Object> management = managementOf("application.yml");

        assertThat(exposureInclude(management)).isEqualTo("health,info");
        assertThat(health(management).get("show-details")).isEqualTo("never");

        @SuppressWarnings("unchecked")
        Map<String, Object> probes = (Map<String, Object>) health(management).get("probes");
        assertThat(probes.get("enabled")).isEqualTo(true);

        // O readiness precisa incluir o banco: sem o "db" no grupo,
        // ele responderia UP mesmo com o PostgreSQL fora do ar.
        @SuppressWarnings("unchecked")
        Map<String, Object> group = (Map<String, Object>) health(management).get("group");
        @SuppressWarnings("unchecked")
        Map<String, Object> readiness = (Map<String, Object>) group.get("readiness");
        assertThat(readiness.get("include")).isEqualTo("readinessState,db");
    }

    @Test
    @DisplayName("produção reafirma exposição mínima e show-details desligado")
    void prodConfig_keepsActuatorLockedDown() throws IOException {
        Map<String, Object> management = managementOf("application-prod.yml");

        assertThat(exposureInclude(management)).isEqualTo("health,info");
        assertThat(health(management).get("show-details")).isEqualTo("never");
    }

    @Test
    @DisplayName("dev mostra detalhes do health para depurar, e só o dev")
    void devConfig_showsHealthDetails() throws IOException {
        Map<String, Object> management = managementOf("application-dev.yml");

        assertThat(health(management).get("show-details")).isEqualTo("always");
    }

    // --- Leitura dos YAML -------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Object> managementOf(String fileName) throws IOException {
        Path path = Path.of("src/main/resources", fileName);
        try (InputStream in = Files.newInputStream(path)) {
            Map<String, Object> root = new Yaml().load(in);
            return (Map<String, Object>) root.get("management");
        }
    }

    @SuppressWarnings("unchecked")
    private String exposureInclude(Map<String, Object> management) {
        Map<String, Object> endpoints = (Map<String, Object>) management.get("endpoints");
        Map<String, Object> web = (Map<String, Object>) endpoints.get("web");
        Map<String, Object> exposure = (Map<String, Object>) web.get("exposure");
        return (String) exposure.get("include");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> health(Map<String, Object> management) {
        Map<String, Object> endpoint = (Map<String, Object>) management.get("endpoint");
        return (Map<String, Object>) endpoint.get("health");
    }
}
