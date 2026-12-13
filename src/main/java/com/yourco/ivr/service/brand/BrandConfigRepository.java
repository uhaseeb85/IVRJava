package com.yourco.ivr.service.brand;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.exception.BrandConfigException;
import com.yourco.ivr.validator.ValidationResult;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class BrandConfigRepository {
    private static final Logger log = LoggerFactory.getLogger(BrandConfigRepository.class);
    private final BrandConfigValidator validator;
    private final ObjectMapper mapper;
    private final String configDir;
    private static final String JSON_EXT = ".json";

    public BrandConfigRepository(
            ObjectMapper mapper, String configDir, BrandConfigValidator validator) {
        this.mapper = mapper;
        this.configDir = configDir;
        this.validator = validator;
    }

    public void init() {
        File dir = new File(configDir);
        if (!dir.exists()) {
            dir.mkdirs();
            log.info("Created brand config directory: {}", configDir);
        }
    }

    /** Returns all brand configs found in the config directory, skipping unreadable files. */
    public List<BrandAuthConfig> listAll() {
        List<BrandAuthConfig> result = new ArrayList<>();
        File dir = new File(configDir);
        File[] files = dir.listFiles((d, name) -> name.endsWith(JSON_EXT));
        if (files != null) {
            for (File file : files) {
                try {
                    BrandAuthConfig config = mapper.readValue(file, BrandAuthConfig.class);
                    result.add(config);
                } catch (Exception e) {
                    log.warn("Failed to read brand file: {}", file.getName(), e);
                }
            }
        }
        return result;
    }

    public boolean exists(String brandId) {
        return getBrandFile(brandId).exists();
    }

    public BrandAuthConfig read(String brandId) {
        try {
            return mapper.readValue(getBrandFile(brandId), BrandAuthConfig.class);
        } catch (IOException error) {
            throw new BrandConfigException("Failed to read brand config: " + brandId, error);
        }
    }

    public void save(BrandAuthConfig config) {
        String brandId = config.getBrandId();
        File file = getBrandFile(brandId);
        try {
            Path temporary = Files.createTempFile(file.toPath().getParent(), "brand-", ".tmp");
            try {
                mapper.writerWithDefaultPrettyPrinter().writeValue(temporary.toFile(), config);
                Files.move(
                        temporary,
                        file.toPath(),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            log.info("Saved brand config: {}", brandId);
        } catch (IOException e) {
            throw new BrandConfigException("Failed to save brand config: " + brandId, e);
        }
    }

    public synchronized void delete(String brandId) {
        File file = getBrandFile(brandId);
        if (file.exists()) {
            try {
                Files.delete(file.toPath());
            } catch (IOException e) {
                log.error("Failed to delete brand config file: {}", file.getAbsolutePath());
                throw new BrandConfigException(
                        "Failed to delete brand config file: " + file.getAbsolutePath(), e);
            }
            log.info("Deleted brand config: {}", brandId);
        }
    }

    /** Reads the config directory and returns a map of brandId → config for every valid file. */
    public Map<String, BrandAuthConfig> readValidConfigs() {
        Map<String, BrandAuthConfig> loaded = new HashMap<>();
        File dir = new File(configDir);
        if (!dir.exists()) return loaded;
        File[] files = dir.listFiles((d, name) -> name.endsWith(JSON_EXT));
        if (files != null) {
            for (File file : files) {
                try {
                    BrandAuthConfig config = mapper.readValue(file, BrandAuthConfig.class);
                    ValidationResult validation = validator.validate(config);
                    if (config.getBrandId() == null || !validation.isValid()) {
                        log.warn(
                                "Skipping invalid brand config {} — {}",
                                file.getName(),
                                config.getBrandId() == null
                                        ? "missing brandId"
                                        : validation.getMessage());
                        continue;
                    }
                    loaded.put(config.getBrandId(), config);
                    log.info(
                            "Loaded brand config: {} from {}", config.getBrandId(), file.getName());
                } catch (Exception e) {
                    log.warn("Failed to load brand file: {}", file.getName(), e);
                }
            }
        }
        return loaded;
    }

    private File getBrandFile(String brandId) {
        // Some legacy files use a descriptive filename unrelated to the brand ID.
        File[] candidates = new File(configDir).listFiles((dir, name) -> name.endsWith(JSON_EXT));
        if (candidates != null) {
            for (File candidate : candidates) {
                try {
                    if (brandId.equals(mapper.readTree(candidate).path("brandId").asText()))
                        return candidate;
                } catch (IOException ignored) {
                    // Invalid files are reported by readValidConfigs.
                }
            }
        }
        String sanitized = brandId.replaceAll("[^a-zA-Z0-9_-]", "_").toLowerCase();
        return new File(configDir, sanitized + JSON_EXT);
    }
}
