package com.yourco.ivr.service.brand;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.exception.BrandConfigException;
import java.io.IOException;

public final class BrandImportService {
    private final ObjectMapper mapper;

    public BrandImportService(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public BrandAuthConfig copy(BrandAuthConfig source, String newBrandId) {
        BrandAuthConfig clone =
                mapper.convertValue(mapper.valueToTree(source), BrandAuthConfig.class);
        clone.setBrandId(newBrandId);
        return clone;
    }

    public String export(BrandAuthConfig config) {
        String brandId = config.getBrandId();
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(config);
        } catch (IOException e) {
            throw new BrandConfigException("Failed to serialize brand config: " + brandId, e);
        }
    }

    public BrandAuthConfig parse(String jsonContent) {
        try {
            BrandAuthConfig config = mapper.readValue(jsonContent, BrandAuthConfig.class);
            return config;
        } catch (IOException e) {
            throw new IllegalArgumentException(
                    "Failed to parse brand config JSON: " + e.getMessage(), e);
        }
    }
}
