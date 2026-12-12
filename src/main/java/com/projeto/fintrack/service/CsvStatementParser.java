package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.enums.TransactionType;
import com.projeto.fintrack.domain.exception.BusinessException;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Leitor de extrato em CSV, escrito à mão para não trazer dependência
 * nova só para isto.
 *
 * <p>Extrato de banco brasileiro é um formato "quase padrão": às vezes
 * separador é ponto e vírgula, às vezes vírgula; valor vem como
 * 1.234,56 ou 1234.56; data em dd/MM/yyyy ou yyyy-MM-dd; arquivo em
 * UTF-8 ou ISO-8859-1. O parser aceita essas variações e, quando uma
 * linha não dá para entender, marca só ela com erro em vez de
 * rejeitar o arquivo inteiro.
 */
@Component
public class CsvStatementParser {

    /** Teto de linhas de dados por importação (sem contar o cabeçalho). */
    public static final int MAX_ROWS = 1000;

    // Nomes de coluna aceitos, já normalizados (sem acento, minúsculo).
    private static final Set<String> DATE_COLUMNS = Set.of("data", "date", "dt");
    private static final Set<String> DESCRIPTION_COLUMNS = Set.of(
            "descricao", "description", "historico", "lancamento", "memo");
    private static final Set<String> AMOUNT_COLUMNS = Set.of(
            "valor", "amount", "value", "quantia");

    // STRICT para 31/02 ser erro, e não virar 28/02 silenciosamente.
    // O ano usa "uuuu" porque "yyyy" com STRICT exige era e quebra.
    private static final List<DateTimeFormatter> DATE_FORMATS = List.of(
            DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("d-M-uuuu").withResolverStyle(ResolverStyle.STRICT),
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT));

    /**
     * Uma linha do arquivo já interpretada. Quando {@code error} não é
     * nulo, a linha é inválida e os demais campos podem estar nulos
     * (o que deu para ler continua preenchido, para a tela mostrar).
     */
    public record ParsedRow(
            int line,
            LocalDate date,
            String description,
            BigDecimal amount,
            TransactionType type,
            String error
    ) {
        public boolean isValid() {
            return error == null;
        }
    }

    /** Um registro bruto do CSV: campos crus e a linha onde ele começa. */
    private record RawRecord(int line, List<String> fields) {}

    /**
     * Interpreta o arquivo inteiro.
     *
     * @param content bytes do arquivo enviado
     * @param today   data de hoje no fuso da aplicação, para barrar
     *                lançamento futuro (transação comum não aceita)
     * @throws BusinessException se o cabeçalho não for reconhecível ou
     *                           o arquivo passar do limite de linhas
     */
    public List<ParsedRow> parse(byte[] content, LocalDate today) {
        String text = decode(content);
        List<RawRecord> records = splitRecords(text).stream()
                .filter(record -> record.fields().stream().anyMatch(field -> !field.isBlank()))
                .toList();

        if (records.isEmpty()) {
            throw new BusinessException(
                    "O arquivo está vazio. Envie um CSV com cabeçalho e as linhas do extrato.");
        }

        int[] columns = mapHeader(records.get(0).fields());
        List<RawRecord> dataRecords = records.subList(1, records.size());
        if (dataRecords.size() > MAX_ROWS) {
            throw new BusinessException(
                    "O arquivo tem " + dataRecords.size() + " linhas e o limite é " + MAX_ROWS
                            + " por importação. Divida o extrato em arquivos menores.");
        }

        List<ParsedRow> rows = new ArrayList<>(dataRecords.size());
        for (RawRecord record : dataRecords) {
            rows.add(parseRow(record, columns, today));
        }
        return rows;
    }

    // UTF-8 é o esperado, mas extrato de banco brasileiro ainda sai
    // muito em ISO-8859-1. Tenta UTF-8 de forma estrita; se algum
    // byte não fechar, relê como ISO-8859-1 (que aceita qualquer
    // byte, por isso só entra como reserva).
    private String decode(byte[] content) {
        int offset = hasUtf8Bom(content) ? 3 : 0;
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            return decoder.decode(ByteBuffer.wrap(content, offset, content.length - offset)).toString();
        } catch (CharacterCodingException e) {
            return new String(content, offset, content.length - offset, StandardCharsets.ISO_8859_1);
        }
    }

    private boolean hasUtf8Bom(byte[] content) {
        return content.length >= 3
                && content[0] == (byte) 0xEF
                && content[1] == (byte) 0xBB
                && content[2] == (byte) 0xBF;
    }

    /**
     * Quebra o texto em registros respeitando aspas: campo entre aspas
     * pode conter o delimitador, aspas escapadas ("") e até quebra de
     * linha. O delimitador é detectado na primeira linha contando ';'
     * e ',' fora de aspas — quem aparecer mais, vence.
     */
    private List<RawRecord> splitRecords(String text) {
        char delimiter = detectDelimiter(text);
        List<RawRecord> records = new ArrayList<>();
        List<String> fields = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        int line = 1;
        int recordStartLine = 1;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    field.append(c);
                }
            } else if (c == '"' && field.toString().isBlank()) {
                // Aspa abrindo campo: descarta espaços antes dela.
                field.setLength(0);
                inQuotes = true;
            } else if (c == delimiter) {
                fields.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                fields.add(field.toString());
                field.setLength(0);
                records.add(new RawRecord(recordStartLine, fields));
                fields = new ArrayList<>();
                line++;
                recordStartLine = line;
            } else {
                field.append(c);
            }
        }
        // Última linha sem quebra no fim também é um registro.
        if (!fields.isEmpty() || field.length() > 0) {
            fields.add(field.toString());
            records.add(new RawRecord(recordStartLine, fields));
        }
        return records;
    }

    private char detectDelimiter(String text) {
        int semicolons = 0;
        int commas = 0;
        boolean inQuotes = false;
        for (int i = 0; i < text.length() && text.charAt(i) != '\n'; i++) {
            char c = text.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (!inQuotes && c == ';') {
                semicolons++;
            } else if (!inQuotes && c == ',') {
                commas++;
            }
        }
        return semicolons >= commas ? ';' : ',';
    }

    /**
     * Acha em qual posição estão data, descrição e valor pelo nome da
     * coluna. Colunas extras do banco (saldo, documento etc.) são
     * simplesmente ignoradas.
     */
    private int[] mapHeader(List<String> header) {
        int date = -1;
        int description = -1;
        int amount = -1;
        for (int i = 0; i < header.size(); i++) {
            String name = normalizeColumnName(header.get(i));
            if (date < 0 && DATE_COLUMNS.contains(name)) {
                date = i;
            } else if (description < 0 && DESCRIPTION_COLUMNS.contains(name)) {
                description = i;
            } else if (amount < 0 && AMOUNT_COLUMNS.contains(name)) {
                amount = i;
            }
        }
        if (date < 0 || description < 0 || amount < 0) {
            throw new BusinessException(
                    "Não reconheci as colunas do arquivo. O CSV precisa ter cabeçalho com "
                            + "data, descrição e valor (ex.: \"data;descricao;valor\"), "
                            + "separados por ponto e vírgula ou vírgula.");
        }
        return new int[]{date, description, amount};
    }

    // "Descrição", "DESCRICAO" e "descricao" são a mesma coluna.
    // Parênteses são removidos para "Valor (R$)" virar "valor".
    private String normalizeColumnName(String raw) {
        String withoutAccents = Normalizer.normalize(raw, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return withoutAccents.toLowerCase()
                .replaceAll("\\(.*?\\)", "")
                .trim();
    }

    private ParsedRow parseRow(RawRecord record, int[] columns, LocalDate today) {
        List<String> fields = record.fields();
        int needed = Math.max(columns[0], Math.max(columns[1], columns[2])) + 1;
        if (fields.size() < needed) {
            return new ParsedRow(record.line(), null, null, null, null,
                    "Linha incompleta: faltam colunas.");
        }

        String description = fields.get(columns[1]).trim();
        if (description.length() > 255) {
            description = description.substring(0, 255).trim();
        }

        LocalDate date;
        try {
            date = parseDate(fields.get(columns[0]).trim());
        } catch (DateTimeParseException e) {
            return new ParsedRow(record.line(), null, description, null, null,
                    "Data inválida: \"" + fields.get(columns[0]).trim()
                            + "\". Use dd/MM/yyyy ou yyyy-MM-dd.");
        }
        if (date.isAfter(today)) {
            return new ParsedRow(record.line(), date, description, null, null,
                    "Data futura: lançamento ainda não aconteceu.");
        }

        BigDecimal signedAmount;
        try {
            signedAmount = parseAmount(fields.get(columns[2]));
        } catch (NumberFormatException e) {
            return new ParsedRow(record.line(), date, description, null, null,
                    "Valor inválido: \"" + fields.get(columns[2]).trim() + "\".");
        }
        if (signedAmount.signum() == 0) {
            return new ParsedRow(record.line(), date, description, null, null,
                    "Valor zero não vira lançamento.");
        }

        // O sinal é quem diz se é receita ou despesa, como no extrato.
        TransactionType type = signedAmount.signum() < 0
                ? TransactionType.EXPENSE
                : TransactionType.INCOME;
        return new ParsedRow(record.line(), date, description,
                signedAmount.abs(), type, null);
    }

    private LocalDate parseDate(String raw) {
        for (DateTimeFormatter format : DATE_FORMATS) {
            try {
                return LocalDate.parse(raw, format);
            } catch (DateTimeParseException ignored) {
                // Tenta o próximo formato conhecido.
            }
        }
        throw new DateTimeParseException("Data não reconhecida", raw, 0);
    }

    /**
     * Lê valor em pt-BR ou inglês: 1.234,56 / -50,00 / R$ 50,00 /
     * 1234.56 / -50.00, e também (50,00) como negativo, que alguns
     * bancos usam. Quando há ponto e vírgula, o último separador é o
     * decimal; só com ponto, "1.234" é milhar e "50.00" é decimal.
     */
    private BigDecimal parseAmount(String raw) {
        String value = raw.replace("\u00A0", " ").trim()
                .replace("R$", "")
                .replace(" ", "");
        boolean negative = false;
        if (value.startsWith("(") && value.endsWith(")")) {
            negative = true;
            value = value.substring(1, value.length() - 1);
        }
        if (value.startsWith("-")) {
            negative = true;
            value = value.substring(1);
        } else if (value.startsWith("+")) {
            value = value.substring(1);
        }
        if (!value.matches("[0-9.,]+")) {
            throw new NumberFormatException("Valor não numérico: " + raw);
        }

        boolean hasComma = value.contains(",");
        boolean hasDot = value.contains(".");
        String normalized;
        if (hasComma && hasDot) {
            normalized = value.lastIndexOf(',') > value.lastIndexOf('.')
                    ? value.replace(".", "").replace(",", ".")
                    : value.replace(",", "");
        } else if (hasComma) {
            normalized = value.replace(",", ".");
        } else if (hasDot && value.matches("\\d{1,3}(\\.\\d{3})+")) {
            // 1.234 ou 1.234.567: ponto de milhar, sem centavos.
            normalized = value.replace(".", "");
        } else {
            normalized = value;
        }

        BigDecimal amount = new BigDecimal(normalized);
        if (amount.scale() > 2) {
            throw new NumberFormatException("Valor com mais de 2 casas decimais: " + raw);
        }
        amount = amount.setScale(2);
        return negative ? amount.negate() : amount;
    }
}
