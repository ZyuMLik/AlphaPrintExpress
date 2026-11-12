package com.zyumlik.springboot.alphaprintexpress;

import com.zyumlik.springboot.alphaprintexpress.controller.PaperCatalogueView;
import com.zyumlik.springboot.alphaprintexpress.service.OfficeService;
import com.zyumlik.springboot.alphaprintexpress.service.PaperService;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@TestComponent
public class PapersV2LabController {
    private static final String PREVIEW = "/lab/papers-v2";
    private static final PaperCatalogueView.Paths PATHS = new PaperCatalogueView.Paths(
            PREVIEW, PREVIEW, PREVIEW, PREVIEW, true);

    private final PaperService paperService;
    private final OfficeService officeService;

    PapersV2LabController(PaperService paperService, OfficeService officeService) {
        this.paperService = paperService;
        this.officeService = officeService;
    }

    @Transactional(readOnly = true)
    @GetMapping(PREVIEW)
    public String preview(@RequestParam MultiValueMap<String, String> params, Model model) {
        var query = PaperCatalogueView.parse(params, null, false);
        var papers = query.officeId() == null ? paperService.getAllPapers()
                : officeService.getOffice(query.officeId()).getPaperList();
        var catalogue = query.ordered(papers);
        PaperCatalogueView.populate(model, query, catalogue, query.matching(catalogue), PATHS, false);
        model.addAttribute("paperNavigationPath", PREVIEW);
        model.addAttribute("paperBrandPath", PREVIEW);
        model.addAttribute("labPreview", true);
        return "papers/v2/index";
    }
}
