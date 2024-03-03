package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UserRepository extends JpaRepository<MyUser, Long> {
    Optional<MyUser> findByName (String username);
}
