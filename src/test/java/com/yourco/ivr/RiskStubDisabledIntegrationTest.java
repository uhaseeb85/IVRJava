package com.yourco.ivr;

import com.yourco.ivr.api.dto.AuthenticateRequest;
import com.yourco.ivr.api.dto.AuthenticateResponse;
import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.SessionStatus;
import com.yourco.ivr.partylookup.StubPartyLookupProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the production configuration where the stub risk provider is disabled
 * ({@code ivr.risk.stub-enabled=false}) and no real provider is wired.
 *
 * <p>The engine must fail closed: built-in defaults apply (TRUST_ID=RED), so a caller that the
 * stub would have marked GREEN is capped to the level whose risk requirements hold, and a factor
 * without a default (ANI_MATCH) stays absent and satisfies nothing.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "ivr.risk.stub-enabled=false")
class RiskStubDisabledIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    private static AuthenticateResponse body(ResponseEntity<AuthenticateResponse> response) {
        AuthenticateResponse body = response.getBody();
        assertThat(body).isNotNull();
        return body;
    }

    @Test
    void withoutProviderSignalsDefaultsFailClosed() {
        AuthenticateRequest start = new AuthenticateRequest();
        start.setBrandId("RISK_DEMO");
        start.setCallerId(StubPartyLookupProvider.TRUSTED_ANI);

        ResponseEntity<AuthenticateResponse> response =
            rest.postForEntity("/ivr/authenticate", start, AuthenticateResponse.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        AuthenticateResponse body = body(response);
        assertThat(body.getRiskProfile()).containsEntry("TRUST_ID", "RED")
            .containsEntry("SLX_SCORE", "0")
            .containsEntry("DEVICE_TRUST", "LOW")
            .doesNotContainKey("ANI_MATCH");
        assertThat(body.getTargetLevel()).isEqualTo(AuthLevel.BASIC);
        assertThat(body.getStatus()).isEqualTo(SessionStatus.COLLECTING);
    }
}
