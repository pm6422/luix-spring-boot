package com.luixtech.boot.oidc;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

class BackchannelLogoutFilterTest {

    private static final Map<String, Object> EVENTS = Map.of(BackchannelLogoutFilter.LOGOUT_EVENT, Map.of());

    private final Set<String> revoked = new HashSet<>();
    private HttpServer server;
    private String issuer;
    private ECKey key;
    private BackchannelLogoutFilter filter;

    static RevokedOidcSessions inMemory(Set<String> sids) {
        return new RevokedOidcSessions() {
            @Override
            public void revoke(String sid) {
                sids.add(sid);
            }

            @Override
            public boolean isRevoked(String sid) {
                return sids.contains(sid);
            }
        };
    }

    @BeforeEach
    void startProvider() throws Exception {
        key = new ECKeyGenerator(Curve.P_384).keyID("k1").algorithm(JWSAlgorithm.ES384).generate();
        byte[] jwks = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, jwks.length);
            exchange.getResponseBody().write(jwks);
            exchange.close();
        });
        server.start();
        issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        ClientRegistration registration = ClientRegistration.withRegistrationId("passport")
                .clientId("client").clientSecret("secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://app.example/callback")
                .authorizationUri(issuer + "/auth").tokenUri(issuer + "/token").jwkSetUri(issuer + "/jwks")
                .issuerUri(issuer)
                .build();
        filter = new BackchannelLogoutFilter(BackchannelLogoutFilter.DEFAULT_PATH,
                new InMemoryClientRegistrationRepository(registration), "passport", SignatureAlgorithm.ES384,
                inMemory(revoked));
    }

    @AfterEach
    void stopProvider() {
        server.stop(0);
    }

    @Test
    void revokesTheSessionNamedByTheLogoutToken() throws Exception {
        assertThat(send(token(claims -> {
        }))).isEqualTo(200);
        assertThat(revoked).containsExactly("s1");
    }

    @Test
    void rejectsEverythingElse() throws Exception {
        assertThat(send(null)).isEqualTo(400);
        assertThat(send("garbage")).isEqualTo(400);
        assertThat(send(token(claims -> claims.claim("events", null)))).as("ID token").isEqualTo(400);
        assertThat(send(token(claims -> claims.claim("nonce", "n")))).isEqualTo(400);
        assertThat(send(token(claims -> claims.claim("sid", null)))).isEqualTo(400);
        assertThat(send(token(claims -> claims.audience("other")))).isEqualTo(400);
        assertThat(send(token(claims -> claims.issuer("https://evil.example")))).isEqualTo(400);
        assertThat(send(token(claims -> claims.expirationTime(Date.from(Instant.now().minusSeconds(600))))))
                .isEqualTo(400);
        ECKey trusted = key;
        key = new ECKeyGenerator(Curve.P_384).keyID("k1").algorithm(JWSAlgorithm.ES384).generate();
        assertThat(send(token(claims -> {
        }))).as("foreign key").isEqualTo(400);
        key = trusted;
        assertThat(revoked).isEmpty();
    }

    @Test
    void asksForARetryWhileTheKeysAreUnavailable() throws Exception {
        server.stop(0);
        assertThat(send(token(claims -> {
        }))).isEqualTo(503);
        assertThat(revoked).isEmpty();
    }

    @Test
    void leavesOtherRequestsAlone() throws Exception {
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(new MockHttpServletRequest("GET", BackchannelLogoutFilter.DEFAULT_PATH),
                new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
    }

    private int send(String token) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", BackchannelLogoutFilter.DEFAULT_PATH);
        if (token != null) {
            request.setParameter("logout_token", token);
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        assertThat(chain.getRequest()).isNull();
        return response.getStatus();
    }

    private String token(Consumer<JWTClaimsSet.Builder> change) throws Exception {
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .issuer(issuer).subject("u1").audience("client").jwtID("j1")
                .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(120)))
                .claim("sid", "s1").claim("events", EVENTS);
        change.accept(claims);
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES384)
                .keyID("k1").type(new JOSEObjectType("logout+jwt")).build(), claims.build());
        jwt.sign(new ECDSASigner(key));
        return jwt.serialize();
    }
}
