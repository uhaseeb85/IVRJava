package com.yourco.ivr.risk;

import com.yourco.ivr.domain.Party;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Development/test implementation of {@link RiskSignalProvider}.
 *
 * <p>Derives all three built-in signals from the party returned by the (stub) party lookup:
 * <ul>
 *   <li>{@code TRUST_ID} — party attribute {@code trustId}, else {@code GREEN} for a resolved
 *       party. Absent for an unresolved party (so the {@code RED} default applies).</li>
 *   <li>{@code SLX_SCORE} — party attribute {@code slxScore}, else {@code 0}.</li>
 *   <li>{@code ANI_MATCH} — {@code MATCH} when the ANI is the party's primary number,
 *       {@code PARTIAL} when the party was found by a secondary number. Absent when there is
 *       no party (e.g. call transfers), which fails any ANI_MATCH condition.</li>
 * </ul>
 *
 * <p><strong>Security note:</strong> like {@link com.yourco.ivr.partylookup.StubPartyLookupProvider},
 * this stub lets the caller-claimed ANI drive the risk classification. It is enabled by default
 * for dev/test and must be disabled in production
 * ({@code ivr.risk.stub-enabled=false}) and replaced with a real provider.
 */
@Component
@ConditionalOnProperty(name = "ivr.risk.stub-enabled", havingValue = "true", matchIfMissing = true)
public class StubRiskSignalProvider implements RiskSignalProvider {

    private static final Logger log = LoggerFactory.getLogger(StubRiskSignalProvider.class);

    /** Party attribute carrying the trust classification. */
    public static final String ATTR_TRUST_ID = "trustId";
    /** Party attribute carrying the SLX score. */
    public static final String ATTR_SLX_SCORE = "slxScore";

    @Override
    public Map<String, String> lookup(RiskSignalContext context) {
        Map<String, String> signals = new LinkedHashMap<>();
        Party party = context != null ? context.getParty() : null;
        if (party == null) {
            log.debug("No party resolved for caller {} — stub risk provider emits no signals",
                context != null ? context.getCallerId() : null);
            return signals;
        }

        String trustId = party.getAttribute(ATTR_TRUST_ID);
        signals.put(BuiltInRiskFactor.TRUST_ID.code(),
            trustId != null ? trustId : BuiltInRiskFactor.TRUST_GREEN);

        String slx = party.getAttribute(ATTR_SLX_SCORE);
        signals.put(BuiltInRiskFactor.SLX_SCORE.code(), slx != null ? slx : "0");

        signals.put(BuiltInRiskFactor.ANI_MATCH.code(),
            party.isPrimaryAni() ? BuiltInRiskFactor.ANI_MATCH_MATCH : BuiltInRiskFactor.ANI_MATCH_PARTIAL);
        return signals;
    }
}
