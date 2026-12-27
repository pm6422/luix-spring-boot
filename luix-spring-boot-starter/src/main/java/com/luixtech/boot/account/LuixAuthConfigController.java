package com.luixtech.boot.account;

import com.luixtech.boot.oidc.PassportPaths;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/**
 * Tells a page how to sign in. Needs no signed-in user.
 */
@RestController
public class LuixAuthConfigController {

    private final AuthConfig config;

    public LuixAuthConfigController(ClientRegistration registration, LuixAccountProperties properties) {
        this.config = new AuthConfig(
                "oidc",
                PassportPaths.LOGIN,
                origin(registration.getProviderDetails().getIssuerUri()),
                properties.isRolesManaged());
    }

    @GetMapping(PassportPaths.CONFIG)
    public AuthConfig getAuthConfig() {
        return config;
    }

    private static String origin(String address) {
        if (address == null) {
            return null;
        }
        URI uri = URI.create(address);
        return uri.getScheme() != null && uri.getAuthority() != null ? uri.getScheme() + "://" + uri.getAuthority() : null;
    }

    /**
     * @param oidcOrigin   where the logo of the identity provider is
     * @param rolesManaged whether the identity provider assigns the roles, so that they cannot be edited here
     */
    public record AuthConfig(String mode, String oidcLoginUrl, String oidcOrigin, boolean rolesManaged) {
    }
}
