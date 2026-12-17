package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LoginController.class)
@Import(LoginControllerRegistrationTest.TestSecurityConfiguration.class)
@TestPropertySource(properties = "APE_REMEMBER_ME_KEY=test-key")
class LoginControllerRegistrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private LoginService loginService;

    @MockBean
    private UserRepository userRepository;

    @Test
    void registrationCreatesNewUserWithUserRole() throws Exception {
        when(userRepository.findByName("new-user")).thenReturn(Optional.empty());

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("name", "new-user")
                        .param("password", "secret"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/"));

        MyUser saved = capturedUser();
        assertThat(saved.getId()).isZero();
        assertThat(saved.getName()).isEqualTo("new-user");
        assertThat(saved.getPassword()).isEqualTo("secret");
        assertThat(saved.getRoles()).isEqualTo("ROLE_USER");
    }

    @Test
    void clientRoleIdAndInstanceAreIgnored() throws Exception {
        when(userRepository.findByName("new-user")).thenReturn(Optional.empty());

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("name", "new-user")
                        .param("password", "secret")
                        .param("id", "42")
                        .param("accountInstanceUuid", "00000000-0000-4000-8000-000000000042")
                        .param("roles", "ROLE_SUPER_ADMIN"))
                .andExpect(status().is3xxRedirection());

        MyUser saved = capturedUser();
        assertThat(saved.getId()).isZero();
        assertThat(saved.getAccountInstanceUuid().version()).isEqualTo(4);
        assertThat(saved.getAccountInstanceUuid()).isNotEqualTo(
                java.util.UUID.fromString("00000000-0000-4000-8000-000000000042"));
        assertThat(saved.getRoles()).isEqualTo("ROLE_USER");
    }

    @Test
    void registrationCannotModifyExistingUser() throws Exception {
        when(userRepository.findByName("new-user")).thenReturn(Optional.empty());

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("name", "new-user")
                        .param("password", "secret")
                        .param("id", "7")
                        .param("roles", "ROLE_SUPER_ADMIN"))
                .andExpect(status().is3xxRedirection());

        MyUser saved = capturedUser();
        assertThat(saved.getId()).isNotEqualTo(7);
        verify(userRepository, never()).save(any(MyUser.class));
    }

    @Test
    void duplicateNameReturnsFormError() throws Exception {
        when(userRepository.findByName("existing")).thenReturn(Optional.of(new MyUser()));

        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("name", "existing")
                        .param("password", "secret"))
                .andExpect(status().isOk())
                .andExpect(view().name("adminPanel/add-user"))
                .andExpect(model().attribute("usernameError", "Пользователь с таким именем уже существует"));

        verifyNoInteractions(loginService);
    }

    @Test
    void invalidRequiredFieldsAreRejected() throws Exception {
        mockMvc.perform(post("/saveUser")
                        .with(csrf())
                        .param("name", "")
                        .param("password", ""))
                .andExpect(status().isOk())
                .andExpect(view().name("adminPanel/add-user"))
                .andExpect(model().attributeHasFieldErrors("user", "name", "password"));

        verifyNoInteractions(userRepository, loginService);
    }

    @Test
    void postWithoutCsrfIsRejected() throws Exception {
        mockMvc.perform(post("/saveUser")
                        .param("name", "new-user")
                        .param("password", "secret"))
                .andExpect(status().isForbidden());

        verifyNoInteractions(userRepository, loginService);
    }

    private MyUser capturedUser() {
        ArgumentCaptor<MyUser> captor = ArgumentCaptor.forClass(MyUser.class);
        verify(loginService).addUser(captor.capture());
        return captor.getValue();
    }

    @TestConfiguration
    static class TestSecurityConfiguration {
        @Bean
        SecurityFilterChain testSecurityFilterChain(HttpSecurity http) throws Exception {
            return http.csrf(csrf -> {})
                    .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                    .build();
        }
    }
}
