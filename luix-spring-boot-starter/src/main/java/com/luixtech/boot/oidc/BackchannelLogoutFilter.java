package com.luixtech.boot.oidc;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Map;
import java.util.Objects;

import static org.springframework.http.HttpMethod.POST;

/**
 * Receives the logout token that the identity provider sends when its session ended, for example because the user
 * signed out of another application (OpenID Connect Back-Channel Logout 1.0), and hands its {@code sid} to
 * {@link RevokedOidcSessions}. The request needs no authentication; the signed token is the proof.
 *
 * <p>Only the browser that signed out is affected: tokens without a {@code sid}, which would mean every device of the
 * user, are rejected.
 */
public class BackchannelLogoutFilter extends OncePerRequestFilter {

    public static final String DEFAULT_PATH = "/open-api/auth/backchannel-logout";

    static final String LOGOUT_EVENT = "http://schemas.openid.net/event/backchannel-logout";

    private static final Logger log = LoggerFactory.getLogger(BackchannelLogoutFilter.class);

    private final RequestMatcher matcher;
    private final ClientRegistrationRepository clientRegistrationRepository;
    private final String registrationId;
    private final SignatureAlgorithm algorithm;
    private final RevokedOidcSessions revokedSessions;
    private volatile JwtDecoder decoder;

    public BackchannelLogoutFilter(String path,
                                   ClientRegistrationRepository clientRegistrationRepository,
                                   String registrationId,
                                   SignatureAlgorithm algorithm,
                                   RevokedOidcSessions revokedSessions) {
        this.matcher = PathPatternRequestMatcher.pathPattern(POST, Objects.requireNonNull(path, "path must not be null"));
        this.clientRegistrationRepository =
                Objects.requireNonNull(clientRegistrationRepository, "clientRegistrationRepository must not be null");
        this.registrationId = Objects.requireNonNull(registrationId, "registrationId must not be null");
        this.algorithm = Objects.requireNonNull(algorithm, "algorithm must not be null");
        this.revokedSessions = Objects.requireNonNull(revokedSessions, "revokedSessions must not be null");
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !matcher.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-store");
        String token = request.getParameter("logout_token");
        if (token == null || token.isBlank()) {
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return;
        }
        ClientRegistration registration = clientRegistrationRepository.findByRegistrationId(registrationId);
        if (registration == null) {
            log.error("Unknown client registration [{}] for back-channel logout", registrationId);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            return;
        }
        try {
            Jwt jwt = decoder(registration).decode(token.trim());
            String sid = jwt.getClaimAsString("sid");
            if (!isLogoutToken(jwt, registration) || sid == null || sid.isBlank()) {
                log.warn("Rejected back-channel logout token with unexpected claims");
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            revokedSessions.revoke(sid);
            log.info("Ended the sessions of a back-channel logout");
            response.setStatus(HttpServletResponse.SC_OK);
        } catch (BadJwtException e) {
            // Signature, issuer or expiry are wrong.
            log.warn("Rejected back-channel logout token: {}", e.getMessage());
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
        } catch (JwtException e) {
            // The keys could not be loaded; the provider sends the token again.
            log.error("Failed to verify back-channel logout token: {}", e.getMessage());
            response.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        }
    }

    /** The event and the missing nonce tell a logout token from an ID token, which has the same signer and audience. */
    private static boolean isLogoutToken(Jwt jwt, ClientRegistration registration) {
        return jwt.getAudience() != null
                && jwt.getAudience().contains(registration.getClientId())
                && jwt.getExpiresAt() != null
                && !jwt.hasClaim("nonce")
                && jwt.getClaim("events") instanceof Map<?, ?> events
                && events.containsKey(LOGOUT_EVENT);
    }

    private JwtDecoder decoder(ClientRegistration registration) {
        JwtDecoder current = decoder;
        if (current == null) {
            ClientRegistration.ProviderDetails provider = registration.getProviderDetails();
            // The header type is logout+jwt, which the default type checks do not know.
            NimbusJwtDecoder created = NimbusJwtDecoder.withJwkSetUri(provider.getJwkSetUri())
                    .jwsAlgorithm(algorithm)
                    .validateType(false)
                    .build();
            created.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    new JwtTimestampValidator(), new JwtIssuerValidator(provider.getIssuerUri())));
            decoder = created;
            current = created;
        }
        return current;
    }
}
