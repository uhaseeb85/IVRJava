package com.yourco.ivr.risk;

import com.yourco.ivr.domain.Party;
import lombok.Data;

/**
 * Read-only context handed to {@link RiskSignalProvider}s when a session's risk profile is
 * resolved. Contains only what a provider needs to look up risk signals.
 *
 * <p>The party may be {@code null} (call transfers and identification flows that skip party
 * lookup); providers must handle that and simply omit signals they cannot derive.
 */
@Data
public class RiskSignalContext {
    /** Caller ANI used for the party lookup. */
    private final String callerId;

    /** Brand the session belongs to. */
    private final String brandId;

    /** The resolved party, or {@code null} when no party lookup ran / matched. */
    private final Party party;
}
