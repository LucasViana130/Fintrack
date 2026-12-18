package com.projeto.fintrack.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.support.AbstractApiIT;
import com.projeto.fintrack.support.AuthHelper;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Teste de contrato da API, a partir do OpenAPI que o springdoc gera.
 *
 * <p>O frontend é do mesmo dono e não usa tipos gerados, então o
 * risco real não é falta de plataforma de contrato: é o backend
 * mudar a forma de uma resposta (campo renomeado, tipo trocado, rota
 * removida) e a tela quebrar em silêncio. Este teste trava as duas
 * pontas desse risco:
 *
 * <ol>
 *   <li><b>Snapshot versionado</b> ({@code docs/openapi.json}): o
 *   documento gerado pela aplicação tem de ser igual ao arquivo no
 *   repositório. Mudou o contrato, o teste reprova até o snapshot
 *   ser atualizado no mesmo diff — assim toda mudança de contrato
 *   aparece na revisão, nunca passa despercebida. No CI, um job com
 *   o oasdiff ainda compara o snapshot novo com o da base e reprova
 *   mudança incompatível.</li>
 *   <li><b>Resposta real contra o schema</b>: as rotas que o
 *   frontend mais usa são chamadas de verdade e o corpo é validado
 *   contra o schema publicado. Isso pega o caso que o snapshot
 *   sozinho não pega: o DTO mudou, o schema acompanhou, mas a
 *   resposta divergiu do que foi documentado.</li>
 * </ol>
 *
 * <p>Para regenerar o snapshot depois de uma mudança de contrato
 * intencional:
 * {@code ./mvnw verify -Dit.test=OpenApiContractIT -Dopenapi.snapshot.update=true}
 * e revisar o diff de {@code docs/openapi.json} antes de commitar.
 *
 * <p>Por que não Pact: ver ADR 0008.
 */
class OpenApiContractIT extends AbstractApiIT {

    /** Foto oficial do contrato, versionada junto do código. */
    private static final Path SNAPSHOT = Path.of("docs", "openapi.json");

    @Test
    @DisplayName("OpenAPI gerado é igual ao snapshot versionado em docs/openapi.json")
    void apiDocs_matchesVersionedSnapshot() throws Exception {
        JsonNode generated = normalize(fetchApiDocs());

        if (Boolean.getBoolean("openapi.snapshot.update")) {
            // Modo regeneração: escreve o snapshot e não afirma nada.
            // Quem roda assim revisa o diff do arquivo em seguida.
            String pretty = objectMapper.copy()
                    .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .writerWithDefaultPrettyPrinter()
                    .writeValueAsString(generated);
            Files.writeString(SNAPSHOT, pretty + System.lineSeparator());
            return;
        }

        assertThat(Files.exists(SNAPSHOT))
                .as("snapshot do contrato não encontrado em %s", SNAPSHOT)
                .isTrue();
        JsonNode snapshot = normalize(objectMapper.readTree(Files.readString(SNAPSHOT)));

        assertThat(generated)
                .as("o contrato mudou: revise a mudança e, se for intencional, "
                        + "regenere o snapshot com "
                        + "./mvnw verify -Dit.test=OpenApiContractIT "
                        + "-Dopenapi.snapshot.update=true")
                .isEqualTo(snapshot);
    }

    @Test
    @DisplayName("respostas das rotas principais estão conformes o schema publicado")
    void mainRoutes_responsesMatchPublishedSchema() throws Exception {
        JsonNode contract = objectMapper.readTree(Files.readString(SNAPSHOT));

        // Usuário, conta, categoria e uma transação de verdade, para
        // as listagens e os relatórios terem conteúdo para validar.
        AuthHelper.AuthenticatedUser user = AuthHelper.registerAndLogin(mockMvc, objectMapper);
        String auth = user.authorizationHeader();

        JsonNode account = call(post("/api/accounts").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(TestFixtures.accountRequest())), 201);
        long accountId = account.get("id").asLong();

        // Categoria padrão de despesa, escolhida pelo tipo para não
        // depender da ordem em que a listagem devolve as categorias.
        JsonNode categories = call(get("/api/categories").header("Authorization", auth), 200);
        long categoryId = -1;
        for (JsonNode category : categories) {
            if ("EXPENSE".equals(category.path("type").asText())) {
                categoryId = category.get("id").asLong();
                break;
            }
        }
        assertThat(categoryId).as("categoria padrão de despesa").isPositive();

        call(post("/api/transactions").header("Authorization", auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        TestFixtures.expenseRequest(accountId, categoryId))), 201);

        // Login: a resposta que abre a sessão no frontend.
        JsonNode login = call(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new LoginRequest(user.email(), user.password()))), 200);
        assertConforms(contract, "/api/auth/login", "post", "200", login);

        // Listagem paginada de transações, com uma transação dentro.
        JsonNode transactions = call(get("/api/transactions")
                .header("Authorization", auth)
                .param("page", "0").param("size", "20"), 200);
        assertConforms(contract, "/api/transactions", "get", "200", transactions);

        // Os três relatórios que alimentam o dashboard.
        LocalDate date = TestFixtures.DEFAULT_DATE;
        JsonNode monthly = call(get("/api/reports/monthly-summary")
                .header("Authorization", auth)
                .param("year", String.valueOf(date.getYear()))
                .param("month", String.valueOf(date.getMonthValue())), 200);
        assertConforms(contract, "/api/reports/monthly-summary", "get", "200", monthly);

        JsonNode byCategory = call(get("/api/reports/expenses-by-category")
                .header("Authorization", auth)
                .param("startDate", date.withDayOfMonth(1).toString())
                .param("endDate", date.withDayOfMonth(date.lengthOfMonth()).toString()), 200);
        assertConforms(contract, "/api/reports/expenses-by-category", "get", "200", byCategory);

        JsonNode evolution = call(get("/api/reports/balance-evolution")
                .header("Authorization", auth), 200);
        assertConforms(contract, "/api/reports/balance-evolution", "get", "200", evolution);

        // Formato de erro: login com senha errada responde 401 no
        // formato que o frontend usa para mostrar a mensagem.
        JsonNode error = call(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                        new LoginRequest(user.email(), "senha-errada-123"))), 401);
        assertConforms(contract, "/api/auth/login", "post", "401", error);
    }

    /** Busca o OpenAPI gerado pela aplicação (perfil test mantém ligado). */
    private JsonNode fetchApiDocs() throws Exception {
        String body = mockMvc.perform(get("/api-docs"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    /**
     * Remove o que muda conforme onde a aplicação roda: o bloco
     * {@code servers} traz a URL de quem chamou (localhost na máquina,
     * outro host no CI) e não faz parte do contrato com o frontend.
     */
    private JsonNode normalize(JsonNode document) {
        JsonNode copy = document.deepCopy();
        if (copy instanceof ObjectNode object) {
            object.remove("servers");
        }
        return copy;
    }

    /** Executa a requisição, afirma o status e devolve o corpo em JSON. */
    private JsonNode call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                          int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(request)
                .andExpect(status().is(expectedStatus))
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    /** Valida o corpo contra o schema da resposta documentada para a rota. */
    private void assertConforms(JsonNode contract, String path, String method,
                                String statusCode, JsonNode body) {
        JsonNode schema = contract.path("paths").path(path).path(method)
                .path("responses").path(statusCode)
                .path("content").path("*/*").path("schema");
        assertThat(schema.isMissingNode())
                .as("schema não encontrado no snapshot para %s %s -> %s", method, path, statusCode)
                .isFalse();

        List<String> errors = OpenApiSchemaValidator.validate(body, schema, contract);
        assertThat(errors)
                .as("resposta de %s %s divergiu do schema publicado", method, path)
                .isEmpty();
    }
}
