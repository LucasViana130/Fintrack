package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.dto.request.RegisterRequest;
import com.projeto.fintrack.dto.response.LoginResponse;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.mapper.UserMapper;
import com.projeto.fintrack.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final RefreshTokenService refreshTokenService;
    private final AuthenticationManager authenticationManager;
    private final UserMapper userMapper;

    /**
     * Sessão recém-aberta ou renovada: o corpo da resposta (acesso +
     * usuário) e o refresh token em claro, que o controller coloca no
     * cookie httpOnly. O refresh nunca entra no corpo — se entrasse, o
     * JavaScript voltaria a enxergá-lo e o cookie perderia o sentido.
     */
    public record Session(LoginResponse response, String refreshToken) {
    }

    @Transactional
    public UserResponse register(RegisterRequest request) {
        // Normaliza antes de gravar e de conferir duplicidade: sem
        // isso, a mesma pessoa criava duas contas só mudando a caixa
        // do e-mail, e convidar por e-mail ficava ambíguo.
        String email = normalizeEmail(request.email());
        if (userRepository.existsByEmailIgnoreCase(email)) {
            throw new BusinessException("E-mail já cadastrado.");
        }

        User user = User.builder()
                .name(request.name())
                .email(email)
                .password(passwordEncoder.encode(request.password()))
                .build();

        return userMapper.toResponse(userRepository.save(user));
    }

    public Session login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(email, request.password())
        );

        User user = userRepository.findByEmailIgnoreCase(email)
                .orElseThrow(() -> new BusinessException("Usuário não encontrado."));

        String token = jwtService.generateToken(user);
        // Cada login abre uma família de refresh tokens nova: sair de
        // um aparelho não derruba a sessão dos outros.
        String refreshToken = refreshTokenService.issueForLogin(user);
        return new Session(new LoginResponse(token, userMapper.toResponse(user)), refreshToken);
    }

    /**
     * Renova a sessão a partir do refresh token, com rotação: o token
     * apresentado é revogado e um novo é emitido na mesma família.
     * Reuso de token revogado derruba a família inteira (ver
     * RefreshTokenService).
     *
     * <p>Sem {@code @Transactional} aqui de propósito: quem manda na
     * transação é o {@code rotate}, que revoga a família e lança a
     * exceção do 401 sem rollback. Se este método abrisse a transação,
     * a exceção desfaria a revogação.
     */
    public Session refresh(String refreshToken) {
        // Sem cookie não há o que rotacionar. A resposta é o mesmo 401
        // genérico de token inválido: quem chama não precisa saber se
        // faltou cookie ou se o token não valia.
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new InvalidRefreshTokenException();
        }
        RefreshTokenService.RotatedToken rotated =
                refreshTokenService.rotate(refreshToken);
        String token = jwtService.generateToken(rotated.user());
        return new Session(
                new LoginResponse(token, userMapper.toResponse(rotated.user())),
                rotated.refreshToken());
    }

    /**
     * Encerra a sessão revogando a família do refresh token. É
     * idempotente: token desconhecido — ou cookie ausente — também
     * responde sucesso, para não vazar se ele existia.
     */
    /** Forma canônica do e-mail: sem espaços nas pontas, minúsculas. */
    static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    public void logout(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            refreshTokenService.revokeFamilyOf(refreshToken);
        }
    }
}

