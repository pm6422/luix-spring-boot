package com.luixtech.boot.oidc;

/**
 * Remembers the identity provider sessions that ended, by their {@code sid}. Local sessions that came from one of
 * them are ended at their next request, so nothing has to search the session store.
 *
 * <p>Entries must be kept for at least as long as a local session can stay idle.
 */
public interface RevokedOidcSessions {

    void revoke(String sid);

    boolean isRevoked(String sid);
}
