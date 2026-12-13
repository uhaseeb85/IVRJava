package com.yourco.ivr.api.dto;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.SessionPhase;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.domain.TokenType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Schema(description = "Response returned by all IVR authentication endpoints")
public class AuthenticateResponse {
    @Schema(description = "Unique session identifier")
    private String sessionId;

    @Schema(description = "Current session status")
    private SessionStatus status;

    @Schema(description = "Highest auth level achieved so far")
    private AuthLevel currentLevel;

    @Schema(description = "Auth level the session is trying to reach")
    private AuthLevel targetLevel;

    @Schema(description = "Next token type the caller needs to provide (null when AUTHENTICATED or FAILED)")
    private TokenType nextRequiredToken;

    @Schema(description = "Remaining retry attempts for the current token")
    private Integer remainingAttempts;

    @Schema(description = "Human-readable IVR prompt text")
    private String prompt;

    @Schema(description = "When locked, the time until which the session is locked")
    private Instant lockedUntil;

    @Schema(description = "List of token types the client is allowed to submit at this step (includes the nextRequiredToken plus any backup alternatives)")
    private List<TokenType> acceptedTokens;

    @Schema(description = "Current session phase (DISAMBIGUATION or AUTHENTICATING)")
    private SessionPhase phase;

    @Schema(description = "ID of the matched party once disambiguation resolves (null otherwise)")
    private String matchedPartyId;

    @Schema(description = "Risk signals resolved for this session (factor code → value), "
        + "e.g. TRUST_ID=GREEN, SLX_SCORE=4, ANI_MATCH=MATCH, plus any brand-declared factors. "
        + "Absent factors never satisfy a policy condition. Risk values are classifications, not credentials.")
    private Map<String, String> riskProfile;

    @Schema(description = "Step-by-step processing log (only present on token-submission requests). "
        + "Shows validation outcome, backup resolution, attempt counts, and path transitions. "
        + "Token values are never included.")
    private List<ProcessingEvent> processingLog;

    public static AuthenticateResponse fromSession(IvrSession session) {
        return AuthenticateResponse.builder()
            .sessionId(session.getSessionId())
            .status(session.getStatus())
            .phase(session.getPhase())
            .currentLevel(session.getCurrentLevel())
            .targetLevel(session.getTargetLevel())
            .matchedPartyId(session.getMatchedParty() != null
                ? session.getMatchedParty().getPartyId() : null)
            .riskProfile(session.getRiskProfile() != null
                ? session.getRiskProfile().asMap() : null)
            .build();
    }
}
