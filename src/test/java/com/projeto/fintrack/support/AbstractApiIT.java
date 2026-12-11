package com.projeto.fintrack.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Base para os testes de integração da API (classes com sufixo {@code IT},
 * executadas pelo Failsafe no {@code mvn verify}).
 *
 * <p>Quem estende esta classe ganha a aplicação inteira de pé — controllers,
 * security com JWT, services, JPA e Flyway — falando com o PostgreSQL do
 * Testcontainers. As chamadas HTTP são feitas com o {@link MockMvc}, que
 * exercita a cadeia completa de filtros e controllers sem precisar abrir
 * uma porta de rede de verdade.
 *
 * <p>Convenções da suíte: cada teste cria os próprios usuários com e-mail
 * único (ver {@link AuthHelper}) e só afirma sobre os próprios dados.
 * Nada de truncar tabelas nem {@code @DirtiesContext}: os testes rodam
 * em qualquer ordem, compartilhando o mesmo contexto e o mesmo banco.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfig.class)
public abstract class AbstractApiIT {

    /** Cliente HTTP de teste: monta requisições e afirma status/corpo. */
    @Autowired
    protected MockMvc mockMvc;

    /** Converte objetos em JSON (e de volta) nas requisições/respostas. */
    @Autowired
    protected ObjectMapper objectMapper;
}
