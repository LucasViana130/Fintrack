package com.projeto.fintrack.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Sobe um PostgreSQL de verdade, em container Docker, só durante os
 * testes de integração.
 *
 * <p>Por que não usar um banco em memória (H2) nem o Postgres da máquina?
 * Porque as migrations do Flyway e as consultas usam recursos específicos
 * do PostgreSQL, e porque a suíte precisa rodar igual na máquina de
 * qualquer pessoa e no CI, sem depender de um banco instalado e
 * configurado à mão. O Testcontainers cria o container, espera ele ficar
 * pronto e o destrói no fim; cada execução começa de um banco limpo,
 * onde o Flyway aplica todas as migrations do zero — igual à produção.
 *
 * <p>Requer Docker em execução na máquina que roda os testes (*IT).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfig {

    /**
     * O {@code @ServiceConnection} faz o Spring Boot ler host, porta,
     * usuário e senha direto do container e montar o datasource sozinho —
     * por isso não há URL de banco nenhuma no application-test.yml.
     * A imagem é a mesma versão maior do banco de produção (Postgres 16).
     */
    @Bean
    @ServiceConnection
    PostgreSQLContainer<?> postgres() {
        return new PostgreSQLContainer<>("postgres:16-alpine");
    }
}
