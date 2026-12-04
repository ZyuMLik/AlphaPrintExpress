package com.zyumlik.springboot.alphaprintexpress.calculator.v2.web;

import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorAccessPolicy;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySnapshot;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.CalculatorTechnologySource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.PaperPositionSource;
import com.zyumlik.springboot.alphaprintexpress.calculator.v2.application.ReferenceDataUnavailable;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Optional;

@RestController
@RequestMapping(produces = MediaType.APPLICATION_JSON_VALUE)
public class CalculatorReferenceController {
    public static final String PAPER_POSITIONS_PATH = "/api/calculator/v2/paper-positions";
    public static final String CAPABILITIES_PATH = "/api/calculator/v2/capabilities";

    private final PaperPositionSource paper;
    private final CalculatorTechnologySource technology;
    private final CalculatorAccessPolicy policy;
    private final PaperPositionsMapper papers = new PaperPositionsMapper();
    private final CapabilitiesMapper capabilities = new CapabilitiesMapper();

    public CalculatorReferenceController(PaperPositionSource paper, CalculatorTechnologySource technology,
                                         CalculatorAccessPolicy policy) {
        this.paper = paper;
        this.technology = technology;
        this.policy = policy;
    }

    @GetMapping(PAPER_POSITIONS_PATH)
    public ResponseEntity<PaperPositionsDto> paperPositions() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(papers.map(paper.read()));
    }

    @GetMapping(CAPABILITIES_PATH)
    public ResponseEntity<CapabilitiesDto> capabilities(HttpServletRequest request) {
        var snapshot = technologySnapshot();
        var principal = Optional.ofNullable(request.getUserPrincipal());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(capabilities.map(snapshot, policy, principal));
    }

    private CalculatorTechnologySnapshot technologySnapshot() {
        CalculatorTechnologySnapshot snapshot;
        try {
            snapshot = technology.snapshot();
        } catch (DataAccessException | PersistenceException | TransactionException failure) {
            throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.TECHNOLOGY);
        }
        if (snapshot == null) {
            throw new ReferenceDataUnavailable(ReferenceDataUnavailable.Source.TECHNOLOGY);
        }
        return snapshot;
    }
}
