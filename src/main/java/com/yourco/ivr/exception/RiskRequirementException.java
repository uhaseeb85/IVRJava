package com.yourco.ivr.exception;

import com.yourco.ivr.domain.AuthLevel;

/**
 * Thrown when an explicit escalation request is not permitted by the brand's risk policy —
 * either the target level's risk requirements fail, or risk allows only a lower level.
 *
 * <p>Mapped to HTTP 403 {@code RISK_REQUIREMENT_NOT_MET} by
 * {@link com.yourco.ivr.api.IvrExceptionHandler}. Automatic level determination never throws
 * this: it caps the target level instead (see {@link com.yourco.ivr.risk.RiskPolicyEngine}).
 */
public class RiskRequirementException extends RuntimeException {

    private final AuthLevel requestedLevel;

    public RiskRequirementException(AuthLevel requestedLevel, String message) {
        super(message);
        this.requestedLevel = requestedLevel;
    }

    public AuthLevel getRequestedLevel() {
        return requestedLevel;
    }
}
