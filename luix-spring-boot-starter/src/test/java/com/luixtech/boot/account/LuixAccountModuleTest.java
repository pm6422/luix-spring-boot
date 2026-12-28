package com.luixtech.boot.account;

import com.luixtech.boot.oidc.OidcUserClaims;
import com.luixtech.boot.oidc.PassportOidcUserService;
import com.luixtech.boot.user.AdminUserGuardException;
import com.luixtech.core.time.TimeZoneOption;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LuixAccountModuleTest {

    private JdbcClient jdbcClient;
    private LuixAppUserRepository repository;
    private LuixAccountProperties properties;
    private LuixAccountService service;

    @BeforeEach
    void setUp() {
        String dbName = "luix_account_" + UUID.randomUUID().toString().replace("-", "");
        SingleConnectionDataSource dataSource = new SingleConnectionDataSource(
                "jdbc:h2:mem:" + dbName + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa",
                "",
                true);
        jdbcClient = JdbcClient.create(dataSource);
        jdbcClient.sql("""
                CREATE TABLE app_user (
                    id VARCHAR(36) PRIMARY KEY,
                    oidc_sub VARCHAR(128) NOT NULL UNIQUE,
                    email VARCHAR(255),
                    display_name VARCHAR(128),
                    picture_url TEXT,
                    enabled BOOLEAN NOT NULL DEFAULT TRUE,
                    time_zone_id VARCHAR(64),
                    time_format_id VARCHAR(16) DEFAULT '24H',
                    last_login_at TIMESTAMP WITH TIME ZONE,
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
                )
                """).update();
        jdbcClient.sql("""
                CREATE TABLE app_user_role (
                    user_id VARCHAR(36) NOT NULL,
                    role VARCHAR(64) NOT NULL,
                    PRIMARY KEY (user_id, role),
                    FOREIGN KEY (user_id) REFERENCES app_user(id) ON DELETE CASCADE
                )
                """).update();

        repository = new LuixAppUserRepository(jdbcClient);
        properties = new LuixAccountProperties();
        properties.setAvailableRoles(List.of("ROLE_ADMIN", "ROLE_USER", "ROLE_VIEWER"));
        properties.setDefaultRole("ROLE_VIEWER");
        service = new LuixAccountService(repository, properties);
    }

    @Test
    void firstUserBootstrapsAsAdminAndSecondGetsDefaultRole() {
        Instant now = Instant.now();
        LuixAppUser admin = service.save(service.createNewAccount(
                new OidcUserClaims("sub-admin", "admin@example.com", "Admin User", "https://img/a.png"),
                true,
                now));
        LuixAppUser viewer = service.save(service.createNewAccount(
                new OidcUserClaims("sub-viewer", "viewer@example.com", "Viewer User", null),
                false,
                now));

        assertThat(admin.getId()).isNotBlank();
        assertThat(admin.isEnabled()).isTrue();
        assertThat(admin.getAuthorities()).containsExactly("ROLE_ADMIN");
        assertThat(viewer.isEnabled()).isFalse();
        assertThat(viewer.getAuthorities()).containsExactly("ROLE_VIEWER");
        assertThat(repository.count()).isEqualTo(2L);
        assertThat(repository.countEnabledByRole("ROLE_ADMIN")).isEqualTo(1L);

        List<LuixAppUser> all = service.listUsers();
        assertThat(all).hasSize(2);
        assertThat(all.get(0).getEmail()).isEqualTo("admin@example.com");
        assertThat(all.get(1).getAuthorities()).containsExactly("ROLE_VIEWER");
    }

    @Test
    void autoEnableNewUsersEnablesNonAdminUsersWhenConfigured() {
        properties.setAutoEnableNewUsers(true);
        LuixAppUser user = service.save(service.createNewAccount(
                new OidcUserClaims("sub-u2", "u2@example.com", "User Two", null),
                false,
                Instant.now()));

        assertThat(user.isEnabled()).isTrue();
        assertThat(user.getAuthorities()).containsExactly("ROLE_VIEWER");
    }

    @Test
    void providerRolesDecideWhoSignsInAndWithWhichRole() {
        LuixAppUser before = service.save(service.createNewAccount(
                new OidcUserClaims("sub-old", "old@example.com", "Old", null), true, Instant.now()));
        assertThat(service.admitsSession(before)).isTrue();

        properties.setProviderRoles(Map.of("app:admin", "ROLE_ADMIN", "app:viewer", "ROLE_VIEWER"));
        PassportOidcUserService<LuixAppUser> signIn = new PassportOidcUserService<>(service);

        // Sessions from before the change end, although the stored role is still there.
        assertThat(service.admitsSession(before)).isFalse();
        assertThat(service.restoresAccountFromSession()).isFalse();

        // Neither roles of other applications nor names of authorities give access, and nothing is stored.
        for (Object roles : new Object[]{null, List.of(), List.of("other:admin", "ROLE_ADMIN"), "admin"}) {
            assertThatThrownBy(() -> signIn.syncUserOnLogin(oidcUser("sub-new", roles)))
                    .isInstanceOf(OAuth2AuthenticationException.class)
                    .satisfies(e -> assertThat(((OAuth2AuthenticationException) e).getError().getErrorCode())
                            .isEqualTo(PassportOidcUserService.ACCESS_DENIED_ERROR));
        }
        assertThat(repository.count()).isEqualTo(1L);

        LuixAppUser viewer = signIn.syncUserOnLogin(oidcUser("sub-new", List.of("app:viewer", "other:admin")));
        assertThat(viewer.isEnabled()).isTrue();
        assertThat(viewer.getAuthorities()).containsExactlyInAnyOrder("ROLE_VIEWER", "app:viewer");
        assertThat(service.getApplicationRoles(viewer)).containsExactly("ROLE_VIEWER");
        assertThat(service.admitsSession(repository.findById(viewer.getId()).orElseThrow())).isTrue();

        // The next sign-in replaces the roles, in both directions.
        LuixAppUser admin = signIn.syncUserOnLogin(oidcUser("sub-old", List.of("app:admin")));
        assertThat(admin.getId()).isEqualTo(before.getId());
        assertThat(admin.getAuthorities()).containsExactlyInAnyOrder("ROLE_ADMIN", "app:admin");
        assertThat(signIn.syncUserOnLogin(oidcUser("sub-new", List.of("app:admin"))).hasAuthority("ROLE_ADMIN")).isTrue();
        assertThat(signIn.syncUserOnLogin(oidcUser("sub-new", List.of("app:viewer"))).hasAuthority("ROLE_ADMIN")).isFalse();

        // Roles cannot be edited, but users can still be disabled, and signing in does not enable them.
        LuixUserManagementController controller = new LuixUserManagementController(service);
        assertThat(controller.availableRoles().rolesManaged()).isTrue();
        Authentication adminAuth = oidcAuth("sub-old", "old@example.com");
        assertThatThrownBy(() -> service.updateUser(adminAuth, viewer.getId(), Set.of("ROLE_ADMIN"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("identity provider");
        LuixUserManagementController.UserSummary disabled = controller.updateByIdOrEmail(viewer.getId(),
                new LuixUserManagementController.UpdateUserRequest(null, null, null, Set.of("ROLE_VIEWER"), null, false),
                adminAuth);
        assertThat(disabled.enabled()).isFalse();
        assertThat(disabled.roleIds()).containsExactly("ROLE_VIEWER");
        assertThat(signIn.syncUserOnLogin(oidcUser("sub-new", List.of("app:viewer"))).isEnabled()).isFalse();
    }

    private static OidcUser oidcUser(String sub, Object roles) {
        Map<String, Object> claims = new HashMap<>(Map.of("sub", sub, "name", sub));
        if (roles != null) {
            claims.put("roles", roles);
        }
        return new DefaultOidcUser(List.of(),
                new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60), claims), "sub");
    }

    @Test
    void updatesPreferencesAndNormalizesTimezoneAndTimeFormat() {
        service.save(service.createNewAccount(
                new OidcUserClaims("sub-1", "u1@example.com", "User One", null),
                true,
                Instant.now()));

        Authentication auth = oidcAuth("sub-1", "u1@example.com");
        LuixAccountService.UserPreferences saved = service.updatePreferences(auth, "Asia/Shanghai", "12h");
        assertThat(saved.timeZoneId()).isEqualTo("Asia/Shanghai");
        assertThat(saved.timeFormatId()).isEqualTo("12H");

        LuixAccountService.UserPreferences resetToAuto = service.updatePreferences(auth, "  ", "INVALID");
        assertThat(resetToAuto.timeZoneId()).isNull();
        assertThat(resetToAuto.timeFormatId()).isEqualTo("24H");

        assertThatThrownBy(() -> service.updatePreferences(auth, "Mars/Olympus", "24H"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Mars/Olympus");
    }

    @Test
    void enforcesAdminGuardsAndRoleValidation() {
        LuixAppUser admin = service.save(service.createNewAccount(
                new OidcUserClaims("sub-admin", "admin@example.com", "Admin", null),
                true,
                Instant.now()));
        LuixAppUser viewer = service.save(service.createNewAccount(
                new OidcUserClaims("sub-viewer", "viewer@example.com", "Viewer", null),
                false,
                Instant.now()));

        Authentication adminAuth = oidcAuth("sub-admin", "admin@example.com");

        // Self-lockout protections
        assertThatThrownBy(() -> service.updateUser(adminAuth, admin.getId(), Set.of("ROLE_VIEWER"), null))
                .isInstanceOf(AdminUserGuardException.class);
        assertThatThrownBy(() -> service.updateUser(adminAuth, admin.getId(), null, false))
                .isInstanceOf(AdminUserGuardException.class);
        assertThatThrownBy(() -> service.deleteUser(adminAuth, admin.getId()))
                .isInstanceOf(AdminUserGuardException.class);

        // Unsupported role rejected
        assertThatThrownBy(() -> service.updateUser(adminAuth, viewer.getId(), Set.of("ROLE_SUPER_HACKER"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("Unsupported role");

        // Valid update by email & delete by ID
        LuixAppUser promoted = service.updateUser(adminAuth, "VIEWER@example.com", Set.of("ROLE_ADMIN", "ROLE_USER"), false);
        assertThat(promoted.getAuthorities()).containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_USER");
        assertThat(promoted.isEnabled()).isFalse();

        service.deleteUser(adminAuth, viewer.getId());
        assertThat(repository.count()).isEqualTo(1L);
    }

    @Test
    void accountControllerSupportsCustomizerAndExcludesAvatarUpload() {
        service.save(service.createNewAccount(
                new OidcUserClaims("sub-1", "u1@example.com", "Alice", "https://img/alice.png"),
                true,
                Instant.now()));

        LuixAccountResponseCustomizer customizer = (user, extra) -> extra.put("customFlag", "enabled-for-" + user.getOidcSub());
        LuixAccountController controller = new LuixAccountController(service, properties, List.of(customizer));

        Authentication auth = oidcAuth("sub-1", "u1@example.com");
        assertThat(controller.getCurrentUser(new MockHttpServletRequest(), auth).getBody())
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsEntry("email", "u1@example.com")
                .containsEntry("name", "Alice")
                .containsEntry("picture", "https://img/alice.png")
                .containsEntry("timeFormatId", "24H")
                .containsEntry("isAdmin", true)
                .containsEntry("customFlag", "enabled-for-sub-1");

        // What is left out stays, and null clears the time zone.
        assertThat(controller.updateCurrentUser(
                Map.of("timeZoneId", "Europe/Budapest", "timeFormatId", "12H"), new MockHttpServletRequest(), auth).getBody())
                .isEqualTo(new LuixAccountService.UserPreferences("Europe/Budapest", "12H"));
        assertThat(controller.updateCurrentUser(
                Map.of("timeFormatId", "24H"), new MockHttpServletRequest(), auth).getBody())
                .isEqualTo(new LuixAccountService.UserPreferences("Europe/Budapest", "24H"));
        assertThat(controller.updateCurrentUser(
                Collections.singletonMap("timeZoneId", null), new MockHttpServletRequest(), auth).getBody())
                .isEqualTo(new LuixAccountService.UserPreferences(null, "24H"));

        assertThat(controller.findSupportedTimeZones().getBody())
                .contains(new TimeZoneOption("Asia/Shanghai", "Asia/Shanghai (+08:00)", "+08:00"));
    }

    @Test
    void accountControllerTellsThatNobodyIsSignedIn() {
        LuixAccountController controller = new LuixAccountController(service, properties, List.of());

        for (Authentication auth : new Authentication[]{null, oidcAuth("unknown", "unknown@example.com")}) {
            assertThat(controller.getCurrentUser(new MockHttpServletRequest(), auth).getStatusCode().value()).isEqualTo(401);
            assertThat(controller.updateCurrentUser(Map.of(), new MockHttpServletRequest(), auth).getStatusCode().value())
                    .isEqualTo(401);
        }
    }

    @Test
    void userManagementSupportsAvailableRolesAndBatchOperations() {
        LuixAppUser admin = service.save(service.createNewAccount(
                new OidcUserClaims("sub-admin", "admin@example.com", "Admin", null),
                true,
                Instant.now()));
        LuixAppUser u1 = service.save(service.createNewAccount(
                new OidcUserClaims("sub-u1", "u1@example.com", "User One", null),
                false,
                Instant.now()));
        LuixAppUser u2 = service.save(service.createNewAccount(
                new OidcUserClaims("sub-u2", "u2@example.com", "User Two", null),
                false,
                Instant.now()));

        LuixUserManagementController controller = new LuixUserManagementController(service);
        LuixUserManagementController.AvailableRolesResponse available = controller.availableRoles();
        assertThat(available.singleRole()).isFalse();
        assertThat(available.rolesManaged()).isFalse();
        assertThat(available.roles()).containsExactly(
                new LuixUserManagementController.RoleOption("ROLE_ADMIN", "ADMIN", "Admin"),
                new LuixUserManagementController.RoleOption("ROLE_USER", "USER", "User"),
                new LuixUserManagementController.RoleOption("ROLE_VIEWER", "VIEWER", "Viewer")
        );

        Authentication adminAuth = oidcAuth("sub-admin", "admin@example.com");

        // Self-disable in batch must be rejected
        assertThatThrownBy(() -> controller.batchUpdateStatus(
                new LuixUserManagementController.BatchStatusRequest(List.of(admin.getId(), u1.getId()), false),
                adminAuth))
                .isInstanceOf(AdminUserGuardException.class);

        // Batch enable then disable u1 & u2
        LuixUserManagementController.BatchOperationResult enabled = controller.batchUpdateStatus(
                new LuixUserManagementController.BatchStatusRequest(List.of(u1.getId(), u2.getId()), true),
                adminAuth);
        assertThat(enabled.affectedCount()).isEqualTo(2);
        assertThat(repository.findById(u1.getId()).orElseThrow().isEnabled()).isTrue();
        assertThat(repository.findById(u2.getId()).orElseThrow().isEnabled()).isTrue();

        LuixUserManagementController.BatchOperationResult disabled = controller.batchUpdateStatus(
                new LuixUserManagementController.BatchStatusRequest(List.of(u1.getId(), u2.getId()), false),
                adminAuth);
        assertThat(disabled.affectedCount()).isEqualTo(2);
        assertThat(repository.findById(u1.getId()).orElseThrow().isEnabled()).isFalse();
        assertThat(repository.findById(u2.getId()).orElseThrow().isEnabled()).isFalse();

        // Batch delete u1 & u2
        LuixUserManagementController.BatchOperationResult deleted = controller.batchDelete(
                new LuixUserManagementController.BatchDeleteRequest(List.of(u1.getId(), u2.getId())),
                adminAuth);
        assertThat(deleted.affectedCount()).isEqualTo(2);
        assertThat(repository.count()).isEqualTo(1L);
    }

    @Test
    void autoConfigurationActivatesOnlyWhenExplicitlyEnabled() {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(LuixAccountAutoConfiguration.class))
                .withBean(JdbcClient.class, () -> jdbcClient);

        runner.run(ctx -> {
            assertThat(ctx).doesNotHaveBean(LuixAppUserRepository.class);
            assertThat(ctx).doesNotHaveBean(LuixAccountService.class);
        });

        runner.withPropertyValues(
                "luix.account.enabled=true",
                "luix.account.default-role=ROLE_VIEWER",
                "luix.account.available-roles=ROLE_ADMIN,ROLE_VIEWER"
        ).withInitializer(ctx -> addYaml(ctx, """
                luix:
                  account:
                    provider-roles:
                      "[my-app:admin]": ROLE_ADMIN
                """)
        ).run(ctx -> {
            assertThat(ctx).hasSingleBean(LuixAppUserRepository.class);
            assertThat(ctx).hasSingleBean(LuixAccountService.class);
            assertThat(ctx).hasSingleBean(PassportOidcUserService.class);
            assertThat(ctx).hasSingleBean(LuixAccountController.class);
            assertThat(ctx).hasSingleBean(LuixUserManagementController.class);
            assertThat(ctx.getBean(LuixAccountProperties.class).getProviderRoles())
                    .containsExactly(Map.entry("my-app:admin", "ROLE_ADMIN"));
        });
    }

    private static void addYaml(ConfigurableApplicationContext context, String yaml) {
        try {
            new YamlPropertySourceLoader().load("yaml", new ByteArrayResource(yaml.getBytes(StandardCharsets.UTF_8)))
                    .forEach(context.getEnvironment().getPropertySources()::addFirst);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Authentication oidcAuth(String sub, String email) {
        OidcIdToken token = new OidcIdToken("token", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("sub", sub, "email", email));
        OidcUser principal = new DefaultOidcUser(List.of(), token, "sub");
        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn(principal);
        return auth;
    }
}
