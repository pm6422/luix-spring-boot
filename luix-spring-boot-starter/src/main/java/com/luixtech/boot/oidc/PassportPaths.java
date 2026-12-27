package com.luixtech.boot.oidc;

/**
 * The addresses for signing in and out, the same in every application. {@link #CALLBACK} and
 * {@link #BACKCHANNEL_LOGOUT}, prefixed with the address of the application, are entered in Passport.
 */
public final class PassportPaths {

    public static final String CONFIG = "/api/auth/config";
    public static final String LOGIN = "/api/auth/login";
    public static final String CALLBACK = "/api/auth/callback";
    public static final String LOGOUT = "/api/auth/logout";
    public static final String BACKCHANNEL_LOGOUT = "/api/auth/backchannel-logout";

    static final String PREFIX = "/api/auth/";

    private PassportPaths() {
    }
}
