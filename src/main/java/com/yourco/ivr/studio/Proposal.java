package com.yourco.ivr.studio;

import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.policy.PolicyScenario;
import java.util.*;

public class Proposal {
    public String id, brand, owner, assignee, editor, title, updated;
    public RequestStatus status = RequestStatus.DRAFT;
    public String priority = "Normal";
    public String business, technical, environment;
    public long activatedAt;
    public int base, revision, content, submitted, activated;
    public BrandAuthConfig policy;
    public List<PolicyScenario> scenarios = new ArrayList<>();
    public List<Thread> threads = new ArrayList<>();

    public static class Thread {
        public String id, context, author;
        public int revision;
        public boolean blocking, resolved;
        public List<Reply> replies = new ArrayList<>();
    }

    public static class Reply {
        public String author, date, text;
    }

    public static class Input {
        public Integer revision, version;
        public String title, priority, note, context, thread, assignee;
        public boolean blocking;
        public BrandAuthConfig policy;
        public List<PolicyScenario> scenarios;
    }

    public boolean closed() {
        return Arrays.asList(RequestStatus.LIVE, RequestStatus.REJECTED, RequestStatus.WITHDRAWN)
                .contains(status);
    }

    public boolean blocked() {
        return threads.stream().anyMatch(t -> t.blocking && !t.resolved);
    }
}
