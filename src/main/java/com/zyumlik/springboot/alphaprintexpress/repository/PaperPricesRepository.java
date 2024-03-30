package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PaperPrices;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaperPricesRepository extends JpaRepository<PaperPrices, Integer> {
}
