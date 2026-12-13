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
        return userMapper.toResponse(getAuthenticatedUser());
    }

    @Transactional
    public UserResponse update(UpdateUserRequest request) {
        User user = getAuthenticatedUser();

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

    public User getAuthenticatedUser() {
        String email = SecurityContextHolder.getContext().getAuthentication().getName();
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new ResourceNotFoundException("Usuário", 0L));
    }
}