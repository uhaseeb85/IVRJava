package com.yourco.ivr;

import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.api.dto.ProcessingEvent;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.Party;
import com.yourco.ivr.domain.SessionPhase;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.partylookup.PartyLookupProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Regression tests for the multi-round disambiguation path: risk signals supplied at start are
 * persisted, then completed with provider signals and applied (level determination + risk cap)
 * only when the token round finally resolves the party.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RiskDisambiguationIntegrationTest {

    private static final String CALLER = "5557777777";

    @Autowired
    private TestRestTemplate rest;

    @MockBean
    private PartyLookupProvider partyLookup;

    @BeforeEach
    void stubTwoParties() {
        when(partyLookup.lookupByAni(CALLER))
            .thenReturn(Arrays.asList(party("P1", "111111", "1985-03-15", "1234"),
                party("P2", "222222", "1990-07-22", "5678")));
    }

    private static Party party(String partyId, String accountNumber, String dob, String ssn) {
        Party party = new Party();
        party.setPartyId(partyId);
        party.setAccountNumber(accountNumber);
        party.setDateOfBirth(dob);
        party.setSsnLast4(ssn);
        party.setActive(true);
        party.setPrimaryAni(true);
        party.getAdditionalAttributes().put("trustId", "GREEN");
        party.getAdditionalAttributes().put("slxScore", "5");
        return party;
    }

    private ResponseEntity<AuthenticateResponse> post(AuthenticateRequest request) {
        return rest.postForEntity("/ivr/authenticate", request, AuthenticateResponse.class);
    }

    private static AuthenticateResponse body(ResponseEntity<AuthenticateResponse> response) {
        AuthenticateResponse body = response.getBody();
        assertThat(body).isNotNull();
        return body;
    }

    private static List<String> logMessages(AuthenticateResponse response) {
        List<ProcessingEvent> log = response.getProcessingLog();
        return log == null ? Collections.emptyList()
            : log.stream().map(ProcessingEvent::getMessage).collect(Collectors.toList());
    }

    /** Starts RISK_DEMO, resolves disambiguation by account number, returns the resolution response. */
    private AuthenticateResponse startAndResolve(java.util.Map<String, String> riskSignals) {
        AuthenticateRequest start = new AuthenticateRequest();
        start.setBrandId("RISK_DEMO");
        start.setCallerId(CALLER);
        start.setRiskSignals(riskSignals);

        AuthenticateResponse disambiguation = body(post(start));
        assertThat(disambiguation.getPhase()).isEqualTo(SessionPhase.DISAMBIGUATION);

        TokenType tokenType = disambiguation.getNextRequiredToken();
        String value = tokenType == TokenType.ACCOUNT_NUMBER ? "111111"
            : tokenType == TokenType.SSN_LAST4 ? "1234"
            : tokenType == TokenType.DATE_OF_BIRTH ? "1985-03-15"
            : "111111";

        AuthenticateRequest token = new AuthenticateRequest();
        token.setSessionId(disambiguation.getSessionId());
        token.setTokenType(tokenType);
        token.setTokenValue(value);

        ResponseEntity<AuthenticateResponse> resolved = post(token);
        assertThat(resolved.getStatusCode()).isEqualTo(HttpStatus.OK);
        AuthenticateResponse body = body(resolved);
        assertThat(body.getPhase()).isEqualTo(SessionPhase.AUTHENTICATING);
        assertThat(body.getMatchedPartyId()).isEqualTo("P1");
        return body;
    }

    @Test
    void disambiguationPromptCarriesRequestSuppliedSignals() {
        AuthenticateRequest start = new AuthenticateRequest();
        start.setBrandId("RISK_DEMO");
        start.setCallerId(CALLER);
        start.setRiskSignals(Collections.singletonMap("DEVICE_TRUST", "HIGH"));

        AuthenticateResponse disambiguation = body(post(start));

        assertThat(disambiguation.getPhase()).isEqualTo(SessionPhase.DISAMBIGUATION);
        // Signals supplied at start are validated, persisted, and visible while the party
        // is still being disambiguated (provider signals are only added once it is known).
        assertThat(disambiguation.getRiskProfile()).containsEntry("DEVICE_TRUST", "HIGH");
    }

    @Test
    void requestRiskSignalsSurviveDisambiguationAndUnlockElevated() {
        AuthenticateResponse resolved = startAndResolve(
            Collections.singletonMap("DEVICE_TRUST", "HIGH"));

        assertThat(resolved.getTargetLevel()).isEqualTo(AuthLevel.ELEVATED);
        assertThat(resolved.getRiskProfile()).containsEntry("DEVICE_TRUST", "HIGH")
            .containsEntry("TRUST_ID", "GREEN")
            .containsEntry("SLX_SCORE", "5");
        assertThat(logMessages(resolved))
            .anyMatch(m -> m.contains("Risk profile:"))
            .anyMatch(m -> m.contains("Level determined: ELEVATED"));
    }

    @Test
    void withoutDeviceTrustDisambiguationResolvesToCappedStandard() {
        AuthenticateResponse resolved = startAndResolve(null);

        assertThat(resolved.getTargetLevel()).isEqualTo(AuthLevel.STANDARD);
        assertThat(resolved.getRiskProfile()).containsEntry("DEVICE_TRUST", "LOW");
        assertThat(logMessages(resolved))
            .anyMatch(m -> m.contains("Risk policy: capped ELEVATED")
                && m.contains("DEVICE_TRUST EQUALS HIGH"));
    }
}
