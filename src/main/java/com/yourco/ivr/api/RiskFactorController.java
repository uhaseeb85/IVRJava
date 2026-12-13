package com.yourco.ivr.api;

import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.service.BrandService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Exposes the risk-factor catalog so clients and the admin console can discover which factors
 * exist, their value domains, and their defaults.
 *
 * <p>Without {@code brandId} the three built-in factors are returned. With {@code brandId} the
 * brand's declared factors (from {@code risk.factors}) are appended.
 */
@RestController
@RequestMapping("/api/risk-factors")
@Tag(name = "Risk Factors", description = "Catalog of built-in and brand-declared risk factors")
public class RiskFactorController {

    private final RiskFactorCatalog catalog;
    private final BrandService brandService;

    public RiskFactorController(RiskFactorCatalog catalog, BrandService brandService) {
        this.catalog = catalog;
        this.brandService = brandService;
    }

    @GetMapping
    @Operation(summary = "List risk factors",
        description = "Returns the built-in risk factors (TRUST_ID, SLX_SCORE, ANI_MATCH) plus, "
            + "when brandId is supplied, the factors that brand declares in risk.factors.")
    public ResponseEntity<List<RiskFactorDefinition>> list(
            @Parameter(description = "Optional brand ID whose custom factors should be included")
            @RequestParam(required = false) String brandId) {
        if (brandId == null || brandId.trim().isEmpty()) {
            return ResponseEntity.ok(catalog.builtIns());
        }
        return ResponseEntity.ok(catalog.forBrand(brandService.get(brandId)));
    }
}
