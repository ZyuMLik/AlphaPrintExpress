package com.zyumlik.springboot.alphaprintexpress.service;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;

import java.util.List;

public interface PaperLogsService {
    public List<PaperLogs> getAllPaperLogs();
    public PaperLogs formationOfPaperLog(Paper paperOld, Paper paperUpdate);
    public PaperLogs getPaperLog(long id);
    public void deletePaperLog(long id);
}
