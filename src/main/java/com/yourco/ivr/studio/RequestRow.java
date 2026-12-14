package com.yourco.ivr.studio;

import com.fasterxml.jackson.annotation.JsonUnwrapped;

public final class RequestRow {
    public final String id, brand, title, priority, updated, owner, assignee;
    public final int revision;
    public final RequestStatus status;
    @JsonUnwrapped public final NextStep nextStep;

    public RequestRow(Proposal request, NextStep nextStep) {
        id = request.id;
        brand = request.brand;
        title = request.title;
        priority = request.priority;
        updated = request.updated;
        owner = request.owner;
        assignee = request.assignee;
        revision = request.revision;
        status = request.status;
        this.nextStep = nextStep;
    }
}
