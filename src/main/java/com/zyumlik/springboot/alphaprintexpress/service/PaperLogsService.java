package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import java.time.Instant;
import java.util.List;

public interface PaperLogsService {
    List<PaperLogs> getAllPaperLogs();
    PaperLogs formationOfPaperLog(PaperWriteResult before, PaperWriteResult after, Office office, Instant time);
}
