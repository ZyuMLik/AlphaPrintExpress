package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.SimpleTransactionStatus;
import java.sql.SQLException;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LoginController.class)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({SecurityConfig.class, LoginService.class, UserEditingTransactionTest.Transactions.class})
@TestPropertySource(properties = {
        "spring.config.location=optional:classpath:/xss-test-no-config/",
        "APE_REMEMBER_ME_KEY=test-only-transaction-key",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
class UserEditingTransactionTest {
    @TestConfiguration
    @EnableTransactionManagement
    static class Transactions { }

    @Autowired MockMvc mvc;
    @Autowired LoginService service;
    @MockBean UserRepository repository;
    @MockBean PasswordEncoder encoder;
    // Exercises transaction advice without a DataSource or actual database.
    @MockBean PlatformTransactionManager transactions;
    MyUser target;

    @BeforeEach
    void setup() {
        when(transactions.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        target = new MyUser();
        target.setId(42);
        target.setName("old");
        target.setPassword("synthetic-hash");
        target.setRoles("ROLE_USER");
        when(repository.findById(42L)).thenReturn(Optional.of(target));
        when(repository.findForUpdate(42)).thenReturn(Optional.of(target));
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void successfulEditCommitsWithoutEncodingOrChangingPassword() throws Exception {
        String before = target.getPassword();
        mvc.perform(post("/saveEditUser").with(csrf()).param("userID", "42")
                        .param("id", "7").param("password", "injected")
                        .param("name", "new").param("roles", "ROLE_MANAGER"))
                .andExpect(redirectedUrl("/adminPanel"));
        assertThat(before.equals(target.getPassword())).isTrue();
        assertThat(target.getId()).isEqualTo(42);
        assertThat(target.getRoles()).isEqualTo("ROLE_MANAGER");
        verify(transactions).commit(any());
        verify(transactions, never()).rollback(any());
        verifyNoInteractions(encoder);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void databaseConflictRollsBackBeforeFreshNameCheck() throws Exception {
        MyUser competitor = new MyUser();
        competitor.setId(7);
        competitor.setName("new");
        when(repository.findByName("new")).thenReturn(Optional.empty(), Optional.of(competitor));
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("synthetic",
                new SQLException("synthetic", "23000", 1062)));
        mvc.perform(post("/saveEditUser").with(csrf()).param("userID", "42")
                        .param("name", "new").param("roles", "ROLE_ADMIN"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("editForm", "name"));
        var order = inOrder(transactions, repository);
        order.verify(transactions).getTransaction(any());
        order.verify(repository).findForUpdate(42);
        order.verify(repository).findByName("new");
        order.verify(repository).saveAndFlush(any());
        order.verify(transactions).rollback(any());
        order.verify(transactions).getTransaction(argThat(def -> def.isReadOnly()
                && def.getPropagationBehavior() == TransactionDefinition.PROPAGATION_REQUIRES_NEW));
        order.verify(repository).findByName("new");
        order.verify(transactions).commit(any());
        verifyNoInteractions(encoder);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void validationAlsoProtectsDirectServiceCalls() {
        UserEditRequest request = new UserEditRequest();
        request.setName("name");
        request.setRoles(Set.of("ROLE_PRINTER"));
        assertThatThrownBy(() -> service.editUser(42, request)).isInstanceOf(ConstraintViolationException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    @WithMockUser(roles = "USER")
    void serviceAlsoRequiresSuperAdmin() {
        UserEditRequest request = new UserEditRequest();
        request.setName("name");
        request.setRoles(Set.of("ROLE_ADMIN"));
        assertThatThrownBy(() -> service.editUser(42, request)).isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).saveAndFlush(any());
    }
}
