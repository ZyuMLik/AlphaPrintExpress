package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.util.Optional;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SuperAdminServiceTest {
    UserRepository repository = mock(UserRepository.class);
    EntityManager em = mock(EntityManager.class);
    LoginService service = new LoginService(repository, mock(PasswordEncoder.class), em);
    MyUser actor = TestAccounts.account(2, "actor", "ROLE_SUPER_ADMIN");
    MyUser other = TestAccounts.account(1, "other", "ROLE_SUPER_ADMIN");
    @BeforeEach void setup() {
        var principal = new MyUserDetails(actor);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities()));
        when(repository.findForUpdate(2)).thenReturn(Optional.of(actor));
        when(repository.findForUpdate(1)).thenReturn(Optional.of(other));
    }
    @AfterEach void cleanup() { SecurityContextHolder.clearContext(); }
    UserEditRequest request(String name, String... roles) {
        var request = new UserEditRequest(); request.setName(name); request.setRoles(Set.of(roles)); return request;
    }
    @Test void cannotDeleteSelfOrLastSuperAdmin() {
        assertThatThrownBy(() -> service.deleteUser(2)).isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).delete(any());
    }
    @Test void cannotRemoveOwnRoleOrPartiallyRename() {
        assertThatThrownBy(() -> service.editUser(2, request("renamed", "ROLE_ADMIN"))).isInstanceOf(AccessDeniedException.class);
        assertThat(actor.getName()).isEqualTo("actor");
        assertThat(actor.getRoles()).isEqualTo("ROLE_SUPER_ADMIN");
        verify(repository, never()).saveAndFlush(any());
    }
    @Test void canRenameSelfKeepingRole() {
        service.editUser(2, request("renamed", "ROLE_SUPER_ADMIN"));
        assertThat(actor.getName()).isEqualTo("renamed");
        verify(repository).saveAndFlush(actor);
    }
    @Test void canDemoteOtherButLocksInAscendingOrder() {
        service.editUser(1, request("other", "ROLE_USER"));
        var order = inOrder(repository, em);
        order.verify(repository).findForUpdate(1); order.verify(repository).findForUpdate(2);
        order.verify(em).refresh(other, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        order.verify(em).refresh(actor, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
        assertThat(other.getRoles()).isEqualTo("ROLE_USER");
        assertThat(actor.getRoles()).isEqualTo("ROLE_SUPER_ADMIN");
    }
    @Test void canDeleteOther() { service.deleteUser(1); verify(repository).delete(other); verify(repository).flush(); }
    @Test void staleSuperAdminWithCurrentAdminRoleCannotMutate() {
        actor.setRoles("ROLE_ADMIN");
        assertThatThrownBy(() -> service.deleteUser(1)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.editUser(1, request("changed", "ROLE_USER"))).isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).delete(any()); verify(repository, never()).saveAndFlush(any());
    }
    @Test void missingActorCannotMutate() {
        when(repository.findForUpdate(2)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.deleteUser(1)).isInstanceOf(AccessDeniedException.class);
    }
    @Test void missingPrincipalCannotMutate() {
        SecurityContextHolder.clearContext();
        assertThatThrownBy(() -> service.deleteUser(1)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(repository);
    }
    @Test void registrationCannotOverwriteOrAssignRoles() {
        service.addUser(actor);
        var capture = org.mockito.ArgumentCaptor.forClass(MyUser.class);
        verify(repository).save(capture.capture());
        assertThat(capture.getValue().getId()).isZero();
        assertThat(capture.getValue().getRoles()).isEqualTo("ROLE_USER");
    }
}
