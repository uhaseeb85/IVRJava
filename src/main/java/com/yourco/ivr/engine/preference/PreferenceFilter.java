package com.yourco.ivr.engine.preference;

import com.yourco.ivr.domain.AuthLevel;
import com.yourco.ivr.domain.CustomerPreference;
import com.yourco.ivr.domain.IvrSession;
import com.yourco.ivr.domain.TokenType;
import com.yourco.ivr.domain.config.TokenPath;

import java.util.List;
import java.util.Set;

/**
 * Filters token types based on customer preferences (e.g. blocked tokens, max level caps).
 */
public class PreferenceFilter {

    /** Applies only to a target derived by brand rules. Escalation has its own rejection policy. */
    public static AuthLevel capDerivedLevel(AuthLevel selected, CustomerPreference preferences) {
        if (preferences == null) return selected;
        AuthLevel cap = preferences.getMaxAllowedLevel();
        return cap != null && selected.isHigherThan(cap) ? cap : selected;
    }

    /** A null prompt means no permitted alternative remains on this path. */
    public static TokenType promptForSlot(IvrSession session, TokenPath path, TokenType slot) {
        if (!isBlocked(session, slot)) return slot;
        return findAlternativeToken(session, path, slot);
    }

    public static boolean isBlocked(IvrSession session, TokenType tokenType) {
        if (session.getCustomerPreferences() == null) return false;
        Set<TokenType> blocked = session.getCustomerPreferences().getBlockedTokens();
        return blocked != null && blocked.contains(tokenType);
    }

    public static TokenType findAlternativeToken(IvrSession session, TokenPath path, TokenType blockedToken) {
        if (path.getBackupTokens() == null) return null;
        List<TokenType> backups = path.getBackupTokens().get(blockedToken);
        if (backups == null) return null;
        for (TokenType backup : backups) {
            if (!isBlocked(session, backup)) {
                return backup;
            }
        }
        return null;
    }
}