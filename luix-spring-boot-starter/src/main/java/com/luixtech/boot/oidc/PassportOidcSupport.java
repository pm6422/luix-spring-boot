package com.luixtech.boot.oidc;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.oidc.authentication.OidcIdTokenDecoderFactory;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.oauth2.jwt.JwtTypeValidator;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.security.web.authentication.logout.LogoutSuccessHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reusable Spring Security 7 helpers for Luix Passport OIDC clients and resource servers.
 */
public final class PassportOidcSupport {

    private static final String LOGIN_REQUIRED = "login_required";

    private static final Pattern LANGUAGE_TAG = Pattern.compile("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*");

    private static final Set<String> THEMES = Set.of("dark", "light", "system");

    private static final Logger log = LoggerFactory.getLogger(PassportOidcSupport.class);

    private PassportOidcSupport() {
    }

    /**
     * Creates an {@link OidcIdTokenDecoderFactory} configured for {@link SignatureAlgorithm#ES384}
     * (the default ID token signing algorithm used by Luix Passport).
     */
    public static JwtDecoderFactory<ClientRegistration> idTokenDecoderFactory() {
        return idTokenDecoderFactory(SignatureAlgorithm.ES384);
    }

    /**
     * Creates an {@link OidcIdTokenDecoderFactory} pinned to the given JWS {@link SignatureAlgorithm}.
     */
    public static JwtDecoderFactory<ClientRegistration> idTokenDecoderFactory(SignatureAlgorithm algorithm) {
        Objects.requireNonNull(algorithm, "algorithm must not be null");
        OidcIdTokenDecoderFactory factory = new OidcIdTokenDecoderFactory();
        factory.setJwsAlgorithmResolver(clientRegistration -> algorithm);
        return factory;
    }

    /**
     * Creates a {@link JwtTypeValidator} accepting both RFC 9068 {@code at+jwt} (M2M access tokens)
     * and standard {@code JWT} tokens (as well as tokens without a {@code typ} header).
     */
    public static OAuth2TokenValidator<Jwt> jwtTypeValidator() {
        JwtTypeValidator validator = new JwtTypeValidator("at+jwt", "JWT");
        validator.setAllowEmpty(true);
        return validator;
    }

    /**
     * Creates an {@link OAuth2AuthorizationRequestResolver} that signs in at {@link PassportPaths#LOGIN}, returns to
     * {@code redirectUri} and forwards the query parameters {@code prompt} (e.g. {@code ?prompt=login}),
     * {@code theme} ({@code dark}, {@code light} or {@code system}) and {@code lang} (as {@code ui_locales}) to the
     * provider, so that its sign-in page looks like the application.
     */
    public static OAuth2AuthorizationRequestResolver authorizationRequestResolver(
            ClientRegistrationRepository clientRegistrationRepository,
            String registrationId,
            String redirectUri) {
        Objects.requireNonNull(clientRegistrationRepository, "clientRegistrationRepository must not be null");
        Objects.requireNonNull(registrationId, "registrationId must not be null");
        Objects.requireNonNull(redirectUri, "redirectUri must not be null");
        RequestMatcher login = PathPatternRequestMatcher.pathPattern(HttpMethod.GET, PassportPaths.LOGIN);
        DefaultOAuth2AuthorizationRequestResolver delegate =
                new DefaultOAuth2AuthorizationRequestResolver(clientRegistrationRepository);
        delegate.setAuthorizationRequestCustomizer(request -> request.redirectUri(redirectUri));
        return new OAuth2AuthorizationRequestResolver() {
            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
                return login.matches(request) ? resolve(request, registrationId) : null;
            }

            @Override
            public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String clientRegistrationId) {
                OAuth2AuthorizationRequest resolved = delegate.resolve(request, clientRegistrationId);
                if (resolved == null) {
                    return null;
                }
                Map<String, Object> additionalParameters = new HashMap<>(resolved.getAdditionalParameters());
                String prompt = request.getParameter("prompt");
                if (prompt != null && !prompt.isBlank()) {
                    additionalParameters.put("prompt", prompt.trim());
                }
                String lang = request.getParameter("lang");
                if (lang != null && LANGUAGE_TAG.matcher(lang.trim()).matches()) {
                    additionalParameters.put("ui_locales", lang.trim());
                }
                String theme = request.getParameter("theme");
                if (theme != null && THEMES.contains(theme)) {
                    additionalParameters.put("theme", theme);
                }
                return OAuth2AuthorizationRequest.from(resolved)
                        .additionalParameters(additionalParameters)
                        .build();
            }
        };
    }

    /**
     * Creates an {@link OidcClientInitiatedLogoutSuccessHandler} configured to redirect back to {@code appBaseUrl}
     * (normalized with a trailing slash) after RP-initiated OIDC logout.
     */
    public static LogoutSuccessHandler oidcLogoutSuccessHandler(
            ClientRegistrationRepository clientRegistrationRepository,
            String appBaseUrl) {
        Objects.requireNonNull(clientRegistrationRepository, "clientRegistrationRepository must not be null");
        if (appBaseUrl == null || appBaseUrl.isBlank()) {
            throw new IllegalArgumentException("appBaseUrl must not be blank");
        }
        OidcClientInitiatedLogoutSuccessHandler handler =
                new OidcClientInitiatedLogoutSuccessHandler(clientRegistrationRepository);
        String trimmed = appBaseUrl.trim();
        String targetUrl = trimmed.endsWith("/") ? trimmed : trimmed + "/";
        handler.setPostLogoutRedirectUri(targetUrl);
        handler.setDefaultTargetUrl(targetUrl);
        return handler;
    }

    /**
     * Resolves the configured OIDC user-name attribute name from {@code userRequest}, falling back to {@code "sub"}.
     */
    public static String resolveUserNameAttributeName(OidcUserRequest userRequest) {
        if (userRequest != null
                && userRequest.getClientRegistration() != null
                && userRequest.getClientRegistration().getProviderDetails() != null
                && userRequest.getClientRegistration().getProviderDetails().getUserInfoEndpoint() != null) {
            String nameAttr = userRequest.getClientRegistration()
                    .getProviderDetails()
                    .getUserInfoEndpoint()
                    .getUserNameAttributeName();
            if (nameAttr != null && !nameAttr.isBlank()) {
                return nameAttr;
            }
        }
        return "sub";
    }

    /**
     * Extracts the OIDC {@code sub} identifier from an {@link Authentication}, supporting
     * {@link OidcUser}, generic {@link OAuth2User}, and fallback to {@link Authentication#getName()}.
     */
    public static String resolveSubject(Authentication authentication) {
        if (authentication == null) {
            return null;
        }
        Object principal = authentication.getPrincipal();
        if (principal instanceof OidcUser oidcUser) {
            String sub = oidcUser.getSubject();
            if (sub != null && !sub.isBlank()) {
                return sub;
            }
        }
        if (principal instanceof OAuth2User oauth2User) {
            String sub = oauth2User.getAttribute("sub");
            if (sub != null && !sub.isBlank()) {
                return sub;
            }
        }
        String name = authentication.getName();
        return (name != null && !name.isBlank()) ? name : null;
    }

    /**
     * Creates an {@link AuthenticationFailureHandler} that extracts the OAuth2 error code
     * (falling back to {@code defaultErrorCode}) and redirects to {@code <redirectBaseUrl>/?error=<code>}.
     * {@code login_required}, the answer to {@code prompt=none} when nobody is signed in at the provider, is not
     * a failure and redirects to {@code <redirectBaseUrl>/}.
     *
     * @param redirectBaseUrl  optional base URL (e.g. {@code "https://app.example.com"} or {@code ""})
     * @param defaultErrorCode fallback error code when no OAuth2 error code is present
     */
    public static AuthenticationFailureHandler oidcFailureHandler(String redirectBaseUrl, String defaultErrorCode) {
        String base = normalizeBasePrefix(redirectBaseUrl);
        String fallback = (defaultErrorCode != null && !defaultErrorCode.isBlank())
                ? defaultErrorCode.trim()
                : "authentication_failed";
        return (request, response, exception) -> {
            String error = fallback;
            if (exception instanceof OAuth2AuthenticationException oauth2Ex
                    && oauth2Ex.getError() != null
                    && oauth2Ex.getError().getErrorCode() != null
                    && !oauth2Ex.getError().getErrorCode().isBlank()) {
                error = oauth2Ex.getError().getErrorCode();
            }
            if (LOGIN_REQUIRED.equals(error)) {
                response.sendRedirect(base + "/");
                return;
            }
            log.error("OIDC authentication failed: {}", exception.getMessage());
            response.sendRedirect(base + "/?error=" + error);
        };
    }

    /**
     * Creates an {@link AuthenticationEntryPoint} returning HTTP 401 JSON for requests matching any
     * {@code apiPrefixes} (e.g. {@code "/api"}), and a standard HTTP redirect to {@code redirectUrl} for browser requests.
     */
    public static AuthenticationEntryPoint jsonOrRedirectAuthenticationEntryPoint(
            String redirectUrl, String... apiPrefixes) {
        Objects.requireNonNull(redirectUrl, "redirectUrl must not be null");
        return (request, response, authException) -> {
            if (response.isCommitted()) {
                return;
            }
            if (matchesAnyPrefix(request.getRequestURI(), apiPrefixes)) {
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"error\":\"UNAUTHORIZED\",\"message\":\"Unauthorized\"}");
            } else {
                response.sendRedirect(redirectUrl);
            }
        };
    }

    /**
     * Creates an {@link AccessDeniedHandler} returning HTTP 403 JSON for requests matching any
     * {@code apiPrefixes}, and redirecting browser requests to {@code redirectUrl}.
     */
    public static AccessDeniedHandler jsonOrRedirectAccessDeniedHandler(
            String redirectUrl, String... apiPrefixes) {
        Objects.requireNonNull(redirectUrl, "redirectUrl must not be null");
        return (request, response, accessDeniedException) -> {
            if (response.isCommitted()) {
                return;
            }
            log.warn("Access denied for request [{}]", request.getRequestURI());
            if (matchesAnyPrefix(request.getRequestURI(), apiPrefixes)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setContentType("application/json;charset=UTF-8");
                response.getWriter().write("{\"error\":\"ACCESS_DENIED\",\"message\":\"Access denied\"}");
            } else {
                response.sendRedirect(redirectUrl);
            }
        };
    }

    private static boolean matchesAnyPrefix(String uri, String... prefixes) {
        if (uri == null || prefixes == null) {
            return false;
        }
        for (String prefix : prefixes) {
            if (prefix != null && !prefix.isEmpty() && uri.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizeBasePrefix(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return "";
        }
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
