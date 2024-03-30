package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfPrinting;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceOfPrintingRepository extends JpaRepository<PriceOfPrinting, Integer> {
}
