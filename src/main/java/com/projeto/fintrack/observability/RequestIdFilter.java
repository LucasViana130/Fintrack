package com.projeto.fintrack.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Dá um identificador único a cada requisição (o "ID de correlação")
 * para amarrar tudo que ela gerou: os logs da requisição, o cabeçalho
 * da resposta e o corpo de erro, quando houver. Se algo der errado,
 * a pessoa informa esse ID e dá para achar a requisição exata no log,
 * sem precisar adivinhar horário nem reproduzir o problema.
 *
 * <p>Como funciona:
 * <ul>
 *   <li>Se quem chamou já mandou um {@code X-Request-Id} válido, ele é
 *       reaproveitado — é assim que um cliente (ou um proxy) consegue
 *       correlacionar o log dele com o nosso.</li>
 *   <li>Se não veio, ou veio fora do formato seguro, geramos um UUID.
 *       A validação existe porque o valor vai parar no log: aceitar
 *       texto livre permitiria injetar linhas falsas no log
 *       (log injection) e poluir a busca.</li>
 *   <li>O ID fica no MDC durante toda a requisição, então qualquer log
 *       emitido no caminho sai com ele — no padrão de console local e
 *       como campo do JSON estruturado em produção.</li>
 *   <li>Ao final, uma linha INFO resume a requisição: método, caminho,
 *       status e duração. Sem query string, sem corpo e sem
 *       cabeçalhos: log não é lugar de dado do usuário nem de token.</li>
 * </ul>
 *
 * <p>A ordem é a mais alta possível de propósito: o filtro precisa
 * rodar antes da cadeia de segurança do Spring (registrada na ordem
 * -100), para que até um 401/403 gerado pela segurança já saia com o
 * ID no log, no cabeçalho e no corpo de erro.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    /** Cabeçalho HTTP que carrega o ID de correlação, nos dois sentidos. */
    public static final String HEADER = "X-Request-Id";

    /** Chave do ID no MDC; é esse nome que aparece no log. */
    public static final String MDC_KEY = "requestId";

    // Formato seguro para um ID vindo de fora: letras, dígitos e hífen,
    // até 64 caracteres. Cobre UUID (36) e os IDs que proxies e clientes
    // costumam gerar, e barra espaços, quebras de linha e qualquer
    // caractere que pudesse bagunçar o log.
    private static final Pattern VALID_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        String requestId = resolveRequestId(request.getHeader(HEADER));
        MDC.put(MDC_KEY, requestId);
        // O cabeçalho vai na resposta antes de seguir a cadeia: assim ele
        // está presente mesmo quando quem responde é a segurança (401/403)
        // ou um erro inesperado no meio do caminho.
        response.setHeader(HEADER, requestId);

        long startNanos = System.nanoTime();
        try {
            filterChain.doFilter(request, response);
        } finally {
            long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
            // Só o caminho, sem a query string: parâmetros podem conter
            // dado pessoal (um e-mail numa busca, por exemplo) e não
            // ajudam a depurar. Corpo e cabeçalhos, idem — nunca.
            log.info("{} {} -> {} ({} ms)",
                    request.getMethod(), maskSensitivePath(request.getRequestURI()),
                    response.getStatus(), durationMs);
            // Limpar sempre: a thread volta para o pool e será reusada
            // por outra requisição, que não pode herdar este ID.
            MDC.remove(MDC_KEY);
        }
    }

    /**
     * Caminho seguro para log: o token do convite de compartilhamento
     * viaja no caminho ({@code /api/share-invites/{token}}), e log com
     * token é convite esperando para vazar — vale por 7 dias. O
     * segmento do token vira {@code ***}; a lista de pendentes, que
     * não carrega segredo, fica como está. Quem mais loga caminho
     * (o tratamento de erros) usa esta mesma máscara.
     */
    public static String maskSensitivePath(String uri) {
        String prefix = "/api/share-invites/";
        if (uri == null || !uri.startsWith(prefix)) {
            return uri;
        }
        String rest = uri.substring(prefix.length());
        if (rest.isEmpty() || rest.startsWith("pending")) {
            return uri;
        }
        int slash = rest.indexOf('/');
        return slash < 0
                ? prefix + "***"
                : prefix + "***" + rest.substring(slash);
    }

    private String resolveRequestId(String incoming) {
        if (incoming != null && VALID_ID.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString();
    }
}
