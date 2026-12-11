package com.projeto.fintrack.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.projeto.fintrack.dto.request.LoginRequest;
import com.projeto.fintrack.dto.request.RegisterRequest;
import com.projeto.fintrack.dto.response.LoginResponse;
import com.projeto.fintrack.dto.response.UserResponse;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Atalho para os testes de API que precisam de um usuário autenticado.
 *
 * <p>Em vez de cada teste repetir o ritual "registra, faz login, guarda
 * o token", ele chama {@link #registerAndLogin(MockMvc, ObjectMapper)}
 * e recebe tudo o que precisa. O cadastro e o login passam pela API de
 * verdade (não por atalhos no banco), então o helper também exercita
 * esses endpoints a cada uso.
 *
 * <p>Cada chamada cria um usuário novo, com e-mail único: é isso que
 * permite os testes compartilharem o banco sem um interferir no outro
 * — e é também a base dos testes de isolamento entre usuários, que
 * criam dois usuários e conferem que um não enxerga os dados do outro.
 */
public final class AuthHelper {

    /** Senha padrão dos usuários de teste (atende ao mínimo de 8 caracteres). */
    public static final String DEFAULT_PASSWORD = "senha-de-teste-123";

    private AuthHelper() {
        // Classe utilitária: só métodos estáticos, nunca instanciada.
    }

    /**
     * Dados de um usuário já registrado e logado.
     *
     * @param id       id do usuário criado
     * @param name     nome usado no cadastro
     * @param email    e-mail único gerado para este usuário
     * @param password senha em texto puro (para testes de login/senha)
     * @param token    JWT devolvido pelo login, pronto para autenticar
     */
    public record AuthenticatedUser(Long id, String name, String email,
                                    String password, String token) {

        /** Valor do cabeçalho {@code Authorization} para as requisições. */
        public String authorizationHeader() {
            return "Bearer " + token;
        }
    }

    /**
     * Registra um usuário novo com e-mail único e já faz login.
     *
     * @return o usuário criado, com id e token prontos para uso
     */
    public static AuthenticatedUser registerAndLogin(MockMvc mockMvc, ObjectMapper objectMapper)
            throws Exception {
        String name = "Usuária de Teste";
        String email = TestFixtures.uniqueEmail();

        // 1) Cadastro pela API pública (POST /api/auth/register -> 201).
        String registerBody = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new RegisterRequest(name, email, DEFAULT_PASSWORD))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UserResponse registered = objectMapper.readValue(registerBody, UserResponse.class);

        // 2) Login com as mesmas credenciais para obter o token JWT.
        String loginBody = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new LoginRequest(email, DEFAULT_PASSWORD))))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        LoginResponse login = objectMapper.readValue(loginBody, LoginResponse.class);

        return new AuthenticatedUser(registered.id(), name, email, DEFAULT_PASSWORD, login.token());
    }
}
