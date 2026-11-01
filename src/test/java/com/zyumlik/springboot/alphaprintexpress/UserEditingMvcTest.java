package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.SecurityConfig;
import com.zyumlik.springboot.alphaprintexpress.controller.LoginController;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.dto.UserViewDto;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(LoginController.class)
@org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc(print = org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint.NONE)
@Import(SecurityConfig.class)
@TestPropertySource(properties = {
        "spring.config.location=optional:classpath:/xss-test-no-config/",
        "APE_REMEMBER_ME_KEY=test-only-edit-key",
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration,org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration"
})
class UserEditingMvcTest {
    @Autowired MockMvc mvc;
    @MockBean UserRepository repository;
    @MockBean LoginService service;

    private void existing() {
        MyUser target = new MyUser();
        target.setId(42);
        target.setName("old-name");
        target.setPassword("synthetic-hash-never-render");
        target.setRoles("ROLE_USER");
        when(repository.findById(42L)).thenReturn(Optional.of(target));
        when(repository.findAll()).thenReturn(List.of(target));
    }

    private MockHttpServletRequestBuilder edit() {
        return post("/saveEditUser").param("userID", "42")
                .param("name", "new-name").param("roles", "ROLE_ADMIN");
    }

    private void noSecrets(MvcResult result) throws Exception {
        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html.contains("synthetic-hash-never-render")).isFalse();
        assertThat(html.contains("name=\"password\"")).isFalse();
        assertThat(result.getModelAndView().getModel().values().stream()
                .anyMatch(MyUser.class::isInstance)).isFalse();
        Object list = result.getModelAndView().getModel().get("userList");
        if (list instanceof List<?> users) assertThat(users).allMatch(UserViewDto.class::isInstance);
    }

    @ParameterizedTest
    @ValueSource(strings = {"USER", "MANAGER", "ADMIN"})
    void nonSuperAdminsCannotReadOrWrite(String role) throws Exception {
        for (String path : List.of("/adminPanel", "/userEditing?userID=42")) {
            mvc.perform(get(path).with(user("actor").roles(role))).andExpect(status().isForbidden());
        }
        mvc.perform(edit().with(user("actor").roles(role)).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/deleteUser").param("userID", "42")
                .with(user("actor").roles(role)).with(csrf())).andExpect(status().isForbidden());
        verifyNoInteractions(repository, service);
    }

    @Test
    void anonymousCannotReadOrWrite() throws Exception {
        mvc.perform(get("/adminPanel")).andExpect(status().is3xxRedirection());
        mvc.perform(get("/userEditing").param("userID", "42")).andExpect(status().is3xxRedirection());
        mvc.perform(edit().with(csrf())).andExpect(status().is3xxRedirection());
        mvc.perform(post("/deleteUser").param("userID", "42").with(csrf()))
                .andExpect(status().is3xxRedirection());
        verifyNoInteractions(repository, service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void csrfIsRequiredForBothWrites() throws Exception {
        mvc.perform(edit()).andExpect(status().isForbidden());
        mvc.perform(edit().with(csrf().useInvalidToken())).andExpect(status().isForbidden());
        mvc.perform(post("/deleteUser").param("userID", "42")).andExpect(status().isForbidden());
        mvc.perform(post("/deleteUser").param("userID", "42").with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        verifyNoInteractions(repository, service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void viewsContainOnlySafeDtos() throws Exception {
        existing();
        noSecrets(mvc.perform(get("/userEditing").param("userID", "42"))
                .andExpect(status().isOk()).andExpect(model().attributeExists("user", "editForm"))
                .andReturn());
        noSecrets(mvc.perform(get("/adminPanel")).andExpect(status().isOk()).andReturn());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void extraPasswordAndEntityIdCannotBeBound() throws Exception {
        existing();
        mvc.perform(edit().with(csrf()).param("id", "7").param("password", "injected-password")
                .param("editForm.id", "7").param("user.id", "7"))
                .andExpect(redirectedUrl("/adminPanel"));
        ArgumentCaptor<UserEditRequest> form = ArgumentCaptor.forClass(UserEditRequest.class);
        verify(service).editUser(eq(42L), form.capture());
        assertThat(form.getValue().getName()).isEqualTo("new-name");
        assertThat(form.getValue().getRoles()).containsExactly("ROLE_ADMIN");
        assertThat(UserEditRequest.class.getDeclaredFields()).extracting(java.lang.reflect.Field::getName)
                .containsExactlyInAnyOrder("name", "roles");
        verify(repository, never()).save(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "ROLE_PRINTER", "ROLE_SENIOR_PRINTER", "ROLE_ROOT", "ROLE_ADMIN,ROLE_ROOT"})
    @WithMockUser(roles = "SUPER_ADMIN")
    void invalidRolesReturnSafeForm(String role) throws Exception {
        existing();
        noSecrets(mvc.perform(post("/saveEditUser").with(csrf()).param("userID", "42")
                        .param("name", "new-name").param("roles", role))
                .andExpect(status().isOk()).andExpect(view().name("adminPanel/user-editing"))
                .andExpect(model().attributeHasErrors("editForm"))
                .andExpect(result -> assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)
                        .contains(role.isEmpty() ? "Выберите хотя бы одну роль" : "Недопустимая роль"))
                        .as("Role validation message must be rendered").isTrue()).andReturn());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void absentRolesReturnErrorWithoutAutomaticRole() throws Exception {
        existing();
        mvc.perform(post("/saveEditUser").with(csrf()).param("userID", "42").param("name", "name"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("editForm", "roles"));
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "bad\nname"})
    @WithMockUser(roles = "SUPER_ADMIN")
    void invalidNameReturnsSafeForm(String name) throws Exception {
        existing();
        noSecrets(mvc.perform(post("/saveEditUser").with(csrf()).param("userID", "42")
                        .param("name", name).param("roles", "ROLE_USER").param("password", "injected-password"))
                .andExpect(status().isOk()).andExpect(model().attributeHasFieldErrors("editForm", "name"))
                .andReturn());
        verifyNoInteractions(service);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "2147483648", "invalid"})
    @WithMockUser(roles = "SUPER_ADMIN")
    void invalidTargetIsRejected(String id) throws Exception {
        mvc.perform(get("/userEditing").param("userID", id)).andExpect(status().isBadRequest());
        mvc.perform(post("/saveEditUser").with(csrf()).param("userID", id)
                .param("name", "name").param("roles", "ROLE_USER")).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void missingTargetIsNotCreated() throws Exception {
        mvc.perform(get("/userEditing").param("userID", "42")).andExpect(status().isNotFound());
        mvc.perform(edit().with(csrf())).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void occupiedNameIsDisplayedWithoutSecrets() throws Exception {
        existing();
        doThrow(new LoginService.UsernameConflictException()).when(service).editUser(eq(42L), any());
        noSecrets(mvc.perform(edit().with(csrf())).andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("editForm", "name")).andReturn());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void concurrentUniqueConflictIsConfirmedAfterRollback() throws Exception {
        existing();
        doThrow(new DataIntegrityViolationException("synthetic", new SQLException("synthetic", "23000", 1062)))
                .when(service).editUser(eq(42L), any());
        when(service.isNameTaken(42L, "new-name")).thenReturn(true);
        noSecrets(mvc.perform(edit().with(csrf())).andExpect(status().isOk())
                .andExpect(model().attributeHasFieldErrors("editForm", "name")).andReturn());
        verify(service).isNameTaken(42L, "new-name");
    }

    @ParameterizedTest
    @ValueSource(ints = {1048, 1406, 1062})
    @WithMockUser(roles = "SUPER_ADMIN")
    void unrelatedIntegrityErrorsAreNotLoginConflicts(int code) throws Exception {
        existing();
        doThrow(new DataIntegrityViolationException("synthetic", new SQLException("synthetic", "23000", code)))
                .when(service).editUser(eq(42L), any());
        mvc.perform(edit().with(csrf())).andExpect(status().isInternalServerError());
        if (code != 1062) verify(service, never()).isNameTaken(anyLong(), anyString());
    }

    @Test
    @WithMockUser(roles = "SUPER_ADMIN")
    void existingDeleteOperationRemainsAvailable() throws Exception {
        mvc.perform(post("/deleteUser").param("userID", "42").with(csrf())).andExpect(redirectedUrl("/adminPanel"));
        verify(repository).deleteById(42L);
    }
}
