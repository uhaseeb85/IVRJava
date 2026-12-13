package com.yourco.ivr.risk;

import java.util.Map;

/**
 * SPI for supplying risk signals (trust ID, SLX score, ANI match, …) for a call.
 *
 * <p>Implementations are discovered as Spring beans and consulted once per session, right after
 * the caller's party is resolved and before the auth level is determined. Any signals they return
 * are overridden by values the client explicitly sends in {@code riskSignals}.
 *
 * <p>Return only factors you can determine; omit the rest. A missing factor is treated as
 * unknown and never satisfies a policy condition. Unknown factor codes are ignored (and logged
 * at debug level) so a provider can emit richer data than a given brand consumes.
 *
 * <p>Production deployments replace {@link StubRiskSignalProvider} with a real implementation
 * backed by the trust/risk platform and disable the stub with
 * {@code ivr.risk.stub-enabled=false}.
 */
public interface RiskSignalProvider {

    /**
     * @return factor code → value map; never {@code null}. Empty when nothing is known.
     */
    Map<String, String> lookup(RiskSignalContext context);
}
