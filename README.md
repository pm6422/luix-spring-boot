# luix-spring-boot

Small Java 25 and Spring Boot 4 toolkit for Luixtech services, the counterpart of [luix-go](https://github.com/pm6422/luix-go).

## Usage

```xml
<dependency>
    <groupId>com.luixtech</groupId>
    <artifactId>luix-spring-boot-starter</artifactId>
    <version>1.10.0</version>
</dependency>
```

Without Spring, use `luix-core` with the same version; it has no dependencies. In the starter, all integrations are optional, and your own beans replace the provided ones.

## Modules

### `luix-core`

| Package | Class | Purpose |
|---|---|---|
| `com.luixtech.core.id` | `TsidGenerator` | Thread-safe 64-bit numeric TSID generator (`2020-01-01Z` epoch, 42-bit ms + 10-bit node + 12-bit monotonic counter, bit-compatible with `tsid-creator`). |
| `com.luixtech.core.crypto` | `AesGcmCrypto` | AES-256-GCM authenticated encryption (SHA-256 key derivation, 12B IV, 128-bit tag), supporting `STANDARD_BASE64`, `URL_SAFE_BASE64`, and `decryptOrRaw(...)`. |
| `com.luixtech.core.ntfy` | `NtfyClient`, `NtfyMessage`, `NtfyAction` | Pure JDK `HttpClient` ntfy JSON API publisher with full UTF-8 / CJK / emoji support, Bearer auth, tags, icons, and view actions. |
| `com.luixtech.core.time` | `TimeZoneCatalog`, `TimeZoneOption` | Canonical IANA time zone catalog with formatted UTC offsets, zone validation, and locale normalization. |

### `luix-spring-boot-starter`

| Feature | Classes | Config Prefix |
|---|---|---|
| **Luix Passport OIDC** | `PassportOidcSupport`, `OidcUserClaims`, `PassportOidcAutoConfiguration`, `OidcAccount`, `OidcAccountStore`, `PassportOidcUserService`, `OidcUserSessionSyncFilter`, `CurrentOidcAccountResolver`, `PassportSecurityConfigurer`, `PassportPaths`, `BackchannelLogoutFilter`, `RevokedOidcSessions` | `luix.oidc.*` |
| **Admin User Safety Guard** | `AdminUserGuard`, `AdminUserGuardException` | Static utilities |
| **REST Error Handling** | `ApiError`, `LuixRestExceptionHandler`, `LuixErrorAttributes` | Base `@RestControllerAdvice` |
| **Transaction Hook** | `TransactionAfterCommit` | Static utility |
| **Startup Summary Banner** | `StartupBannerLogger`, `StartupBannerAutoConfiguration` | `luix.banner.*` |
| **Bounded `RestClient` Timeouts** | `RestClientTimeoutAutoConfiguration` | `luix.http.*` |
| **jOOQ Helpers** | `JooqTypeSupport`, `JooqSortSupport` | Static utilities |

## Addresses

`PassportSecurityConfigurer` and the account module (`luix.account.enabled=true`) use the same addresses as `luix-go`:

| Address | Purpose |
|---|---|
| `GET /api/auth/config` | How to sign in: `mode`, `oidcLoginUrl`, `oidcOrigin`, `rolesManaged`; must be permitted for guests |
| `GET /api/auth/login` | Goes to Passport; passes on `prompt`, `theme` (`dark`, `light`, `system`) and `lang` (as `ui_locales`) |
| `GET /api/auth/callback` | Redirect URI in Passport |
| `POST /api/auth/logout` | Signs out |
| `POST /api/auth/backchannel-logout` | Back-channel logout URI in Passport |
| `GET /api/users/me` | The signed-in user; 401 for a guest |
| `PATCH /api/users/me` | Saves the display preferences that are in the body |
| `GET /api/time-zones` | Time zones to choose from: `id`, `label`, `offset` |

Every other address below `/api/users` is for admins, so permit `/api/users/me` for signed-in users first.

## Configuration

Everything is optional:

```yaml
luix:
  banner:
    enabled: true
    template-location: config/banner-app.txt
  http:
    enabled: true
    connect-timeout: 10s
    read-timeout: 20s
  oidc:
    enabled: true
    id-token-jws-algorithm: ES384
    allow-at-jwt-type: true
  account:
    enabled: false
    # Optional: let the identity provider decide who may sign in and with which role.
    # Needs the `roles` scope. Without it, roles are managed in the application.
    provider-roles:
      "[my-app:admin]": ROLE_ADMIN
      "[my-app:user]": ROLE_USER
```

## Development

```bash
./mvnw clean install -B      # installs a local version for testing in an application
```

Push a tag such as `v1.0.0` to publish to Maven Central ([maven-publish.yml](.github/workflows/maven-publish.yml)). The repository needs the secrets `MAVEN_CENTRAL_USERNAME`, `MAVEN_CENTRAL_PASSWORD`, `MAVEN_GPG_PRIVATE_KEY` and `MAVEN_GPG_PASSPHRASE`.
