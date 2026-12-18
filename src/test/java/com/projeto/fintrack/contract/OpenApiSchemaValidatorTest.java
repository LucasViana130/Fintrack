package com.projeto.fintrack.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Testes do validador usado pelo teste de contrato.
 *
 * <p>O validador é código de teste, mas é ele quem decide se uma
 * resposta está conforme o schema: se ele deixar passar campo
 * renomeado ou tipo trocado, o teste de contrato vira enfeite.
 * Por isso os casos que ele precisa pegar estão travados aqui.
 */
class OpenApiSchemaValidatorTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Documento mínimo com um schema nomeado, para exercitar o $ref. */
    private JsonNode root() throws Exception {
        return objectMapper.readTree("""
                {
                  "components": {
                    "schemas": {
                      "Conta": {
                        "type": "object",
                        "required": ["id"],
                        "properties": {
                          "id": {"type": "integer"},
                          "nome": {"type": "string"},
                          "descricao": {"type": "string"},
                          "tipo": {"type": "string", "enum": ["CHECKING", "SAVINGS"]},
                          "tags": {"type": "array", "items": {"type": "string"}}
                        }
                      }
                    }
                  }
                }
                """);
    }

    private JsonNode refConta() throws Exception {
        return objectMapper.readTree("{\"$ref\": \"#/components/schemas/Conta\"}");
    }

    @Test
    @DisplayName("resposta conforme o schema, com null em campo opcional, não gera erro")
    void validate_conformingResponse_noErrors() throws Exception {
        JsonNode value = objectMapper.readTree("""
                {"id": 1, "nome": "Conta", "descricao": null,
                 "tipo": "CHECKING", "tags": ["a", "b"]}
                """);

        assertThat(OpenApiSchemaValidator.validate(value, refConta(), root())).isEmpty();
    }

    @Test
    @DisplayName("campo renomeado aparece como não documentado; opcional ausente não é erro")
    void validate_renamedField_reportsUndocumented() throws Exception {
        // "nome" virou "name" e "descricao" (opcional, anulável)
        // simplesmente não veio: só o renomeado é problema.
        JsonNode value = objectMapper.readTree("""
                {"id": 1, "name": "Conta", "tipo": "CHECKING", "tags": []}
                """);

        assertThat(OpenApiSchemaValidator.validate(value, refConta(), root()))
                .anyMatch(error -> error.contains("$.name"))
                .noneMatch(error -> error.contains("$.descricao"));
    }

    @Test
    @DisplayName("tipo trocado e valor fora do enum são apontados com o caminho")
    void validate_wrongTypeAndEnum_reportsPath() throws Exception {
        JsonNode value = objectMapper.readTree("""
                {"id": "um", "nome": "Conta", "descricao": "x",
                 "tipo": "POUPANCA", "tags": [1]}
                """);

        assertThat(OpenApiSchemaValidator.validate(value, refConta(), root()))
                .anyMatch(error -> error.contains("$.id"))
                .anyMatch(error -> error.contains("$.tipo"))
                .anyMatch(error -> error.contains("$.tags[0]"));
    }

    @Test
    @DisplayName("campo obrigatório null é erro, mesmo com o campo presente")
    void validate_requiredFieldNull_reportsError() throws Exception {
        JsonNode value = objectMapper.readTree("""
                {"id": null, "nome": "Conta", "descricao": null,
                 "tipo": "SAVINGS", "tags": []}
                """);

        assertThat(OpenApiSchemaValidator.validate(value, refConta(), root()))
                .anyMatch(error -> error.contains("$.id"));
    }
}
