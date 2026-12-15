package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PriceOfLaminationAgency;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PriceOfLaminationAgencyRepository extends JpaRepository<PriceOfLaminationAgency, Integer> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select row from PriceOfLaminationAgency row where row.id = :id")
    Optional<PriceOfLaminationAgency> findByIdForUpdate(@Param("id") int id);
}
