package com.yourco.ivr.api;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.service.BrandService;
import com.yourco.ivr.service.PathSimulator;
import io.swagger.v3.oas.annotations.Operation;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/brands/{brandId}/path-simulation")
@RequiredArgsConstructor
public class PathSimulationController {

    private final BrandService brands;
    private final PathSimulator simulator;

    @PostMapping
    @Operation(summary = "Run a synthetic scenario for every configured path at the selected level")
    public PathSimulator.Result simulate(@PathVariable String brandId, @RequestBody Input input) {
        return simulator.simulate(brands.get(brandId), input.getTargetLevel(), input.getRiskSignals());
    }

    @Data
    public static class Input {
        private AuthLevel targetLevel;
        private Map<String, String> riskSignals;
    }
}
