package com.yourco.ivr.risk;

import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.Party;
import com.yourco.ivr.domain.RiskProfile;
import com.yourco.ivr.domain.RiskSignalSource;
import com.yourco.ivr.domain.config.BrandAuthConfig;
import com.yourco.ivr.domain.config.RiskFactorDefinition;
import com.yourco.ivr.domain.config.RiskPolicyConfig;
import com.yourco.ivr.domain.config.RiskValueType;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit tests for {@link RiskProfileService}: precedence (request → provider → default),
 * value canonicalisation/validation, provider resilience, and the request-only profile used
 * to carry signals across multi-round disambiguation.
 */
class RiskProfileServiceTest {

    private final RiskFactorCatalog catalog = new RiskFactorCatalog();

    private static BrandAuthConfig configWithDeviceTrust() {
        RiskFactorDefinition device = new RiskFactorDefinition();
        device.setCode("DEVICE_TRUST");
        device.setValueType(RiskValueType.ENUMERATED);
        device.setAllowedValues(Arrays.asList("LOW", "HIGH"));
        device.setDefaultValue("LOW");

        RiskPolicyConfig risk = new RiskPolicyConfig();
        risk.setFactors(Collections.singletonList(device));

        BrandAuthConfig config = new BrandAuthConfig();
        config.setBrandId("RISK_UNIT");
        config.setRisk(risk);
        return config;
    }

    private static IvrSession session() {
        Party party = new Party();
        party.setPartyId("P1");
        party.setPrimaryAni(true);
        IvrSession session = new IvrSession();
        session.setSessionId("S1");
        session.setBrandId("RISK_UNIT");
        session.setCallerId("5551234567");
        session.setMatchedParty(party);
        return session;
    }

    private static RiskSignalProvider provider(Map<String, String> signals) {
        return context -> signals;
    }

    @Test
    void requestSignalsOverrideProviderValues() {
        RiskProfileService service = new RiskProfileService(catalog,
            Collections.singletonList(provider(Collections.singletonMap("TRUST_ID", "GREEN"))));

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("TRUST_ID", "RED"));

        assertThat(profile.value("TRUST_ID")).isEqualTo("RED");
        assertThat(profile.source("TRUST_ID")).isEqualTo(RiskSignalSource.REQUEST);
    }

    @Test
    void defaultsFillFactorsNoOneSupplied() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(), null);

        assertThat(profile.value("TRUST_ID")).isEqualTo("RED");       // fail-closed default
        assertThat(profile.value("SLX_SCORE")).isEqualTo("0");
        assertThat(profile.value("DEVICE_TRUST")).isEqualTo("LOW");   // brand-declared default
        assertThat(profile.value("ANI_MATCH")).isNull();              // no default, absent
        assertThat(profile.source("TRUST_ID")).isEqualTo(RiskSignalSource.DEFAULT);
    }

    @Test
    void providerSignalsBeatDefaults() {
        Map<String, String> signals = new HashMap<>();
        signals.put("TRUST_ID", "GREEN");
        signals.put("SLX_SCORE", "4");
        RiskProfileService service = new RiskProfileService(catalog,
            Collections.singletonList(provider(signals)));

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(), null);

        assertThat(profile.value("TRUST_ID")).isEqualTo("GREEN");
        assertThat(profile.source("TRUST_ID")).isEqualTo(RiskSignalSource.PROVIDER);
        assertThat(profile.value("SLX_SCORE")).isEqualTo("4");
    }

    @Test
    void providerFailureFallsBackToDefaults() {
        RiskSignalProvider failing = context -> {
            throw new IllegalStateException("trust platform down");
        };
        RiskProfileService service = new RiskProfileService(catalog,
            Collections.singletonList(failing));

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(), null);

        assertThat(profile.value("TRUST_ID")).isEqualTo("RED");
        assertThat(profile.source("TRUST_ID")).isEqualTo(RiskSignalSource.DEFAULT);
    }

    @Test
    void invalidProviderValueIsIgnoredAndDefaultUsed() {
        RiskProfileService service = new RiskProfileService(catalog,
            Collections.singletonList(provider(Collections.singletonMap("TRUST_ID", "PURPLE"))));

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(), null);

        assertThat(profile.value("TRUST_ID")).isEqualTo("RED");
    }

    @Test
    void enumeratedValuesAreCanonicalised() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        RiskProfile profile = service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("trust_id", "green"));

        assertThat(profile.value("TRUST_ID")).isEqualTo("GREEN");
    }

    @Test
    void unknownRequestFactorIsRejected() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        assertThatThrownBy(() -> service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("BOGUS", "1")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unknown risk factor");
    }

    @Test
    void invalidEnumeratedRequestValueIsRejected() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        assertThatThrownBy(() -> service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("TRUST_ID", "BLUE")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("allowed values");
    }

    @Test
    void outOfRangeNumericRequestValueIsRejected() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        assertThatThrownBy(() -> service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("SLX_SCORE", "9")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("above the maximum");
    }

    @Test
    void nonNumericValueForNumericFactorIsRejected() {
        RiskProfileService service = new RiskProfileService(catalog, Collections.emptyList());

        assertThatThrownBy(() -> service.resolve(configWithDeviceTrust(), session(),
            Collections.singletonMap("SLX_SCORE", "high")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("not a number");
    }

    @Test
    void requestSignalsOnlyDoesNotConsultProviders() {
        RiskProfileService service = new RiskProfileService(catalog,
            Collections.singletonList(provider(Collections.singletonMap("SLX_SCORE", "4"))));

        RiskProfile profile = service.requestSignalsOnly(configWithDeviceTrust(),
            Collections.singletonMap("DEVICE_TRUST", "high"));

        assertThat(profile.value("DEVICE_TRUST")).isEqualTo("HIGH");
        assertThat(profile.value("SLX_SCORE")).isNull();
        assertThat(profile.source("DEVICE_TRUST")).isEqualTo(RiskSignalSource.REQUEST);
    }

    @Test
    void requestValuesExtractsOnlyRequestSourcedEntries() {
        RiskProfile profile = new RiskProfile();
        profile.put("TRUST_ID", "GREEN", RiskSignalSource.REQUEST);
        profile.put("SLX_SCORE", "3", RiskSignalSource.PROVIDER);
        profile.put("DEVICE_TRUST", "LOW", RiskSignalSource.DEFAULT);

        Map<String, String> requestValues = new RiskProfileService(catalog, Collections.emptyList())
            .requestValues(profile);

        assertThat(requestValues).containsOnlyKeys("TRUST_ID");
        assertThat(requestValues.get("TRUST_ID")).isEqualTo("GREEN");
    }
}
