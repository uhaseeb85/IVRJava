package com.yourco.ivr.policy;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import lombok.Data;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** The document saved with optimistic concurrency for one brand. */
@Data
public class PolicyWorkspace {
    public enum Stage { PUBLISHED, DRAFT, IN_REVIEW, APPROVED, PUBLISHING }
    public enum Action { SAVE, SUBMIT, RETURN, APPROVE, PUBLISH, DISCARD, RESTORE }

    private int revision;
    private Stage stage = Stage.PUBLISHED;
    private BrandAuthConfig draft;
    private List<PolicyScenario> scenarios = new ArrayList<>();
    private List<Version> versions = new ArrayList<>();
    private List<Event> events = new ArrayList<>();
    private boolean outdated;
    private String activatingRequest;

    public Version latest() {
        return versions.get(versions.size() - 1);
    }

    @Data
    public static class Version {
        private String requestId;
        private int number;
        private String date;
        private BrandAuthConfig policy;
        private List<PolicyScenario> scenarios;
    }

    @Data
    public static class Event {
        private String date = Instant.now().toString();
        private String action;
        private String reviewer;
        private String note;
        private int version;
    }

    @Data
    public static class Change {
        private Integer revision;
        private BrandAuthConfig policy;
        private List<PolicyScenario> scenarios;
        private String reviewer;
        private String note;
        private int version;
    }
}
