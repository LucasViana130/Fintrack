package com.projeto.fintrack.support;

import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * Base para os testes de integração da camada de dados (repositórios e
 * consultas JPQL), sem subir a API inteira.
 *
 * <p>O {@code @DataJpaTest} sobe só o JPA e os repositórios, o que deixa
 * esses testes bem mais rápidos que os de API. O ponto crucial é o
 * {@code replace = NONE}: sem ele, o Spring trocaria o banco por um H2
 * em memória, e as consultas seriam testadas num banco diferente do de
 * produção — justamente o que queremos evitar. Com {@code NONE}, vale o
 * PostgreSQL do Testcontainers, com as migrations do Flyway aplicadas.
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
public abstract class AbstractRepositoryIT {
}
