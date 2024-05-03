package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLIntegrityConstraintViolationException;
import java.util.List;

@Controller
public class LoginController {

    @Autowired
    private LoginService loginService;
    @Autowired
    private UserRepository userRepository;

    @RequestMapping("/addUser")
    public String addUser (Model model) {
        MyUser user = new MyUser();
        model.addAttribute("user", user);
        model.addAttribute("usernameError", "");
//        loginService.addUser(user);
        return "adminPanel/add-user";
    }
    @PostMapping("/saveUser")
    public String saveUser (@Valid @ModelAttribute("user") MyUser user, BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) return "adminPanel/add-user";
        if (userRepository.findByName(user.getName()).isPresent()) {
            model.addAttribute("usernameError", "Пользователь с таким именем уже существует");
            return "adminPanel/add-user";
        }
        user.setRoles("ROLE_USER");
        loginService.addUser(user);
        return "redirect:/";

    }

    @RequestMapping("/adminPanel")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String adminPanel (Model model) {
        List<MyUser> userList = userRepository.findAll();
        model.addAttribute("userList", userList);

        return "adminPanel/admin-panel";
    }

    @RequestMapping("/userEditing")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String userEditing(@RequestParam long userID, Model model) {

        model.addAttribute("user", userRepository.getReferenceById(userID));
        model.addAttribute("usernameError", "");
        return "adminPanel/user-editing";
    }

    @PostMapping("/saveEditUser")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String saveEditUser (@Valid @ModelAttribute("user") MyUser user, BindingResult bindingResult, Model model) {

        if (bindingResult.hasErrors()) return "adminPanel/user-editing";
        if (userRepository.findByName(user.getName()).isPresent()
                && userRepository.findByName(user.getName()).get().getId() != user.getId()) {
            model.addAttribute("usernameError", "Пользователь с таким именем уже существует");
            return "adminPanel/user-editing";
        }

        userRepository.save(user);
        return "redirect:/adminPanel";

    }

    @PostMapping("/deleteUser")
    @PreAuthorize("hasAuthority('ROLE_SUPER_ADMIN')")
    public String deleteUser (@RequestParam("userID") long id) {

        userRepository.deleteById(id);
        return "redirect:/adminPanel";

    }
}
