package com.yourco.ivr.domain;

import lombok.Data;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The resolved risk signals for one session: factor code → value, plus the provenance of each
 * value.
 *
 * <p>Resolved once, when the caller's party is known (or at transfer creation), by
 * {@link com.yourco.ivr.risk.RiskProfileService}. The profile is immutable for the rest of the
 * session and is persisted with the session, so a policy decision can always be explained later.
 *
 * <p><strong>Fail-closed:</strong> a factor that is absent from {@link #getValues()} never
 * satisfies a condition, regardless of operator — an unknown risk signal cannot unlock a level.
 *
 * <p>Values here are risk classifications (trust colour, score, ANI match), not credentials, so
 * they are safe to log and to return to the client.
 */
@Data
public class RiskProfile {
    /** Factor code → value, e.g. {@code TRUST_ID=GREEN}. Insertion-ordered for stable logs. */
    private Map<String, String> values = new LinkedHashMap<>();

    /** Factor code → provenance of the value; same key set as {@link #values}. */
    private Map<String, RiskSignalSource> sources = new LinkedHashMap<>();

    /** Returns the value for {@code code}, or {@code null} when the signal is absent. */
    public String value(String code) {
        return values != null && code != null ? values.get(code) : null;
    }

    /** Returns the provenance for {@code code}, or {@code null} when the signal is absent. */
    public RiskSignalSource source(String code) {
        return sources != null && code != null ? sources.get(code) : null;
    }

    /** Returns true when a value has been resolved for {@code code}. */
    public boolean contains(String code) {
        return value(code) != null;
    }

    /** Records a resolved value and its provenance. */
    public void put(String code, String value, RiskSignalSource source) {
        if (values == null) {
            values = new LinkedHashMap<>();
        }
        if (sources == null) {
            sources = new LinkedHashMap<>();
        }
        values.put(code, value);
        sources.put(code, source);
    }

    /** True when no signals were resolved at all (e.g. a brand with no risk policy). */
    public boolean isEmpty() {
        return values == null || values.isEmpty();
    }

    /** Read-only view of the resolved values; never null. */
    public Map<String, String> asMap() {
        return values == null ? Collections.emptyMap() : Collections.unmodifiableMap(values);
    }
}
