package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import com.zyumlik.springboot.alphaprintexpress.repository.UserRepository;
import com.zyumlik.springboot.alphaprintexpress.service.LoginService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.sql.SQLIntegrityConstraintViolationException;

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
//        loginService.addUser(user);
        return "add-user";
    }
    @RequestMapping("/saveUser")
    public String saveUser (@Valid @ModelAttribute("user") MyUser user, BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) return "add-user";
        if (userRepository.findByName(user.getName()).isPresent()) {
            model.addAttribute("usernameError", "Пользователь с таким именем уже существует");
            return "add-user";
        }
        user.setRoles("ROLE_USER");
        loginService.addUser(user);
        System.out.println(user);
        return "redirect:/";

    }
}
