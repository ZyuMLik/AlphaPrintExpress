package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.dto.RegistrationRequest;
import com.zyumlik.springboot.alphaprintexpress.dto.UserEditRequest;
import com.zyumlik.springboot.alphaprintexpress.dto.UserViewDto;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLException;
import java.util.List;

@Controller
public class LoginController {

    @Autowired
    private LoginService loginService;
    @Autowired
    private UserRepository userRepository;

    @InitBinder("editForm")
    public void bindEditForm(WebDataBinder binder) {
        binder.setAllowedFields("name", "roles");
    }

    @RequestMapping("/addUser")
    public String addUser (Model model) {
        model.addAttribute("user", new RegistrationRequest());
        model.addAttribute("usernameError", "");
//        loginService.addUser(user);
        return "adminPanel/add-user";
    }
    @PostMapping("/saveUser")
    public String saveUser (@Valid @ModelAttribute("user") RegistrationRequest registrationRequest,
                            BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) return "adminPanel/add-user";
        if (userRepository.findByName(registrationRequest.getName()).isPresent()) {
            model.addAttribute("usernameError", "Пользователь с таким именем уже существует");
            return "adminPanel/add-user";
        }

        MyUser user = new MyUser();
        user.setName(registrationRequest.getName());
        user.setPassword(registrationRequest.getPassword());
        user.setRoles("ROLE_USER");
        loginService.addUser(user);
        return "redirect:/";

    }

    @RequestMapping("/adminPanel")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String adminPanel (Model model) {
        List<UserViewDto> userList = userRepository.findAll().stream().map(UserViewDto::from).toList();
        model.addAttribute("userList", userList);

        return "adminPanel/admin-panel";
    }

    @RequestMapping("/userEditing")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String userEditing(@RequestParam long userID, Model model) {

        UserViewDto user = editingUser(userID);
        UserEditRequest form = new UserEditRequest();
        form.setName(user.getName());
        form.setRoles(user.getRoles());
        model.addAttribute("user", user);
        model.addAttribute("editForm", form);
        model.addAttribute("usernameError", "");
        return "adminPanel/user-editing";
    }

    @PostMapping("/saveEditUser")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String saveEditUser (@RequestParam long userID,
                                @Valid @ModelAttribute("editForm") UserEditRequest form,
                                BindingResult bindingResult, Model model) {
        model.addAttribute("user", editingUser(userID));
        if (bindingResult.hasErrors()) return "adminPanel/user-editing";
        try {
            loginService.editUser(userID, form);
        } catch (LoginService.UsernameConflictException ex) {
            bindingResult.rejectValue("name", "duplicate", "Пользователь с таким именем уже существует");
            return "adminPanel/user-editing";
        } catch (DataIntegrityViolationException ex) {
            // editUser's transaction has already rolled back. Confirm the conflicting
            // login in a fresh transaction; never classify every integrity error as UNIQUE.
            if (isDuplicateKey(ex) && loginService.isNameTaken(userID, form.getName())) {
                bindingResult.rejectValue("name", "duplicate", "Пользователь с таким именем уже существует");
                return "adminPanel/user-editing";
            }
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Не удалось сохранить пользователя");
        }
        return "redirect:/adminPanel";

    }

    private UserViewDto editingUser(long id) {
        if (id <= 0 || id > Integer.MAX_VALUE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Некорректный ID пользователя");
        }
        return userRepository.findById(id).map(UserViewDto::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Пользователь не найден"));
    }

    private boolean isDuplicateKey(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getErrorCode() == 1062
                    && "23000".equals(sql.getSQLState())) return true;
        }
        return false;
    }

    @PostMapping("/deleteUser")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String deleteUser (@RequestParam("userID") long id) {

        userRepository.deleteById(id);
        return "redirect:/adminPanel";

    }
}
