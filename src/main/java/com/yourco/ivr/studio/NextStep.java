package com.yourco.ivr.studio;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public class NextStep {
    public List<ReviewAction> actions;
    public boolean blocked, outdated;
    public int liveVersion;
    public NextRole nextRole;
    public String nextActor, attentionReason;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public String blockingThread;

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<String> pendingReaders;
}
