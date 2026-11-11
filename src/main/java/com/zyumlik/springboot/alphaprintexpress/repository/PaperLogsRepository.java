package com.zyumlik.springboot.alphaprintexpress.repository;

import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaperLogsRepository extends JpaRepository<PaperLogs, Long> {
    Optional<PaperLogs> findFirstByOrderByIdAsc();
}
