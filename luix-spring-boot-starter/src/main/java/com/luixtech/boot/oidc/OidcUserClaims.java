package com.luixtech.boot.oidc;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Normalized user identity claims extracted from an OIDC / OAuth2 principal (such as Logto / Luixtech Passport).
 *
 * @param subject     stable OIDC {@code sub} identifier (never null or blank)
 * @param email       verified user email address, or {@code null} if absent or not reported as verified
 *                    ({@code email_verified} must be {@code true}); it is used to match existing accounts,
 *                    so an unverified address must never get here
 * @param displayName resolved display name (falls back from {@code name} -> {@code preferred_username}/{@code username} -> email local-part -> {@code subject})
 * @param picture     avatar URL, or {@code null} if absent
 * @param roles       names in the {@code roles} claim, which Passport and Logto send when the {@code roles}
 *                    scope is requested; never null
 */
public record OidcUserClaims(String subject, String email, String displayName, String picture,
                             Set<String> roles) {

    public OidcUserClaims {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    public OidcUserClaims(String subject, String email, String displayName, String picture) {
        this(subject, email, displayName, picture, Set.of());
    }

    /**
     * Extracts normalized claims from an {@link OidcUser}.
     */
    public static OidcUserClaims from(OidcUser oidcUser) {
        String sub = firstNonBlank(oidcUser.getSubject(), oidcUser.getName());
        if (sub == null) {
            throw new OAuth2AuthenticationException(new OAuth2Error("missing_subject"), "OIDC user has no subject claim");
        }
        String email = verifiedEmail(oidcUser);
        String displayName = firstNonBlank(
                oidcUser.getFullName(),
                oidcUser.getPreferredUsername(),
                oidcUser.getAttribute("username"),
                emailLocalPart(email),
                sub);
        String picture = trimToNull(oidcUser.getPicture());
        return new OidcUserClaims(sub, email, displayName, picture, roles(oidcUser));
    }

    /**
     * Extracts normalized claims from a generic {@link OAuth2User}.
     */
    public static OidcUserClaims from(OAuth2User oauth2User) {
        if (oauth2User instanceof OidcUser oidcUser) {
            return from(oidcUser);
        }
        String sub = firstNonBlank(oauth2User.getAttribute("sub"), oauth2User.getName());
        if (sub == null) {
            throw new OAuth2AuthenticationException(new OAuth2Error("missing_subject"), "OAuth2 user has no subject claim");
        }
        String email = verifiedEmail(oauth2User);
        String displayName = firstNonBlank(
                oauth2User.getAttribute("name"),
                oauth2User.getAttribute("preferred_username"),
                oauth2User.getAttribute("username"),
                emailLocalPart(email),
                sub);
        String picture = trimToNull(oauth2User.getAttribute("picture"));
        return new OidcUserClaims(sub, email, displayName, picture, roles(oauth2User));
    }

    /**
     * Returns {@link #email()} if present, or synthesizes {@code <sub>@<fallbackDomain>} when absent.
     */
    public String emailOrFallback(String fallbackDomain) {
        if (email != null) {
            return email;
        }
        return subject + "@" + fallbackDomain;
    }

    /**
     * Returns the {@code email} attribute if {@code email_verified} is {@code true}, otherwise {@code null}.
     */
    static String verifiedEmail(OAuth2User user) {
        Object verified = user.getAttribute("email_verified");
        if (verified == null || !Boolean.parseBoolean(verified.toString().trim())) {
            return null;
        }
        return trimToNull(user.getAttribute("email"));
    }

    private static Set<String> roles(OAuth2User user) {
        Object claim = user.getAttribute("roles");
        Collection<?> values = claim instanceof Collection<?> collection ? collection
                : claim instanceof String single ? Set.of(single) : Set.of();
        Set<String> roles = new LinkedHashSet<>();
        for (Object value : values) {
            String role = value instanceof String name ? trimToNull(name) : null;
            if (role != null) {
                roles.add(role);
            }
        }
        return roles;
    }

    private static String emailLocalPart(String email) {
        if (email == null) {
            return null;
        }
        int at = email.indexOf('@');
        return at > 0 ? email.substring(0, at) : null;
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            String trimmed = trimToNull(candidate);
            if (trimmed != null) {
                return trimmed;
            }
        }
        return null;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
