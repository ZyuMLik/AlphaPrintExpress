package com.zyumlik.springboot.alphaprintexpress.controller;

import com.zyumlik.springboot.alphaprintexpress.model.*;
import com.zyumlik.springboot.alphaprintexpress.service.PricesService.PricesService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

@Controller
public class PricesController {

    @Autowired
    private PricesService<PriceOfPrinting> printingPricesService;

    @Autowired
    private PricesService<PaperPrices> paperPricesService;

    @Autowired
    private PricesService<PricesForEnvelopes> envelopesPricesService;

    @Value("${ape.prices.envelopes.enabled:false}")
    private boolean envelopesEnabled;

    @Autowired
    private PricesService<PriceOfLamination> laminationPricesService;

    @Autowired
    private PricesService<PriceOfLaminationAgency> laminationAgencyPricesService;

    @Autowired
    private PricesService<PostPrintingProcessing> postPrintingProcessingPricesService;

    @RequestMapping("/prices")
    public String prices(Model model) {

        List<PriceOfPrinting> priceOfPrintings = printingPricesService.getAllPrice();
        List<PaperPrices> paperPrices = paperPricesService.getAllPrice();
        List<PriceOfLamination> priceOfLaminations = laminationPricesService.getAllPrice();
        List<PriceOfLaminationAgency> priceOfLaminationAgency = laminationAgencyPricesService.getAllPrice();
        List<PostPrintingProcessing> postPrintingProcessings = postPrintingProcessingPricesService.getAllPrice();

        model.addAttribute("allPaperPricesLeft", paperPrices.subList(0, paperPrices.size()/2));
        model.addAttribute("allPaperPricesRight"
                , paperPrices.subList(paperPrices.size()/2, paperPrices.size()));
        model.addAttribute("allPriceOfPrinting", priceOfPrintings);
        model.addAttribute("envelopesEnabled", envelopesEnabled);
        if (envelopesEnabled) {
            model.addAttribute("allPricesForEnvelopes", envelopesPricesService.getAllPrice());
        }
        model.addAttribute("allPriceOfLaminations", priceOfLaminations);
        model.addAttribute("allPriceOfLaminationsAgency", priceOfLaminationAgency);
        model.addAttribute("allPostPrintingProcessingsLeft"
                , postPrintingProcessings.subList(0, postPrintingProcessings.size()/2));
        model.addAttribute("allPostPrintingProcessingsRight"
                , postPrintingProcessings.subList(postPrintingProcessings.size()/2, postPrintingProcessings.size()));

        return "prices/prices";
    }
    @RequestMapping("/priceOfPrintingEditing")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String priceOfPrintingEditing(@RequestParam int priceID, Model model) {
        model.addAttribute("priceOfPrinting", printingPricesService.getPrice(priceID));
        return "prices/price-of-printing-editing";
    }

    @PostMapping("/priceOfPrintingEditingSave")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String priceOfPrintingEditingSave(@Valid @ModelAttribute("priceOfPrinting") PriceOfPrinting priceOfPrinting,
                                             BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("title", "Ошибка сохранения ");
            return "prices/price-of-printing-editing";
        }
        printingPricesService.savePrice(priceOfPrinting);
        return "redirect:prices";
    }

    @RequestMapping("/paperPricesEditing")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String paperPricesEditing(@RequestParam int priceID, Model model) {
        model.addAttribute("paperPrices", paperPricesService.getPrice(priceID));
        model.addAttribute("title", "Изменение цены на ");
        return "prices/paper-prices-editing";
    }

    @RequestMapping("/addPaperPrices")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addPaperPrices(Model model) {
        PaperPrices paperPrices = new PaperPrices();
        paperPrices.setFormat("SRA3");

        model.addAttribute("paperPrices", paperPrices);
        model.addAttribute("title", "Добавление новой цены на бумагу");
        return "prices/paper-prices-editing";
    }

    @PostMapping("/paperPricesEditingSave")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String paperPricesEditingSave(@Valid @ModelAttribute("paperPrices") PaperPrices paperPrices,
                                             BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("title", "Ошибка сохранения ");
            return "prices/paper-prices-editing";
        }
        paperPricesService.savePrice(paperPrices);
        return "redirect:prices";
    }

    @RequestMapping("/pricesForEnvelopesEditing")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String pricesForEnvelopesEditing(@RequestParam int priceID, Model model) {
        model.addAttribute("pricesForEnvelopes", envelopesPricesService.getPrice(priceID));
        model.addAttribute("title", "Изменение цены на ");
        return "prices/prices-for-envelopes-editing";
    }

    @RequestMapping("/addPricesForEnvelopes")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addPricesForEnvelopes(Model model) {
        PricesForEnvelopes pricesForEnvelopes = new PricesForEnvelopes();
        pricesForEnvelopes.setDensity(80);

        model.addAttribute("pricesForEnvelopes", pricesForEnvelopes);
        model.addAttribute("title", "Добавление новой цены на конверты");
        return "prices/prices-for-envelopes-editing";
    }

    @PostMapping("/pricesForEnvelopesSave")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String pricesForEnvelopesSave(@Valid @ModelAttribute("pricesForEnvelopes") PricesForEnvelopes pricesForEnvelopes,
                                         BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("title", "Ошибка сохранения ");
            return "prices/prices-for-envelopes-editing";
        }
        envelopesPricesService.savePrice(pricesForEnvelopes);
        return "redirect:prices";
    }

    @RequestMapping("/priceOfLaminationEditing")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String priceOfLaminationEditing(@RequestParam int priceID, Model model) {
        model.addAttribute("priceOfLamination", laminationPricesService.getPrice(priceID));
        model.addAttribute("title", "Изменение цены на ");
        return "prices/price-of-lamination-editing";
    }

    @RequestMapping("/addPriceOfLamination")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addPriceOfLamination(Model model) {
        PriceOfLamination priceOfLamination = new PriceOfLamination();

        model.addAttribute("priceOfLamination", priceOfLamination);
        model.addAttribute("title", "Добавление новой цены на ламинацию");
        return "prices/price-of-lamination-editing";
    }

    @PostMapping("/priceOfLaminationSave")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String priceOfLaminationSave(@Valid @ModelAttribute("priceOfLamination") PriceOfLamination priceOfLamination,
                                         BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("title", "Ошибка сохранения ");
            return "prices/price-of-lamination-editing";
        }
        laminationPricesService.savePrice(priceOfLamination);
        return "redirect:prices";
    }

    @RequestMapping("/postPrintingProcessingPricesEditing")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String postPrintingProcessingPricesEditing(@RequestParam int priceID, Model model) {
        model.addAttribute("postPrintingProcessingPrices", postPrintingProcessingPricesService.getPrice(priceID));
        model.addAttribute("title", "Изменение цены на ");
        return "prices/post-printing-processing-prices-editing";
    }


    @RequestMapping("/addPostPrintingProcessingPrices")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String addPostPrintingProcessingPrices(Model model) {
        PostPrintingProcessing postPrintingProcessing = new PostPrintingProcessing();
        postPrintingProcessing.setServiceType("руб./шт");

        model.addAttribute("postPrintingProcessingPrices", postPrintingProcessing);
        model.addAttribute("title", "Добавление новой цены на бумагу");
        return "prices/post-printing-processing-prices-editing";
    }

    @PostMapping("/postPrintingProcessingPricesEditingSave")
    @PreAuthorize("hasAuthority('ROLE_ADMIN')")
    public String postPrintingProcessingPricesEditingSave(@Valid @ModelAttribute("postPrintingProcessingPrices") PostPrintingProcessing postPrintingProcessing,
                                         BindingResult bindingResult, Model model) {
        if (bindingResult.hasErrors()) {
            model.addAttribute("title", "Ошибка сохранения ");
            return "prices/post-printing-processing-prices-editing";
        }
        postPrintingProcessingPricesService.savePrice(postPrintingProcessing);
        return "redirect:prices";
    }
}
