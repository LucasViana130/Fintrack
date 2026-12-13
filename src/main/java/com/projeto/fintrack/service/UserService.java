package com.projeto.fintrack.service;

import com.projeto.fintrack.dto.request.UpdateUserRequest;
import com.projeto.fintrack.dto.response.UserResponse;
import com.projeto.fintrack.domain.entity.User;
import com.projeto.fintrack.domain.exception.BusinessException;
import com.projeto.fintrack.domain.exception.ResourceNotFoundException;
import com.projeto.fintrack.mapper.UserMapper;
import com.projeto.fintrack.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;
    private final RefreshTokenService refreshTokenService;

    public UserResponse getProfile() {
        // Perfil é o dado em si: busca a versão atual do banco em vez
        // de confiar na cópia que veio no principal (ver
        // getAuthenticatedUser). É uma consulta só nesta tela, não em
        // toda requisição.
        return userMapper.toResponse(loadCurrentUser());
    }

    @Transactional
    public UserResponse update(UpdateUserRequest request) {
        // Aqui a entidade precisa estar gerenciada pelo JPA e com a
        // senha atual do banco: a cópia do principal está detached
        // (fora de transação) e poderia estar velha. Por isso este
        // fluxo, e só ele, relê o usuário.
        User user = loadCurrentUser();

        if (request.name() != null && !request.name().isBlank()) {
            user.setName(request.name());
        }

        if (request.password() != null && !request.password().isBlank()) {
            // Trocar a senha exige provar que conhece a atual. Sem isso,
            // qualquer pessoa com um token válido (por exemplo, roubado
            // de um computador desbloqueado) trocaria a senha e trancaria
            // o dono para fora da própria conta.
            if (request.currentPassword() == null || request.currentPassword().isBlank()) {
                throw new BusinessException("Informe a senha atual para alterar a senha.");
            }
            // matches() compara a senha digitada com o hash salvo, sem
            // precisar (nem conseguir) recuperar a senha original.
            if (!passwordEncoder.matches(request.currentPassword(), user.getPassword())) {
                throw new BusinessException("Senha atual incorreta.");
            }
            user.setPassword(passwordEncoder.encode(request.password()));
            // Senha nova, sessões antigas fora: revoga todos os refresh
            // tokens do usuário. Sem isso, um refresh token roubado
            // continuaria renovando acesso mesmo depois da troca de
            // senha feita justamente para expulsar o invasor. A pessoa
            // precisa logar de novo nos aparelhos — inclusive neste.
            refreshTokenService.revokeAllForUser(user.getId());
        }

        return userMapper.toResponse(userRepository.save(user));
    }

    /**
     * Usuário da requisição, sem ir ao banco de novo.
     *
     * <p>O filtro JWT já buscou o usuário para validar o token e
     * guardou a entidade {@link User} como principal da autenticação.
     * Antes, cada service chamava este método e ele fazia um segundo
     * {@code findByEmail} idêntico — duas consultas por requisição
     * para o mesmo registro. Agora devolvemos o principal direto.
     *
     * <p>Cuidado ao usar: essa entidade está <em>detached</em> (foi
     * lida fora da transação do service). Ela serve para o que os
     * services de domínio precisam — o {@code id} nas consultas e
     * como chave estrangeira ao criar registros novos (as associações
     * não têm cascade, então o JPA só usa o id). Não altere campos
     * dela esperando persistência: quem precisa do usuário atual e
     * gerenciado (perfil, troca de senha) usa {@link #loadCurrentUser}.
     */
    public User getAuthenticatedUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof User user) {
            return user;
        }
        // Autenticação montada de outro jeito (principal só com o
        // e-mail, como em testes): cai para a busca antiga.
        String email = authentication != null ? authentication.getName() : null;
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Usuário", 0L));
    }

    /**
     * Relê o usuário autenticado do banco, gerenciado pelo JPA.
     * Reservado aos fluxos que mostram ou alteram o próprio usuário.
     */
    private User loadCurrentUser() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof User principal) {
            return userRepository.findById(principal.getId())
                    .orElseThrow(() -> new ResourceNotFoundException("Usuário", principal.getId()));
        }
        return getAuthenticatedUser();
    }
}