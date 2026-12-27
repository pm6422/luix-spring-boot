package com.luixtech.boot.account;

import com.luixtech.boot.web.ApiError;
import com.luixtech.core.time.TimeZoneCatalog;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Shared REST controller for current account lookup, display preference updates (timezone &amp; time format),
 * and supported timezone catalog.
 */
@RestController
public class LuixAccountController {

    private final LuixAccountService accountService;
    private final LuixAccountProperties properties;
    private final List<LuixAccountResponseCustomizer> responseCustomizers;

    public LuixAccountController(LuixAccountService accountService,
                                 LuixAccountProperties properties,
                                 List<LuixAccountResponseCustomizer> responseCustomizers) {
        this.accountService = accountService;
        this.properties = properties;
        this.responseCustomizers = responseCustomizers != null ? List.copyOf(responseCustomizers) : List.of();
    }

    @GetMapping("/api/users/me")
    public ResponseEntity<?> getCurrentUser(HttpServletRequest request, Authentication authentication) {
        Optional<LuixAppUser> userOpt = resolveUser(request, authentication);
        if (userOpt.isEmpty()) {
            return unauthorized();
        }
        LuixAppUser user = userOpt.get();
        List<String> roleIds = accountService.getApplicationRoles(user);
        boolean isAdmin = user.hasAuthority(properties.getAdminRole());
        String displayName = (user.getDisplayName() != null && !user.getDisplayName().isBlank())
                ? user.getDisplayName()
                : user.getEmail();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", user.getId());
        payload.put("name", displayName);
        payload.put("email", user.getEmail());
        payload.put("picture", user.getPictureUrl());
        payload.put("timeZoneId", (user.getTimeZoneId() != null && !user.getTimeZoneId().isBlank()) ? user.getTimeZoneId() : null);
        payload.put("timeFormatId", LuixAccountService.normalizeTimeFormat(user.getTimeFormatId()));
        payload.put("enabled", user.isEnabled());
        payload.put("roleIds", roleIds);
        payload.put("isAdmin", isAdmin);

        for (LuixAccountResponseCustomizer customizer : responseCustomizers) {
            customizer.customize(user, payload);
        }
        return ResponseEntity.ok(payload);
    }

    /** Keeps what the body leaves out; a time zone of null follows the browser. */
    @PatchMapping("/api/users/me")
    public ResponseEntity<?> updateCurrentUser(@RequestBody Map<String, String> body,
                                               HttpServletRequest request,
                                               Authentication authentication) {
        Optional<LuixAppUser> userOpt = resolveUser(request, authentication);
        if (userOpt.isEmpty()) {
            return unauthorized();
        }
        LuixAppUser user = userOpt.get();
        LuixAccountService.UserPreferences saved = accountService.updatePreferences(
                authentication,
                body.getOrDefault("timeZoneId", user.getTimeZoneId()),
                body.getOrDefault("timeFormatId", user.getTimeFormatId()));
        return ResponseEntity.ok(saved);
    }

    @GetMapping("/api/time-zones")
    public ResponseEntity<List<Map<String, String>>> findSupportedTimezones() {
        List<Map<String, String>> timezones = TimeZoneCatalog.listSupportedTimeZones().stream()
                .map(opt -> Map.of("dictCode", opt.id(), "dictName", opt.label()))
                .toList();
        return ResponseEntity.ok(timezones);
    }

    private Optional<LuixAppUser> resolveUser(HttpServletRequest request, Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return Optional.empty();
        }
        return accountService.resolveCurrentUser(request, authentication);
    }

    private static ResponseEntity<ApiError> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiError.of("UNAUTHORIZED", "Authentication required"));
    }
}
