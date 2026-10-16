package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLamination;
import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PriceOfLaminationAgencyRepository extends JpaRepository<PriceOfLaminationAgency, Integer> {
}
