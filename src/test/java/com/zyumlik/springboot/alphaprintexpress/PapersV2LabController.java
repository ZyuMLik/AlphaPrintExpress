package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.model.Paper;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import java.util.Comparator;
import java.util.List;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
@TestComponent
public class PapersV2LabController {
    private final PaperService paperService;
    private final OfficeService officeService;

    PapersV2LabController(PaperService paperService, OfficeService officeService) {
        this.paperService = paperService;
        this.officeService = officeService;
    }

    @Transactional(readOnly = true)
    @GetMapping("/lab/papers-v2")
    public String preview(@RequestParam(required = false) Integer officeId, Model model) {
        List<Paper> papers;
        if (officeId == null) {
            papers = paperService.getAllPapers();
        } else if (officeId == 1 || officeId == 2) {
            papers = officeService.getOffice(officeId).getPaperList();
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown paper office");
        }

        model.addAttribute("allPapers", papers.stream()
                .sorted(Comparator.comparing(Paper::getDateOfChanges,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList());
        model.addAttribute("activeOfficeId", officeId);
        model.addAttribute("labPreview", true);
        return "papers/v2/index";
    }
}
