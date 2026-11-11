package com.zyumlik.springboot.alphaprintexpress.controller.REST;

import com.zyumlik.springboot.alphaprintexpress.dto.PaperUpdateRequest;
import com.zyumlik.springboot.alphaprintexpress.dto.PaperWriteResult;
import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.model.PaperLogs;
import com.zyumlik.springboot.alphaprintexpress.service.PaperLogsService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperWriteService;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class PaperRestController {
    private final PaperService paperService;
    private final PaperLogsService paperLogsService;
    private final PaperWriteService paperWriteService;

    public PaperRestController(PaperService paperService, PaperLogsService paperLogsService,
                               PaperWriteService paperWriteService) {
        this.paperService = paperService;
        this.paperLogsService = paperLogsService;
        this.paperWriteService = paperWriteService;
    }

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
    public PaperWriteResult savePaper(@Valid @RequestBody PaperUpdateRequest request) {
        return paperWriteService.update(request.id(), request.fields(), request.sheets());
    }

    @GetMapping("/paperLogs")
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN', 'ROLE_SUPER_ADMIN')")
    public List<PaperLogs> getPaperLogs() {
        return paperLogsService.getAllPaperLogs();
    }
}
