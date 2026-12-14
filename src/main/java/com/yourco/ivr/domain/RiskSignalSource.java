package com.yourco.ivr.domain;

/**
 * Where a resolved risk factor value came from. Stored alongside the value so the processing
 * log can explain (and operators can debug) why a policy fired.
 */
public enum RiskSignalSource {
    /** Supplied on the start/transfer request ({@code riskSignals}); highest precedence. */
    REQUEST,
    /** Returned by a {@link com.yourco.ivr.risk.RiskSignalProvider} (e.g. trust platform). */
    PROVIDER,
    /** The factor's configured {@code defaultValue}; lowest precedence. */
    DEFAULT
}
