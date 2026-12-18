package com.projeto.fintrack.contract;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validador mínimo de resposta contra o schema do OpenAPI publicado.
 *
 * <p>Ele cobre só o subconjunto de JSON Schema que o springdoc emite
 * para os DTOs deste projeto: {@code $ref} para
 * {@code #/components/schemas/...}, {@code type} (inclusive a forma
 * de lista do OpenAPI 3.1, ex.: {@code ["string", "null"]}),
 * {@code enum}, {@code properties}/{@code required} e
 * {@code items}. Trazer uma biblioteca de validação completa só para
 * isso seria dependência nova sem ganho: o que o teste de contrato
 * precisa pegar é campo renomeado/removido, campo novo não
 * documentado e tipo trocado — e isso está aqui.
 *
 * <p>Duas decisões deliberadas, para o teste não reprovar o que é
 * comportamento real e conhecido da API:
 *
 * <ul>
 *   <li><b>{@code null} é aceito em propriedade não obrigatória.</b>
 *   O springdoc não marca os campos anuláveis dos DTOs (ex.:
 *   {@code description} da conta, {@code details} do erro), então o
 *   schema diz {@code string} mas a resposta real traz
 *   {@code null}. Quem consome já convive com isso; o contrato
 *   protege contra mudança de forma, não finge que o schema é mais
 *   preciso do que é.</li>
 *   <li><b>Campo presente na resposta e ausente no schema é
 *   erro</b> — é assim que campo renomeado ou novo não documentado
 *   aparece. Já campo do schema ausente na resposta só é erro se
 *   for obrigatório: campos anuláveis são omitidos quando nulos
 *   (ex.: {@code details} do erro), e a remoção de um campo do DTO
 *   é pega pelo snapshot, que muda junto.</li>
 * </ul>
 */
final class OpenApiSchemaValidator {

    private OpenApiSchemaValidator() {
        // Classe utilitária: só métodos estáticos, nunca instanciada.
    }

    /**
     * Valida {@code value} contra {@code schema} (nó do documento
     * OpenAPI {@code root}, usado para resolver {@code $ref}).
     *
     * @return lista de problemas encontrados, vazia se estiver tudo
     *         conforme; cada item traz o caminho do campo
     *         (ex.: {@code $.content[0].amount})
     */
    static List<String> validate(JsonNode value, JsonNode schema, JsonNode root) {
        List<String> errors = new ArrayList<>();
        validate(value, schema, root, "$", errors);
        return errors;
    }

    private static void validate(JsonNode value, JsonNode schema, JsonNode root,
                                 String path, List<String> errors) {
        // $ref aponta para um schema nomeado em components/schemas.
        if (schema.has("$ref")) {
            String ref = schema.get("$ref").asText();
            String name = ref.substring(ref.lastIndexOf('/') + 1);
            JsonNode resolved = root.path("components").path("schemas").path(name);
            if (resolved.isMissingNode()) {
                errors.add(path + ": $ref não resolvido: " + ref);
                return;
            }
            validate(value, resolved, root, path, errors);
            return;
        }

        if (value == null || value.isNull()) {
            // null em campo opcional é aceito (ver javadoc da classe);
            // campo obrigatório null já foi apontado por quem chamou.
            return;
        }

        if (schema.has("enum")) {
            boolean found = false;
            for (JsonNode allowed : schema.get("enum")) {
                if (allowed.equals(value)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                errors.add(path + ": valor " + value + " fora do enum " + schema.get("enum"));
            }
        }

        String type = declaredType(schema);
        if (type == null) {
            return;
        }
        switch (type) {
            case "object" -> validateObject(value, schema, root, path, errors);
            case "array" -> validateArray(value, schema, root, path, errors);
            case "string" -> {
                if (!value.isTextual()) {
                    errors.add(path + ": esperado string, veio " + kindOf(value));
                }
            }
            case "integer" -> {
                if (!value.isIntegralNumber()) {
                    errors.add(path + ": esperado integer, veio " + kindOf(value));
                }
            }
            case "number" -> {
                if (!value.isNumber()) {
                    errors.add(path + ": esperado number, veio " + kindOf(value));
                }
            }
            case "boolean" -> {
                if (!value.isBoolean()) {
                    errors.add(path + ": esperado boolean, veio " + kindOf(value));
                }
            }
            default -> errors.add(path + ": tipo de schema não suportado pelo validador: " + type);
        }
    }

    private static void validateObject(JsonNode value, JsonNode schema, JsonNode root,
                                       String path, List<String> errors) {
        if (!value.isObject()) {
            errors.add(path + ": esperado object, veio " + kindOf(value));
            return;
        }
        JsonNode properties = schema.path("properties");
        Set<String> required = new HashSet<>();
        schema.path("required").forEach(node -> required.add(node.asText()));

        // Campo na resposta que o schema não conhece: ou o DTO ganhou
        // campo sem atualizar o snapshot, ou o nome mudou.
        value.fieldNames().forEachRemaining(field -> {
            if (!properties.has(field)) {
                errors.add(path + "." + field + ": campo presente na resposta, "
                        + "mas não documentado no schema");
            }
        });

        properties.fieldNames().forEachRemaining(field -> {
            JsonNode fieldValue = value.get(field);
            if (fieldValue == null) {
                // Ausente só é problema se for obrigatório: campo
                // anulável some da resposta quando está nulo.
                if (required.contains(field)) {
                    errors.add(path + "." + field + ": campo obrigatório "
                            + "ausente na resposta");
                }
                return;
            }
            if (fieldValue.isNull() && required.contains(field)) {
                errors.add(path + "." + field + ": campo obrigatório veio null");
                return;
            }
            validate(fieldValue, properties.get(field), root, path + "." + field, errors);
        });
    }

    private static void validateArray(JsonNode value, JsonNode schema, JsonNode root,
                                      String path, List<String> errors) {
        if (!value.isArray()) {
            errors.add(path + ": esperado array, veio " + kindOf(value));
            return;
        }
        JsonNode items = schema.path("items");
        if (items.isMissingNode()) {
            return;
        }
        for (int i = 0; i < value.size(); i++) {
            validate(value.get(i), items, root, path + "[" + i + "]", errors);
        }
    }

    /** Tipo declarado, ignorando o {@code "null"} da forma de lista do 3.1. */
    private static String declaredType(JsonNode schema) {
        JsonNode type = schema.get("type");
        if (type == null) {
            return null;
        }
        if (type.isTextual()) {
            return type.asText();
        }
        for (JsonNode candidate : type) {
            if (!"null".equals(candidate.asText())) {
                return candidate.asText();
            }
        }
        return null;
    }

    private static String kindOf(JsonNode value) {
        return value.getNodeType().name().toLowerCase();
    }
}
