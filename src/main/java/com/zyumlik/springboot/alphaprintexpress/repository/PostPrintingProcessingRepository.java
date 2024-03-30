package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PostPrintingProcessing;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostPrintingProcessingRepository extends JpaRepository<PostPrintingProcessing, Integer> {
}
