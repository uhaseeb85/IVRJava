package com.yourco.ivr.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.exception.BrandConfigException;
import com.yourco.ivr.exception.UnknownBrandException;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.risk.RiskFactorCatalog;
import com.yourco.ivr.service.brand.BrandConfigRepository;
import com.yourco.ivr.service.brand.BrandConfigValidator;
import com.yourco.ivr.service.brand.BrandImportService;
import com.yourco.ivr.validator.ValidationResult;
import java.util.List;
import javax.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Serializes registry updates and delegates file, validation and JSON operations. */
@Service
public class BrandService {
    private final BrandRulesRegistry registry;
    private final BrandConfigRepository repository;
    private final BrandConfigValidator validator;
    private final BrandImportService json;

    public BrandService(
            BrandRulesRegistry registry,
            ObjectMapper mapper,
            @Value("${ivr.brands.config-dir:./config/brands}") String configDir,
            RiskFactorCatalog riskFactorCatalog) {
        this.registry = registry;
        this.validator = new BrandConfigValidator(riskFactorCatalog);
        this.repository = new BrandConfigRepository(mapper, configDir, validator);
        this.json = new BrandImportService(mapper);
    }

    @PostConstruct
    public void init() {
        repository.init();
    }

    /** A new workspace must not take an existing ID or a legacy configuration filename. */
    public boolean isAvailable(String brandId) {
        return !registry.contains(brandId)
                && !repository.exists(brandId)
                && listAll().stream().noneMatch(c -> brandId.equalsIgnoreCase(c.getBrandId()));
    }

    /** Runtime readers refresh a validated policy already installed by the publisher. */
    public synchronized void refreshPublished(BrandAuthConfig policy) {
        ValidationResult check = validate(policy);
        if (!check.isValid()) throw new IllegalArgumentException(check.getMessage());
        registry.register(policy);
    }

    public List<BrandAuthConfig> listAll() {
        return repository.listAll();
    }

    public BrandAuthConfig get(String brandId) {
        try {
            return registry.get(brandId);
        } catch (UnknownBrandException missing) {
            if (!repository.exists(brandId)) throw missing;
            BrandAuthConfig config = repository.read(brandId);
            if (!brandId.equals(config.getBrandId())) throw missing;
            ValidationResult validation = validate(config);
            if (!validation.isValid()) {
                throw new BrandConfigException(
                        "Invalid brand config " + brandId + ": " + validation.getMessage());
            }
            registry.register(config);
            return config;
        }
    }

    public synchronized BrandAuthConfig save(BrandAuthConfig config) {
        ValidationResult validation = validate(config);
        if (!validation.isValid()) {
            throw new IllegalArgumentException(validation.getMessage());
        }

        repository.save(config);
        registry.register(config);
        return config;
    }

    /**
     * Sets the brand ID on the config to match the path parameter, then delegates to {@link #save}.
     */
    public BrandAuthConfig update(String brandId, BrandAuthConfig config) {
        config.setBrandId(brandId);
        return save(config);
    }

    /**
     * Deletes the brand config file and removes the brand from the registry.
     *
     * @throws BrandConfigException if the file exists but cannot be deleted
     */
    public synchronized void delete(String brandId) {
        repository.delete(brandId);
        registry.remove(brandId);
    }

    public ValidationResult validate(BrandAuthConfig config) {
        return validator.validate(config);
    }

    public synchronized void loadFromDirectory() {
        registry.replaceAll(repository.readValidConfigs());
    }

    public BrandAuthConfig clone(String sourceBrandId, String newBrandId) {
        if (registry.contains(newBrandId)) {
            throw new IllegalArgumentException("Brand already exists: " + newBrandId);
        }
        return save(json.copy(get(sourceBrandId), newBrandId));
    }

    public String exportAsJson(String brandId) {
        return json.export(get(brandId));
    }

    public BrandAuthConfig importFromJson(String jsonContent) {
        return save(json.parse(jsonContent));
    }
}
