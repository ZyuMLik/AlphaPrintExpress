package com.zyumlik.springboot.alphaprintexpress.controller.REST;


import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api")
public class PaperRestController {

    @Autowired
    private PaperService paperService;
    @Autowired
    private PaperLogsService paperLogsService;

    @GetMapping("/papers")
    public List<Paper> getAllPapers() {
        return paperService.getAllPapers();
    }

    @GetMapping("/papers/{id}")
    public Paper getPaper(@PathVariable int id) {
        return paperService.getPaper(id);
    }

    @PutMapping("/papers")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public Paper savePaper(@RequestBody Paper paperUpdate) {

        Paper oldPaper = paperService.getPaper(paperUpdate.getId());

        paperLogsService.savePaperLog(oldPaper, paperUpdate);

        oldPaper.setCell(paperUpdate.getCell());
        oldPaper.setName(paperUpdate.getName());
        oldPaper.setDensity(paperUpdate.getDensity());
        oldPaper.setWidth(paperUpdate.getWidth());
        oldPaper.setHeight(paperUpdate.getHeight());
        oldPaper.setSheets(oldPaper.getSheets() + paperUpdate.getSheets());
        oldPaper.setDateOfChanges(new Date());

        paperService.savePaper(oldPaper);

        return oldPaper;
    }

    @GetMapping("/paperLogs")
    public List<PaperLogs> getPaperLogs() {
        return paperLogsService.getAllPaperLogs();
    }
}
