package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceOfLaminationRepository extends JpaRepository<PriceOfLamination, Integer> {
}
