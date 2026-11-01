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

    public void addUser(MyUser user) {
        user.setPassword(passwordEncoder.encode(user.getPassword()));
        repository.save(user);
    }

    @Transactional
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public void editUser(long userID, @Valid UserEditRequest request) {
        if (userID <= 0 || userID > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный ID пользователя");
        }
        MyUser user = repository.findForUpdate((int) userID)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Пользователь не найден"));
        if (repository.findByName(request.getName()).filter(other -> other.getId() != userID).isPresent()) {
            throw new UsernameConflictException();
        }
        user.setName(request.getName());
        user.setRoles(String.join(",", request.getRoles()));
        // Flush inside this transaction: a UNIQUE conflict rolls back the whole edit.
        repository.saveAndFlush(user);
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
