package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.Office;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OfficeRepository extends JpaRepository<Office, Integer> {
}
