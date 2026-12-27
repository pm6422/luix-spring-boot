package com.luixtech.boot.oidc;

import com.luixtech.boot.account.LuixAccountProperties;
import com.luixtech.boot.account.LuixAuthConfigController;
import com.luixtech.boot.oidc.PassportOidcUserServiceTest.InMemoryAccountStore;
import com.luixtech.boot.oidc.PassportOidcUserServiceTest.TestAccount;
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
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.jwt.JwtDecoderFactory;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.util.UriComponents;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Signs in and out at the shared addresses, against a small provider. */
class PassportSignInTest {

    private static final String APP = "https://app.example.com";

    private HttpServer server;
    private ClientRegistration registration;
    private GenericWebApplicationContext context;
    private Filter security;
    private volatile String nonce;
    private volatile String tokenRequest;

    @BeforeEach
    void start() throws Exception {
        ECKey key = new ECKeyGenerator(Curve.P_384).keyID("k1").algorithm(JWSAlgorithm.ES384).generate();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String issuer = "http://127.0.0.1:" + server.getAddress().getPort();
        server.createContext("/jwks", exchange -> {
            byte[] body = new JWKSet(key.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.createContext("/token", exchange -> {
            tokenRequest = URLDecoder.decode(
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8), StandardCharsets.UTF_8);
            SignedJWT token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES384).keyID("k1").build(),
                    new JWTClaimsSet.Builder().issuer(issuer).subject("sub-1").audience("client")
                            .issueTime(new Date()).expirationTime(Date.from(Instant.now().plusSeconds(60)))
                            .claim("nonce", nonce).claim("email", "a@luixtech.com").build());
            try {
                token.sign(new ECDSASigner(key));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
            byte[] body = ("{\"access_token\":\"at\",\"token_type\":\"Bearer\",\"expires_in\":60,\"id_token\":\""
                    + token.serialize() + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();

        registration = ClientRegistration.withRegistrationId("passport")
                .clientId("client").clientSecret("secret").scope("openid")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/{action}/oauth2/code/{registrationId}")
                .authorizationUri(issuer + "/auth").tokenUri(issuer + "/token").jwkSetUri(issuer + "/jwks")
                .issuerUri(issuer)
                .providerConfigurationMetadata(Map.of("end_session_endpoint", issuer + "/end"))
                .build();
        InMemoryAccountStore store = new InMemoryAccountStore();
        store.save(new TestAccount("u-1", "sub-1", "a@luixtech.com", "A", true, List.of("ROLE_USER")));

        context = new GenericWebApplicationContext(new MockServletContext());
        context.registerBean(ClientRegistrationRepository.class, () -> new InMemoryClientRegistrationRepository(registration));
        context.registerBean(InMemoryAccountStore.class, () -> store);
        context.registerBean(JwtDecoderFactory.class, () -> PassportOidcSupport.idTokenDecoderFactory());
        new AnnotatedBeanDefinitionReader(context).register(TestSecurity.class);
        context.refresh();
        security = context.getBean("springSecurityFilterChain", Filter.class);
    }

    @AfterEach
    void stop() {
        context.close();
        server.stop(0);
    }

    @Test
    void signsInAndOut() throws Exception {
        MockHttpSession session = new MockHttpSession();
        assertThat(send("GET", "/api/users/me", Map.of(), session).getStatus()).isEqualTo(401);

        UriComponents target = UriComponentsBuilder
                .fromUriString(send("GET", PassportPaths.LOGIN, Map.of(), session).getRedirectedUrl()).build();
        assertThat(target.getQueryParams().getFirst("redirect_uri")).isEqualTo(APP + PassportPaths.CALLBACK);
        nonce = target.getQueryParams().getFirst("nonce");
        String state = URLDecoder.decode(target.getQueryParams().getFirst("state"), StandardCharsets.UTF_8);

        assertThat(send("GET", PassportPaths.CALLBACK, Map.of("code", "c", "state", state), session).getRedirectedUrl())
                .isEqualTo(APP + "/");
        assertThat(tokenRequest).contains("redirect_uri=" + APP + PassportPaths.CALLBACK);
        assertThat(send("GET", "/api/users/me", Map.of(), session).getStatus()).isEqualTo(200);

        send("GET", PassportPaths.LOGOUT, Map.of(), session);
        assertThat(session.isInvalid()).as("a link must not sign out").isFalse();
        assertThat(send("POST", PassportPaths.LOGOUT, Map.of(), session).getRedirectedUrl()).contains("/end?id_token_hint=");
        assertThat(session.isInvalid()).isTrue();
    }

    @Test
    void tellsHowToSignIn() {
        LuixAccountProperties properties = new LuixAccountProperties();
        properties.setProviderRoles(Map.of("app:admin", "ROLE_ADMIN"));

        assertThat(new LuixAuthConfigController(registration, properties).getAuthConfig())
                .isEqualTo(new LuixAuthConfigController.AuthConfig(
                        "oidc", "/api/auth/login", "http://127.0.0.1:" + server.getAddress().getPort(), true));
    }

    private MockHttpServletResponse send(String method, String path, Map<String, String> parameters, MockHttpSession session)
            throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServletPath(path);
        request.setParameters(parameters);
        request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();
        security.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Configuration
    @EnableWebSecurity
    static class TestSecurity {

        @Bean
        SecurityFilterChain filterChain(HttpSecurity http,
                                        ClientRegistrationRepository registrations,
                                        InMemoryAccountStore store) throws Exception {
            PassportSecurityConfigurer.builder(registrations, store, new PassportOidcUserService<>(store), APP).apply(http);
            return http.authorizeHttpRequests(auth -> auth
                    .requestMatchers(PassportPaths.PREFIX + "**").permitAll()
                    .anyRequest().authenticated()).build();
        }
    }
}
