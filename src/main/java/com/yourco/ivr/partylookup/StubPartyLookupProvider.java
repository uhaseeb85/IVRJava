package com.yourco.ivr.partylookup;

import com.yourco.ivr.domain.Party;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.List;

/**
 * Development/test implementation of {@link PartyLookupProvider}.
 *
 * <p><strong>Security note:</strong> this stub derives party identity, account status and
 * attributes purely from the caller-claimed ANI. It is enabled by default for dev/test but
 * must be disabled in production (set {@code ivr.party-lookup.stub-enabled=false}) and
 * replaced with a real provider — otherwise callers could self-select party attributes that
 * {@code levelDetermination} rules (e.g. {@code PARTY_ATTRIBUTE}) or the stub risk provider
 * ({@code trustId}, {@code slxScore}) base auth decisions on.
 *
 * <p>Always returns a single party, so disambiguation is never triggered:
 * <ul>
 *   <li>Default caller IDs resolve to an active, primary-ANI party whose
 *       {@code partyId} is {@code "STUB-{callerId}"} and whose {@code accountNumber}
 *       equals the caller ID (any submitted account-number token will match). Risk attributes:
 *       {@code trustId=GREEN}, {@code slxScore=0}.</li>
 *   <li>{@link #PREMIUM_ANI} resolves to an active party flagged
 *       {@code segment=PREMIUM} — used to exercise brand {@code levelDetermination}
 *       rules keyed on party attributes (see the DEMO_BRAND config). Risk attributes:
 *       {@code trustId=GREEN}, {@code slxScore=5}.</li>
 *   <li>{@link #TRUSTED_ANI} resolves to an active, primary-ANI party with
 *       {@code trustId=GREEN} and {@code slxScore=5} — the "strong trust" scenario for
 *       risk policies (see the RISK_DEMO config).</li>
 *   <li>{@link #RISKY_ANI} resolves to an active party with {@code trustId=RED} and
 *       {@code slxScore=-4} — the "high risk" scenario that risk requirements cap.</li>
 *   <li>{@link #INACTIVE_ANI} resolves to an inactive party — exercises rules that
 *       depend on {@code PARTY_ACTIVE} and the {@code defaultLevel} fallback. Risk
 *       attributes: {@code trustId=RED}, {@code slxScore=-2}.</li>
 * </ul>
 *
 * <p>Replace with a real {@link PartyLookupProvider} implementation before production use.
 */
@Component
@ConditionalOnProperty(name = "ivr.party-lookup.stub-enabled", havingValue = "true", matchIfMissing = true)
public class StubPartyLookupProvider implements PartyLookupProvider {

    /** ANI resolving to an active PREMIUM-segment party (for levelDetermination demos). */
    public static final String PREMIUM_ANI = "5550000123";

    /** ANI resolving to an active, high-trust caller (GREEN trust, SLX +5). */
    public static final String TRUSTED_ANI = "5550000200";

    /** ANI resolving to an active, high-risk caller (RED trust, SLX -4). */
    public static final String RISKY_ANI = "5550000300";

    /** ANI resolving to an inactive party (falls through levelDetermination to defaultLevel). */
    public static final String INACTIVE_ANI = "5550000999";

    @Override
    public List<Party> lookupByAni(String callerId) {
        if (PREMIUM_ANI.equals(callerId)) {
            return Collections.singletonList(party(callerId, true, true, "PREMIUM", "GREEN", "5"));
        }
        if (TRUSTED_ANI.equals(callerId)) {
            return Collections.singletonList(party(callerId, true, true, null, "GREEN", "5"));
        }
        if (RISKY_ANI.equals(callerId)) {
            return Collections.singletonList(party(callerId, true, true, null, "RED", "-4"));
        }
        if (INACTIVE_ANI.equals(callerId)) {
            return Collections.singletonList(party(callerId, false, false, null, "RED", "-2"));
        }
        return Collections.singletonList(party(callerId, true, true, null, "GREEN", "0"));
    }

    private static Party party(String callerId, boolean active, boolean primaryAni,
                               String segment, String trustId, String slxScore) {
        Party party = new Party();
        party.setPartyId("STUB-" + callerId);
        party.setAccountNumber(callerId);
        party.setActive(active);
        party.setPrimaryAni(primaryAni);
        if (segment != null) {
            party.getAdditionalAttributes().put("segment", segment);
        }
        party.getAdditionalAttributes().put("trustId", trustId);
        party.getAdditionalAttributes().put("slxScore", slxScore);
        return party;
    }
}
