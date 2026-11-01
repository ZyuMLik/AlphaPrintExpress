package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import lombok.AllArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import jakarta.validation.Valid;
import org.springframework.validation.annotation.Validated;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Service
@AllArgsConstructor
@Validated
public class LoginService {

    private UserRepository repository;
    private PasswordEncoder passwordEncoder;
    private jakarta.persistence.EntityManager entityManager;

    @Transactional
    public void addUser(MyUser user) {
        // Registration cannot merge an existing entity or assign privileged roles, even via service calls.
        MyUser registration = new MyUser();
        registration.setName(user.getName());
        registration.setPassword(passwordEncoder.encode(user.getPassword()));
        registration.setRoles("ROLE_USER");
        repository.save(registration);
    }

    @Transactional
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void editUser(long userID, @Valid UserEditRequest request) {
        if (userID <= 0 || userID > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный ID пользователя");
        }
        MyUser user = lockAuthorizedTarget(userID);
        if (user.getId() == actorId() && !request.getRoles().contains("ROLE_SUPER_ADMIN")) {
            throw new org.springframework.security.access.AccessDeniedException("Нельзя снять с себя ROLE_SUPER_ADMIN");
        }
        if (repository.findByName(request.getName()).filter(other -> other.getId() != userID).isPresent()) {
            throw new UsernameConflictException();
        }
        user.setName(request.getName());
        user.setRoles(String.join(",", request.getRoles()));
        // Flush inside this transaction: a UNIQUE conflict rolls back the whole edit.
        repository.saveAndFlush(user);
    }

    @Transactional
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void deleteUser(long userID) {
        MyUser user = lockAuthorizedTarget(userID);
        if (user.getId() == actorId()) {
            throw new org.springframework.security.access.AccessDeniedException("Нельзя удалить собственную учётную запись");
        }
        repository.delete(user);
        repository.flush();
    }

    private int actorId() {
        var authentication = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof com.zyumlik.springboot.alphaprintexpress.config.MyUserDetails principal)
                || principal.getAccountId() <= 0) {
            throw new org.springframework.security.access.AccessDeniedException("Не удалось определить инициатора");
        }
        return principal.getAccountId();
    }

    private MyUser lockAuthorizedTarget(long targetID) {
        if (targetID <= 0 || targetID > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный ID пользователя");
        }
        int actorID = actorId();
        // All user mutations acquire these locks in the same order. Locking reads see current
        // committed state in InnoDB even under REPEATABLE READ. A surviving SUPER_ADMIN actor
        // remains locked until commit; therefore no successful mutation can remove the last one.
        var first = repository.findForUpdate(Math.min(actorID, (int) targetID));
        var second = actorID == targetID ? first : repository.findForUpdate(Math.max(actorID, (int) targetID));
        // OSIV may already have loaded these entities before this transaction. A locking query
        // alone does not refresh the first-level cache. Refresh only after acquiring ordered locks.
        first.ifPresent(user -> entityManager.refresh(user, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
        if (actorID != targetID) second.ifPresent(user -> entityManager.refresh(user, jakarta.persistence.LockModeType.PESSIMISTIC_WRITE));
        var actor = actorID <= targetID ? first : second;
        var target = actorID <= targetID ? second : first;
        if (actor.isEmpty() || actor.get().getRoles() == null
                || !java.util.Arrays.asList(actor.get().getRoles().split(",")).contains("ROLE_SUPER_ADMIN")) {
            throw new org.springframework.security.access.AccessDeniedException("Полномочия инициатора отозваны");
        }
        return target.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Пользователь не найден"));
    }

    public static class UsernameConflictException extends RuntimeException {
        public UsernameConflictException() {
            super("Пользователь с таким именем уже существует");
        }
    }

    @Transactional(readOnly = true, propagation = org.springframework.transaction.annotation.Propagation.REQUIRES_NEW)
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public boolean isNameTaken(long userID, String name) {
        return repository.findByName(name).filter(other -> other.getId() != userID).isPresent();
    }
}
