package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LoginServiceEditingTest {
    UserRepository repository;
    PasswordEncoder encoder;
    LoginService service;
    MyUser target;

    @BeforeEach
    void setup() {
        repository = mock(UserRepository.class);
        encoder = mock(PasswordEncoder.class);
        service = new LoginService(repository, encoder, mock(jakarta.persistence.EntityManager.class));
        MyUser actor = TestAccounts.account(1, "actor", "ROLE_SUPER_ADMIN");
        var principal = new com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails(actor);
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                org.springframework.security.authentication.UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        when(repository.findForUpdate(1)).thenReturn(Optional.of(actor));
        target = new MyUser();
        target.setId(42);
        target.setName("old-name");
        target.setRoles("ROLE_USER");
        target.setPassword("synthetic-preserved-hash");
        when(repository.findForUpdate(42)).thenReturn(Optional.of(target));
    }

    @org.junit.jupiter.api.AfterEach
    void clearContext() { org.springframework.security.core.context.SecurityContextHolder.clearContext(); }

    private UserEditRequest request(String name, String role) {
        UserEditRequest request = new UserEditRequest();
        request.setName(name);
        request.setRoles(Set.of(role));
        return request;
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_USER", "ROLE_MANAGER", "ROLE_ADMIN", "ROLE_SUPER_ADMIN"})
    void changesOnlyNameAndRolesAndNeverEncodesPassword(String role) {
        String password = target.getPassword();
        service.editUser(42, request("new-name", role));
        verify(repository).saveAndFlush(same(target));
        assertThat(target.getId()).isEqualTo(42);
        assertThat(target.getName()).isEqualTo("new-name");
        assertThat(target.getRoles()).isEqualTo(role);
        assertThat(password.equals(target.getPassword())).isTrue();
        verifyNoInteractions(encoder);
    }

    @Test
    void sameNameIsAllowedForSameUser() {
        when(repository.findByName("old-name")).thenReturn(Optional.of(target));
        service.editUser(42, request("old-name", "ROLE_USER"));
        verify(repository).saveAndFlush(target);
        verifyNoInteractions(encoder);
    }

    @Test
    void duplicateNameDoesNotMutateEitherUser() {
        MyUser other = new MyUser();
        other.setId(7);
        other.setName("taken");
        when(repository.findByName("taken")).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.editUser(42, request("taken", "ROLE_ADMIN")))
                .isInstanceOf(LoginService.UsernameConflictException.class);
        assertThat(target.getName()).isEqualTo("old-name");
        assertThat(target.getRoles()).isEqualTo("ROLE_USER");
        assertThat(other.getName()).isEqualTo("taken");
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(encoder);
    }

    @Test
    void missingUserIsNeverCreated() {
        assertThatThrownBy(() -> service.editUser(7, request("name", "ROLE_USER")))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).saveAndFlush(any());
        verifyNoInteractions(encoder);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, 2147483648L})
    void invalidIdNeverReachesRepository(long id) {
        assertThatThrownBy(() -> service.editUser(id, request("name", "ROLE_USER")))
                .isInstanceOf(ResponseStatusException.class);
        verify(repository, never()).findForUpdate(anyInt());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void flushFailurePropagatesForTransactionRollback() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("synthetic");
        when(repository.saveAndFlush(target)).thenThrow(failure);
        assertThatThrownBy(() -> service.editUser(42, request("name", "ROLE_ADMIN"))).isSameAs(failure);
        verifyNoInteractions(encoder);
    }

    @Test
    void passwordIsExcludedFromToString() {
        assertThat(target.toString().contains(target.getPassword())).isFalse();
    }

    @Test
    void nameConflictConfirmationExcludesTarget() {
        when(repository.findByName("old-name")).thenReturn(Optional.of(target));
        assertThat(service.isNameTaken(42, "old-name")).isFalse();
        assertThat(service.isNameTaken(7, "old-name")).isTrue();
        assertThat(service.isNameTaken(42, "free")).isFalse();
    }
}
