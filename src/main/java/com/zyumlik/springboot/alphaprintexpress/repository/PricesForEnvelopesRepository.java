package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PricesForEnvelopes;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PricesForEnvelopesRepository extends JpaRepository<PricesForEnvelopes, Integer> {
}
