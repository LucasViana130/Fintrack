package com.projeto.fintrack.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projeto.fintrack.handler.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.lang.NonNull;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Limita quantas tentativas de login, cadastro, renovação de sessão,
 * recuperação de senha e convite de compartilhamento um mesmo IP pode
 * fazer numa janela de tempo, para dificultar força bruta de senha e
 * criação em massa de contas.
 *
 * <p>Como funciona: janela deslizante em memória. Para cada combinação
 * IP + endpoint guardamos os instantes das tentativas recentes; ao
 * chegar uma nova, descartamos as que saíram da janela e, se ainda
 * houver tentativas demais, respondemos 429 sem nem chamar o
 * controller — a senha nem é conferida, então o BCrypt também não
 * vira vetor de sobrecarga.
 *
 * <p>Decisões que valem registro:
 * <ul>
 *   <li><b>Toda tentativa conta</b>, sucesso ou falha. Contar só falha
 *       exigiria inspecionar o resultado depois da cadeia e abriria
 *       brecha para variar o ataque; e quem usa normalmente faz poucas
 *       tentativas, então o limite não atrapalha o uso legítimo.</li>
 *   <li><b>Login e cadastro têm contadores separados</b>: estourar um
 *       não bloqueia o outro.</li>
 *   <li><b>Em memória, sem biblioteca nova.</b> É suficiente para uma
 *       instância só (o deploy atual). Se um dia houver várias
 *       instâncias, cada uma contará separadamente e o limite efetivo
 *       multiplica — aí o certo é mover a contagem para um armazenamento
 *       compartilhado (Redis, por exemplo).</li>
 *   <li><b>IP atrás de proxy:</b> em produção a API roda atrás do proxy
 *       do Render, então o endereço da conexão é sempre o do proxy e o
 *       IP real de quem chamou vem no primeiro endereço do cabeçalho
 *       {@code X-Forwarded-For}. Usamos esse quando presente e com
 *       formato de IP válido; senão, o endereço da conexão. Limitação
 *       conhecida: se a API for acessada direto, sem proxy, quem chama
 *       pode forjar esse cabeçalho e trocar de "IP" a cada tentativa.
 *       Atrás do Render o cabeçalho é montado pelo proxy, que é o
 *       comportamento esperado neste deploy.</li>
 *   <li><b>Memória limitada:</b> cada chave guarda no máximo o número
 *       de tentativas do limite, entradas expiradas são limpas ao
 *       acessar a chave e, se o mapa passar do teto de chaves, fazemos
 *       uma varredura removendo tudo que já expirou. Um ataque com IPs
 *       forjados em massa ainda pode encher o mapa dentro da janela —
 *       o teto + a varredura mantêm isso sob controle para o porte
 *       atual, e o log de bloqueio ajuda a enxergar o abuso.</li>
 * </ul>
 *
 * <p>A ordem fica logo depois do filtro de ID de correlação e antes da
 * cadeia de segurança: assim o 429 já sai com {@code X-Request-Id} e o
 * corpo de erro traz o {@code requestId}, como qualquer outro erro.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    static final String LOGIN_PATH = "/api/auth/login";
    static final String REGISTER_PATH = "/api/auth/register";
    static final String REFRESH_PATH = "/api/auth/refresh";
    static final String FORGOT_PASSWORD_PATH = "/api/auth/forgot-password";
    static final String RESET_PASSWORD_PATH = "/api/auth/reset-password";
    // Prévia e aceite do convite carregam o token no caminho, então o
    // contador usa este balde fixo em vez da URI: com a URI, cada
    // token testado ganharia um contador novo e o limite não valeria.
    static final String SHARE_INVITE_PREFIX = "/api/share-invites/";
    static final String SHARE_INVITE_PREVIEW_BUCKET = "share-invite-preview";
    static final String SHARE_INVITE_ACCEPT_BUCKET = "share-invite-accept";

    // Teto de chaves (IP + endpoint) guardadas. Acima disso, varremos o
    // mapa removendo o que já expirou. 10 mil chaves com poucas dezenas
    // de instantes cada é memória pequena; o teto existe para um abuso
    // com IPs forjados não crescer o mapa sem fim.
    private static final int MAX_KEYS = 10_000;

    // Formato básico de IPv4. Não tentamos validar faixas reservadas:
    // a pergunta aqui é só "isto parece um IP para usar como chave?".
    private static final Pattern IPV4 =
            Pattern.compile("(\\d{1,3}\\.){3}\\d{1,3}");

    // Formato básico de IPv6: grupos hexadecimais separados por ":",
    // com "::" permitido. Validação propositalmente simples — quem
    // monta o cabeçalho é o proxy; aqui só barramos texto livre que
    // viraria chave gigante ou lixo no log.
    private static final Pattern IPV6 =
            Pattern.compile("[0-9A-Fa-f:]{2,45}");

    private final Clock clock;
    private final ObjectMapper objectMapper;
    private final int loginMaxAttempts;
    private final int registerMaxAttempts;
    private final int refreshMaxAttempts;
    private final int forgotPasswordMaxAttempts;
    private final int resetPasswordMaxAttempts;
    private final int shareInvitePreviewMaxAttempts;
    private final int shareInviteAcceptMaxAttempts;
    private final Duration window;

    // Chave "endpoint|ip" -> instantes das tentativas dentro da janela,
    // do mais antigo para o mais novo.
    private final Map<String, Deque<Instant>> attempts = new ConcurrentHashMap<>();

    public AuthRateLimitFilter(
            Clock clock,
            ObjectMapper objectMapper,
            @Value("${application.security.rate-limit.login-max-attempts:40}")
            int loginMaxAttempts,
            @Value("${application.security.rate-limit.register-max-attempts:30}")
            int registerMaxAttempts,
            @Value("${application.security.rate-limit.refresh-max-attempts:60}")
            int refreshMaxAttempts,
            @Value("${application.security.rate-limit.forgot-password-max-attempts:5}")
            int forgotPasswordMaxAttempts,
            @Value("${application.security.rate-limit.reset-password-max-attempts:10}")
            int resetPasswordMaxAttempts,
            @Value("${application.security.rate-limit.share-invite-preview-max-attempts:20}")
            int shareInvitePreviewMaxAttempts,
            @Value("${application.security.rate-limit.share-invite-accept-max-attempts:10}")
            int shareInviteAcceptMaxAttempts,
            @Value("${application.security.rate-limit.window-minutes:5}")
            long windowMinutes
    ) {
        this.clock = clock;
        this.objectMapper = objectMapper;
        this.loginMaxAttempts = loginMaxAttempts;
        this.registerMaxAttempts = registerMaxAttempts;
        this.refreshMaxAttempts = refreshMaxAttempts;
        this.forgotPasswordMaxAttempts = forgotPasswordMaxAttempts;
        this.resetPasswordMaxAttempts = resetPasswordMaxAttempts;
        this.shareInvitePreviewMaxAttempts = shareInvitePreviewMaxAttempts;
        this.shareInviteAcceptMaxAttempts = shareInviteAcceptMaxAttempts;
        this.window = Duration.ofMinutes(windowMinutes);
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain
    ) throws ServletException, IOException {

        Bucket bucket = bucketFor(request);
        if (bucket == null) {
            // Fora de login/cadastro este filtro não existe: o restante
            // da API já exige token e não é alvo de força bruta.
            filterChain.doFilter(request, response);
            return;
        }

        String ip = clientIp(request);
        String key = bucket.name() + "|" + ip;
        Instant now = clock.instant();

        long retryAfterSeconds = tryAcquire(key, bucket.limit(), now);
        if (retryAfterSeconds > 0) {
            // Sem corpo nem cabeçalho no log: só quem (IP) e onde
            // (endpoint), que é o que interessa para enxergar abuso.
            // O balde, não a URI: a URI do convite carrega o token, e
            // token não vai para log nem quando o limite dispara.
            log.warn("Rate limit acionado: {} {} a partir de {}",
                    request.getMethod(), bucket.name(), ip);
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfterSeconds));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            objectMapper.writeValue(response.getWriter(), new ErrorResponse(
                    429, "Too Many Requests",
                    "Muitas tentativas. Aguarde alguns minutos e tente novamente."));
            return;
        }

        filterChain.doFilter(request, response);
    }

    /**
     * Registra a tentativa se houver vaga na janela.
     *
     * @return 0 se a tentativa foi aceita; senão, quantos segundos
     *         faltam para a tentativa mais antiga sair da janela
     *         (o valor do cabeçalho {@code Retry-After}).
     */
    private long tryAcquire(String key, int limit, Instant now) {
        if (attempts.size() > MAX_KEYS) {
            purgeExpired(now);
        }

        Deque<Instant> deque = attempts.computeIfAbsent(key, k -> new ArrayDeque<>());
        // A deque é o ponto de sincronização da chave: conferir o
        // tamanho e registrar precisam ser um passo só, senão duas
        // tentativas simultâneas do mesmo IP passam juntas do limite.
        synchronized (deque) {
            Instant cutoff = now.minus(window);
            while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
                deque.pollFirst();
            }

            if (deque.size() >= limit) {
                Instant oldest = deque.peekFirst();
                long seconds = Duration.between(now, oldest.plus(window)).getSeconds();
                // Arredonda para cima: dizer "tente em 0s" com a janela
                // ainda fechada só gera outra tentativa bloqueada.
                return Math.max(1, seconds + 1);
            }

            deque.addLast(now);
            return 0;
        }
    }

    // Varredura de manutenção: remove chaves cujas tentativas já saíram
    // todas da janela. Roda só quando o mapa passa do teto, então o
    // custo não aparece no caminho normal.
    private void purgeExpired(Instant now) {
        Instant cutoff = now.minus(window);
        attempts.entrySet().removeIf(entry -> {
            Deque<Instant> deque = entry.getValue();
            synchronized (deque) {
                while (!deque.isEmpty() && !deque.peekFirst().isAfter(cutoff)) {
                    deque.pollFirst();
                }
                return deque.isEmpty();
            }
        });
    }

    /** Balde de contagem: nome estável (sem token) e limite dele. */
    private record Bucket(String name, int limit) {}

    // Só as rotas públicas que aceitam um segredo ou disparam e-mail
    // são limitadas. O refresh entra com limite generoso: ele é
    // chamado automaticamente pelo frontend a cada expiração do
    // acesso (15 minutos) e em rajadas quando várias requisições
    // falham juntas — mas continua sendo um endpoint público que
    // aceita um segredo, então um teto por IP dificulta testar
    // refresh tokens roubados em massa.
    //
    // A recuperação de senha entra com limites apertados: pedir o
    // link dispara um e-mail (uso legítimo é raro — ninguém esquece a
    // senha cinco vezes em cinco minutos) e a redefinição aceita um
    // segredo, então o teto dificulta testar tokens em massa. Há
    // ainda um limite de e-mails por conta no PasswordResetService,
    // para quem troca de IP para encher a caixa de entrada alheia.
    //
    // O convite de compartilhamento idem: a prévia é pública e o
    // aceite recebe o token do link. A lista de pendentes e o aceite
    // dentro do app exigem sessão e ficam fora, como o resto da API
    // autenticada. Qualquer outra rota/método devolve null e passa
    // direto.
    private Bucket bucketFor(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if ("POST".equalsIgnoreCase(request.getMethod())) {
            Bucket auth = switch (uri) {
                case LOGIN_PATH -> new Bucket(LOGIN_PATH, loginMaxAttempts);
                case REGISTER_PATH -> new Bucket(REGISTER_PATH, registerMaxAttempts);
                case REFRESH_PATH -> new Bucket(REFRESH_PATH, refreshMaxAttempts);
                case FORGOT_PASSWORD_PATH ->
                        new Bucket(FORGOT_PASSWORD_PATH, forgotPasswordMaxAttempts);
                case RESET_PASSWORD_PATH ->
                        new Bucket(RESET_PASSWORD_PATH, resetPasswordMaxAttempts);
                default -> null;
            };
            if (auth != null) {
                return auth;
            }
            if (isShareInviteAccept(uri)) {
                return new Bucket(SHARE_INVITE_ACCEPT_BUCKET, shareInviteAcceptMaxAttempts);
            }
            return null;
        }
        if ("GET".equalsIgnoreCase(request.getMethod()) && isShareInvitePreview(uri)) {
            return new Bucket(SHARE_INVITE_PREVIEW_BUCKET, shareInvitePreviewMaxAttempts);
        }
        return null;
    }

    // GET /api/share-invites/{token}: um segmento só depois do
    // prefixo, e nunca o "pending" da lista autenticada.
    private boolean isShareInvitePreview(String uri) {
        if (!uri.startsWith(SHARE_INVITE_PREFIX)) {
            return false;
        }
        String rest = uri.substring(SHARE_INVITE_PREFIX.length());
        return !rest.isEmpty() && !rest.contains("/") && !"pending".equals(rest);
    }

    // POST /api/share-invites/{token}/accept, sem pegar o aceite da
    // lista de pendentes (/pending/{id}/accept, autenticado).
    private boolean isShareInviteAccept(String uri) {
        if (!uri.startsWith(SHARE_INVITE_PREFIX) || !uri.endsWith("/accept")) {
            return false;
        }
        String token = uri.substring(
                SHARE_INVITE_PREFIX.length(), uri.length() - "/accept".length());
        return !token.isEmpty() && !token.contains("/");
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // O primeiro endereço é o cliente original; os seguintes
            // são os proxies do caminho.
            String first = forwarded.split(",")[0].trim();
            if (isValidIp(first)) {
                return first;
            }
        }
        return request.getRemoteAddr();
    }

    private boolean isValidIp(String value) {
        if (IPV4.matcher(value).matches()) {
            // Cada octeto precisa caber em 0-255; "999.1.1.1" tem o
            // formato, mas não é um IP.
            for (String octet : value.split("\\.")) {
                if (Integer.parseInt(octet) > 255) {
                    return false;
                }
            }
            return true;
        }
        return value.contains(":") && IPV6.matcher(value).matches();
    }
}
