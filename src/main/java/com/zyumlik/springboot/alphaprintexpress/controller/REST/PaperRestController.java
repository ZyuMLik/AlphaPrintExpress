package com.zyumlik.springboot.alphaprintexpress.controller.REST;


import com.zyumlik.springboot.alphaprintexpress.model.Office;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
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
    @Autowired
    private OfficeService officeService;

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
        Office office = officeService.getOffice(paperUpdate.getOfficePaper().getId());

        PaperLogs paperLogs = paperLogsService.formationOfPaperLog(oldPaper, paperUpdate);
        office.addPaperLogsToOffice(paperLogs);




        oldPaper.setCell(paperUpdate.getCell());
        oldPaper.setName(paperUpdate.getName());
        oldPaper.setDensity(paperUpdate.getDensity());
        oldPaper.setWidth(paperUpdate.getWidth());
        oldPaper.setHeight(paperUpdate.getHeight());
        oldPaper.setSheets(oldPaper.getSheets() + paperUpdate.getSheets());
        oldPaper.setDateOfChanges(new Date());

        office.addPaperToOffice(oldPaper);

        officeService.saveOffice(office);
        //удаляем строчку если логов больше 100
        List<PaperLogs> paperLogsList = paperLogsService.getAllPaperLogs();
        if (paperLogsList.size() > 100) paperLogsService.deletePaperLog(paperLogsList.get(0).getId());

        return oldPaper;
    }

    @GetMapping("/paperLogs")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN', 'ROLE_SUPER_ADMIN')")
    public List<PaperLogs> getPaperLogs() {
        return paperLogsService.getAllPaperLogs();
    }
}
