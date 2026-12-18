package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.InvalidRefreshTokenException;
import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.dto.request.RegisterRequest;
import com.projeto.fintrack.dto.response.LoginResponse;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.mapper.UserMapper;
import com.projeto.fintrack.repository.UserRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Testes unitários do {@link AuthService} (cadastro e login).
 *
 * <p>O ponto mais sensível aqui é a senha: ela nunca pode ser salva em
 * texto puro nem aparecer em resposta. O teste captura o usuário que
 * vai para o {@code save} e confere que o valor gravado é exatamente o
 * que o {@link PasswordEncoder} devolveu.
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private JwtService jwtService;
    @Mock
    private RefreshTokenService refreshTokenService;
    @Mock
    private AuthenticationManager authenticationManager;
    @Mock
    private UserMapper userMapper;

    @InjectMocks
    private AuthService service;

    // ---------- register ----------

    @Test
    @DisplayName("cadastra salvando a senha codificada, nunca em texto puro")
    void register_newEmail_savesEncodedPassword() {
        RegisterRequest request =
                new RegisterRequest("Lucas", "lucas@teste.example.com", "minha-senha-123");
        User saved = TestFixtures.user(1L);
        UserResponse expected = new UserResponse(1L, "Lucas", "lucas@teste.example.com", null);
        given(userRepository.existsByEmailIgnoreCase("lucas@teste.example.com")).willReturn(false);
        given(passwordEncoder.encode("minha-senha-123")).willReturn("$2a$hash-codificado");
        given(userRepository.save(any(User.class))).willReturn(saved);
        given(userMapper.toResponse(saved)).willReturn(expected);

        UserResponse result = service.register(request);

        assertThat(result).isEqualTo(expected);
        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User persisted = captor.getValue();
        assertThat(persisted.getName()).isEqualTo("Lucas");
        assertThat(persisted.getEmail()).isEqualTo("lucas@teste.example.com");
        // O valor salvo é o hash devolvido pelo encoder — não a senha original.
        assertThat(persisted.getPassword()).isEqualTo("$2a$hash-codificado");
        assertThat(persisted.getPassword()).isNotEqualTo("minha-senha-123");
    }

    @Test
    @DisplayName("resposta do cadastro não expõe a senha")
    void register_newEmail_responseDoesNotExposePassword() {
        // A garantia estrutural: UserResponse nem tem campo de senha.
        // Este teste registra a intenção para ninguém adicionar um depois.
        assertThat(UserResponse.class.getRecordComponents())
                .extracting(component -> component.getName())
                .doesNotContain("password");
    }

    @Test
    @DisplayName("rejeita cadastro com e-mail já existente")
    void register_duplicateEmail_throwsBusinessException() {
        RegisterRequest request =
                new RegisterRequest("Lucas", "lucas@teste.example.com", "minha-senha-123");
        given(userRepository.existsByEmailIgnoreCase("lucas@teste.example.com")).willReturn(true);

        assertThatThrownBy(() -> service.register(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("E-mail já cadastrado.");
        verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("cadastro normaliza o e-mail: espaços fora, tudo minúsculo")
    void register_mixedCaseEmail_savesNormalized() {
        RegisterRequest request =
                new RegisterRequest("Lucas", "  Lucas@Teste.Example.COM ", "minha-senha-123");
        User saved = TestFixtures.user(1L);
        given(userRepository.existsByEmailIgnoreCase("lucas@teste.example.com")).willReturn(false);
        given(passwordEncoder.encode("minha-senha-123")).willReturn("$2a$hash-codificado");
        given(userRepository.save(any(User.class))).willReturn(saved);
        given(userMapper.toResponse(saved))
                .willReturn(new UserResponse(1L, "Lucas", "lucas@teste.example.com", null));

        service.register(request);

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertThat(captor.getValue().getEmail()).isEqualTo("lucas@teste.example.com");
    }

    // ---------- login ----------

    @Test
    @DisplayName("login válido devolve token e dados do usuário")
    void login_validCredentials_returnsTokenAndUser() {
        LoginRequest request = new LoginRequest("lucas@teste.example.com", "minha-senha-123");
        User user = TestFixtures.user(1L);
        user.setEmail("lucas@teste.example.com");
        UserResponse userResponse = new UserResponse(1L, "Lucas", "lucas@teste.example.com", null);
        given(userRepository.findByEmailIgnoreCase("lucas@teste.example.com")).willReturn(Optional.of(user));
        given(jwtService.generateToken(user)).willReturn("token-jwt-de-teste");
        given(refreshTokenService.issueForLogin(user)).willReturn("refresh-token-de-teste");
        given(userMapper.toResponse(user)).willReturn(userResponse);

        AuthService.Session result = service.login(request);

        assertThat(result.response().token()).isEqualTo("token-jwt-de-teste");
        // O refresh da sessão nova volta separado do corpo: quem o
        // recebe é o controller, para colocar no cookie httpOnly. O
        // corpo (LoginResponse) nem tem campo para ele.
        assertThat(result.refreshToken()).isEqualTo("refresh-token-de-teste");
        assertThat(LoginResponse.class.getRecordComponents())
                .extracting(component -> component.getName())
                .doesNotContain("refreshToken");
        assertThat(result.response().type()).isEqualTo("Bearer");
        assertThat(result.response().user()).isEqualTo(userResponse);
        // As credenciais foram conferidas pelo AuthenticationManager do
        // Spring Security, que é quem valida a senha contra o hash.
        ArgumentCaptor<UsernamePasswordAuthenticationToken> captor =
                ArgumentCaptor.forClass(UsernamePasswordAuthenticationToken.class);
        verify(authenticationManager).authenticate(captor.capture());
        assertThat(captor.getValue().getPrincipal()).isEqualTo("lucas@teste.example.com");
        assertThat(captor.getValue().getCredentials()).isEqualTo("minha-senha-123");
    }

    @Test
    @DisplayName("credenciais inválidas propagam BadCredentialsException (vira 401 na API)")
    void login_invalidCredentials_propagatesBadCredentials() {
        LoginRequest request = new LoginRequest("lucas@teste.example.com", "senha-errada");
        given(authenticationManager.authenticate(any()))
                .willThrow(new BadCredentialsException("Bad credentials"));

        assertThatThrownBy(() -> service.login(request))
                .isInstanceOf(BadCredentialsException.class);
        // Sem autenticação, nenhum token é gerado.
        verify(jwtService, never()).generateToken(any());
        verify(refreshTokenService, never()).issueForLogin(any());
    }

    @Test
    @DisplayName("usuário some entre autenticação e busca resulta em erro de negócio")
    void login_userNotFoundAfterAuthentication_throwsBusinessException() {
        LoginRequest request = new LoginRequest("lucas@teste.example.com", "minha-senha-123");
        given(userRepository.findByEmailIgnoreCase("lucas@teste.example.com")).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.login(request))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Usuário não encontrado.");
        verify(jwtService, never()).generateToken(any());
    }

    @Test
    @DisplayName("login aceita e-mail com caixa diferente da do cadastro")
    void login_mixedCaseEmail_authenticatesNormalized() {
        LoginRequest request = new LoginRequest(" LUCAS@teste.example.com ", "minha-senha-123");
        User user = TestFixtures.user(1L);
        user.setEmail("lucas@teste.example.com");
        given(userRepository.findByEmailIgnoreCase("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        given(jwtService.generateToken(user)).willReturn("token-jwt-de-teste");
        given(refreshTokenService.issueForLogin(user)).willReturn("refresh-token-de-teste");
        given(userMapper.toResponse(user))
                .willReturn(new UserResponse(1L, "Lucas", "lucas@teste.example.com", null));

        AuthService.Session result = service.login(request);

        assertThat(result.response().token()).isEqualTo("token-jwt-de-teste");
        ArgumentCaptor<UsernamePasswordAuthenticationToken> captor =
                ArgumentCaptor.forClass(UsernamePasswordAuthenticationToken.class);
        verify(authenticationManager).authenticate(captor.capture());
        assertThat(captor.getValue().getPrincipal()).isEqualTo("lucas@teste.example.com");
    }

    // ---------- refresh / logout (cookie) ----------

    @Test
    @DisplayName("refresh válido rotaciona e devolve acesso novo com o refresh seguinte")
    void refresh_validToken_rotatesAndReturnsNewSession() {
        User user = TestFixtures.user(1L);
        UserResponse userResponse = new UserResponse(1L, "Lucas", "lucas@teste.example.com", null);
        given(refreshTokenService.rotate("refresh-antigo"))
                .willReturn(new RefreshTokenService.RotatedToken(user, "refresh-novo"));
        given(jwtService.generateToken(user)).willReturn("acesso-novo");
        given(userMapper.toResponse(user)).willReturn(userResponse);

        AuthService.Session result = service.refresh("refresh-antigo");

        assertThat(result.response().token()).isEqualTo("acesso-novo");
        assertThat(result.refreshToken()).isEqualTo("refresh-novo");
    }

    @Test
    @DisplayName("refresh sem cookie responde o mesmo 401 genérico de token inválido")
    void refresh_missingCookie_throwsInvalidRefreshToken() {
        assertThatThrownBy(() -> service.refresh(null))
                .isInstanceOf(InvalidRefreshTokenException.class);
        assertThatThrownBy(() -> service.refresh("  "))
                .isInstanceOf(InvalidRefreshTokenException.class);
        verify(refreshTokenService, never()).rotate(any());
    }

    @Test
    @DisplayName("logout revoga a família do cookie e tolera cookie ausente")
    void logout_revokesFamilyAndToleratesMissingCookie() {
        service.logout("refresh-do-cookie");
        verify(refreshTokenService).revokeFamilyOf("refresh-do-cookie");

        // Sem cookie não há o que revogar — e não pode dar erro.
        service.logout(null);
        verify(refreshTokenService).revokeFamilyOf(any());
    }
}
