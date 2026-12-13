package com.projeto.fintrack.service;

import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.dto.request.UpdateUserRequest;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.mapper.UserMapper;
import com.projeto.fintrack.repository.UserRepository;
import com.projeto.fintrack.support.TestFixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Testes unitários do {@link UserService}.
 *
 * <p>Este service descobre "quem está logado" pelo
 * {@link SecurityContextHolder} — o lugar onde o filtro JWT guarda a
 * autenticação da requisição. Nos testes, montamos esse contexto na mão
 * com o e-mail do usuário e limpamos depois de cada teste, para um
 * teste não vazar autenticação para o seguinte.
 *
 * <p>A troca de senha exige a senha atual: quem tiver apenas um token
 * válido não consegue trocar a senha sem conhecer a senha de verdade.
 * Os testes abaixo cobrem os três caminhos — senha atual correta,
 * ausente e incorreta.
 */
@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private UserMapper userMapper;
    @Mock
    private RefreshTokenService refreshTokenService;

    @InjectMocks
    private UserService service;

    private User user;

    @BeforeEach
    void setUp() {
        user = TestFixtures.user(1L);
        user.setEmail("lucas@teste.example.com");
        user.setPassword("$2a$hash-atual");
        // Simula o que o filtro JWT faz: autenticação com o e-mail como nome.
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("lucas@teste.example.com", null, List.of()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ---------- getAuthenticatedUser e getProfile ----------

    @Test
    @DisplayName("obtém o usuário autenticado pelo e-mail do contexto de segurança")
    void getAuthenticatedUser_authenticated_returnsUser() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));

        assertThat(service.getAuthenticatedUser()).isEqualTo(user);
    }

    @Test
    @DisplayName("principal já é o usuário: devolve sem consultar o banco de novo")
    void getAuthenticatedUser_principalIsUser_returnsWithoutQuery() {
        // É assim que o filtro JWT monta a autenticação de verdade: o
        // principal é a entidade User que ele já buscou para validar
        // o token. Os services de domínio não podem pagar uma segunda
        // consulta idêntica por requisição.
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));

        assertThat(service.getAuthenticatedUser()).isSameAs(user);
        verifyNoInteractions(userRepository);
    }

    @Test
    @DisplayName("usuário do token que não existe mais resulta em não encontrado")
    void getAuthenticatedUser_userNoLongerExists_throwsResourceNotFound() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.empty());

        assertThatThrownBy(() -> service.getAuthenticatedUser())
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Usuário com id 0 não encontrado.");
    }

    @Test
    @DisplayName("perfil devolve os dados do usuário autenticado")
    void getProfile_authenticated_returnsProfile() {
        UserResponse expected = new UserResponse(1L, user.getName(), user.getEmail(), null);
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        given(userMapper.toResponse(user)).willReturn(expected);

        assertThat(service.getProfile()).isEqualTo(expected);
    }

    // ---------- update ----------

    @Test
    @DisplayName("atualiza o nome quando um nome válido é enviado")
    void update_newName_updatesNameOnly() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        given(userRepository.save(user)).willReturn(user);
        given(userMapper.toResponse(user))
                .willReturn(new UserResponse(1L, "Lucas Viana", user.getEmail(), null));

        UserResponse result = service.update(new UpdateUserRequest("Lucas Viana", null, null));

        assertThat(result.name()).isEqualTo("Lucas Viana");
        assertThat(user.getName()).isEqualTo("Lucas Viana");
        // Sem senha na requisição, a senha atual fica intacta.
        assertThat(user.getPassword()).isEqualTo("$2a$hash-atual");
        verify(passwordEncoder, never()).encode(any());
        // E nenhuma sessão é derrubada por uma troca só de nome.
        verify(refreshTokenService, never()).revokeAllForUser(any());
    }

    @Test
    @DisplayName("nome nulo ou em branco não apaga o nome atual")
    void update_blankName_keepsCurrentName() {
        String originalName = user.getName();
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        given(userRepository.save(user)).willReturn(user);
        given(userMapper.toResponse(user))
                .willReturn(new UserResponse(1L, originalName, user.getEmail(), null));

        service.update(new UpdateUserRequest("   ", null, null));

        assertThat(user.getName()).isEqualTo(originalName);
    }

    @Test
    @DisplayName("troca a senha salvando o novo hash quando a senha atual confere")
    void update_newPasswordWithCorrectCurrentPassword_savesEncodedPassword() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        // A senha atual digitada confere com o hash salvo.
        given(passwordEncoder.matches("senha-atual-123", "$2a$hash-atual")).willReturn(true);
        given(passwordEncoder.encode("nova-senha-456")).willReturn("$2a$novo-hash");
        given(userRepository.save(user)).willReturn(user);
        given(userMapper.toResponse(user))
                .willReturn(new UserResponse(1L, user.getName(), user.getEmail(), null));

        service.update(new UpdateUserRequest(null, "nova-senha-456", "senha-atual-123"));

        // A nova senha é codificada antes de salvar, como no cadastro.
        assertThat(user.getPassword()).isEqualTo("$2a$novo-hash");
        verify(passwordEncoder).encode("nova-senha-456");
        // Trocar a senha derruba todas as sessões: nenhum refresh
        // token antigo continua renovando acesso.
        verify(refreshTokenService).revokeAllForUser(user.getId());
    }

    @Test
    @DisplayName("rejeita a troca de senha sem informar a senha atual e não salva")
    void update_newPasswordWithoutCurrentPassword_throwsBusinessException() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));

        assertThatThrownBy(() -> service.update(
                new UpdateUserRequest(null, "nova-senha-456", null)))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Informe a senha atual para alterar a senha.");

        // Nada pode ser gravado quando a troca é rejeitada.
        assertThat(user.getPassword()).isEqualTo("$2a$hash-atual");
        verify(userRepository, never()).save(any());
        verify(passwordEncoder, never()).encode(any());
    }

    @Test
    @DisplayName("rejeita a troca de senha com a senha atual incorreta e não salva")
    void update_newPasswordWithWrongCurrentPassword_throwsBusinessException() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        // A senha atual digitada NÃO confere com o hash salvo.
        given(passwordEncoder.matches("senha-errada-999", "$2a$hash-atual")).willReturn(false);

        assertThatThrownBy(() -> service.update(
                new UpdateUserRequest(null, "nova-senha-456", "senha-errada-999")))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Senha atual incorreta.");

        assertThat(user.getPassword()).isEqualTo("$2a$hash-atual");
        verify(userRepository, never()).save(any());
        verify(passwordEncoder, never()).encode(any());
    }

    @Test
    @DisplayName("senha nula ou em branco não altera a senha atual")
    void update_blankPassword_keepsCurrentPassword() {
        given(userRepository.findByEmail("lucas@teste.example.com"))
                .willReturn(Optional.of(user));
        given(userRepository.save(user)).willReturn(user);
        given(userMapper.toResponse(user))
                .willReturn(new UserResponse(1L, user.getName(), user.getEmail(), null));

        service.update(new UpdateUserRequest(null, "", null));

        assertThat(user.getPassword()).isEqualTo("$2a$hash-atual");
        verify(passwordEncoder, never()).encode(any());
    }
}
