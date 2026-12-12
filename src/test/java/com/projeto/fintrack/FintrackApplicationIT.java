package com.projeto.fintrack;

import com.projeto.fintrack.support.AbstractApiIT;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Teste de fumaça da aplicação inteira, substituindo o antigo
 * {@code FintrackApplicationTests} (que só subia o contexto e exigia um
 * Postgres e um JWT_SECRET configurados à mão na máquina).
 *
 * <p>Agora ele roda contra o PostgreSQL descartável do Testcontainers,
 * com as migrations aplicadas do zero, e afirma três coisas que
 * precisam ser verdade para qualquer outro teste fazer sentido:
 * o contexto do Spring sobe, o Flyway aplicou todas as migrations e
 * as categorias padrão foram semeadas.
 */
class FintrackApplicationIT extends AbstractApiIT {

    /** Consultas diretas ao banco para conferir Flyway e o seed. */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("contexto sobe, Flyway aplica todas as migrations e as 14 categorias padrão existem")
    void contextLoads_flywayAppliedAndDefaultCategoriesSeeded() {
        // O simples fato de este teste executar já prova que o contexto
        // subiu (beans, security, JPA e datasource do container).

        // flyway_schema_history registra uma linha por migration aplicada.
        // São 10 migrations versionadas hoje (V1 a V10), todas com sucesso.
        Integer appliedMigrations = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history "
                        + "WHERE success = true AND version IS NOT NULL",
                Integer.class);
        assertThat(appliedMigrations).isEqualTo(10);

        // Categorias padrão são as sem dono (user_id nulo), criadas pela
        // migration V5: 5 de receita + 9 de despesa = 14.
        Integer defaultCategories = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM categories WHERE user_id IS NULL",
                Integer.class);
        assertThat(defaultCategories).isEqualTo(14);
    }
}
