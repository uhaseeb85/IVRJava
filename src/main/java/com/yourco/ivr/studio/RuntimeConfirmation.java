package com.yourco.ivr.studio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.registry.BrandRulesRegistry;
import com.yourco.ivr.service.BrandService;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Optional runtime readers share a trusted brand directory with a single publisher. */
@Service
@Slf4j
public class RuntimeConfirmation {
    private final BrandService brands;
    private final BrandRulesRegistry registry;
    private final ObjectMapper mapper;
    private final String reader, environment;
    private final List<String> expected;
    private final Path receipts;

    public RuntimeConfirmation(
            BrandService brands,
            BrandRulesRegistry registry,
            ObjectMapper mapper,
            @Value("${ivr.brands.config-dir}") String folder,
            @Value("${studio.reader-id:}") String reader,
            @Value("${studio.expected-readers:}") String expected,
            @Value("${studio.environment:Local}") String environment) {
        this.brands = brands;
        this.registry = registry;
        this.mapper = mapper;
        this.reader = reader.trim();
        this.environment = environment;
        this.expected =
                Arrays.stream(expected.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .distinct()
                        .collect(Collectors.toList());
        if ((!this.reader.isEmpty() && !valid(this.reader))
                || !this.expected.stream().allMatch(this::valid))
            throw new IllegalArgumentException("Invalid Studio runtime name.");
        receipts = Paths.get(folder, ".studio-readers");
    }

    private boolean valid(String id) {
        return id.matches("[A-Za-z0-9_-]{1,80}");
    }

    public boolean readerOnly() {
        return !reader.isEmpty();
    }

    private String fingerprint(BrandAuthConfig policy) throws Exception {
        byte[] data =
                mapper.writer()
                        .with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                        .writeValueAsBytes(policy);
        return Base64.getEncoder()
                .encodeToString(MessageDigest.getInstance("SHA-256").digest(data));
    }

    @Scheduled(fixedDelay = 5000)
    public void refresh() {
        if (!readerOnly()) return;
        try {
            Properties report = new Properties();
            report.setProperty("environment", environment);
            for (BrandAuthConfig policy : brands.listAll()) {
                if (!brands.validate(policy).isValid()) continue;
                String id = policy.getBrandId();
                if (!registry.contains(id) || !registry.get(id).equals(policy))
                    brands.refreshPublished(policy);
                report.setProperty("brand." + id, fingerprint(registry.get(id)));
            }
            report.setProperty("observed", Long.toString(System.currentTimeMillis()));
            Files.createDirectories(receipts);
            Path tmp = Files.createTempFile(receipts, reader, ".tmp");
            try {
                try (OutputStream out = Files.newOutputStream(tmp)) {
                    report.store(out, null);
                }
                Files.move(
                        tmp,
                        receipts.resolve(reader + ".properties"),
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (Exception e) {
            log.warn("Could not confirm runtime {}. Check the shared brand directory.", reader);
        }
    }

    public List<String> pending(BrandAuthConfig policy, long since) {
        List<String> waiting = new ArrayList<>();
        for (String id : expected) {
            try (InputStream in = Files.newInputStream(receipts.resolve(id + ".properties"))) {
                Properties report = new Properties();
                report.load(in);
                long when = Long.parseLong(report.getProperty("observed"));
                long age = System.currentTimeMillis() - when;
                if (age >= 0
                        && age < 30000
                        && when >= since
                        && environment.equals(report.getProperty("environment"))
                        && fingerprint(policy)
                                .equals(report.getProperty("brand." + policy.getBrandId())))
                    continue;
            } catch (Exception missing) {
                /* An unreadable or missing receipt never confirms a release. */
            }
            waiting.add(id);
        }
        return waiting;
    }
}
