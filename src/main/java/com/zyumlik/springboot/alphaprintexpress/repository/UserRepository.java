package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.MyUser;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<MyUser, Long> {
    Optional<MyUser> findByName (String username);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select u from MyUser u where u.id = :id")
    Optional<MyUser> findForUpdate(@Param("id") int id);
}
