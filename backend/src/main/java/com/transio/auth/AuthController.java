package com.transio.auth;

import com.transio.user.AccountDirectory;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
@SecurityScheme(name = "transioBearer", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
class AuthController {
    static final String EMAIL_PATTERN = "[!-~]+";

    record Registration(@NotBlank @Email(regexp = EMAIL_PATTERN) @Size(max = 254) String email,
                        @NotBlank @Size(max = 120) String fullName,
                        @NotBlank @Size(max = 72) String password) {}

    record Login(@NotBlank @Email(regexp = EMAIL_PATTERN) @Size(max = 254) String email,
                 @NotBlank @Size(max = 72) String password) {}

    record Refresh(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String refreshToken) {}

    record Profile(UUID id, String email, String fullName, String role) {
        static Profile from(AccountDirectory.Account account) {
            return new Profile(account.id(), account.email(), account.fullName(), account.authorityRole());
        }
    }

    private final AuthenticationService auth;

    AuthController(AuthenticationService auth) {
        this.auth = auth;
    }

    @PostMapping(path = "/auth/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Profile> register(@Valid @RequestBody Registration request) {
        if (!PasswordPolicy.suitableForRegistration(request.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid password length or format");
        }
        try {
            var profile = Profile.from(auth.register(request.email(), request.fullName(), request.password()));
            return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(profile);
        } catch (AccountDirectory.AccountConflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Account already exists");
        }
    }

    @PostMapping(path = "/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AuthenticationService.Tokens> login(@Valid @RequestBody Login request) {
        if (!PasswordPolicy.fitsBcrypt(request.password())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid password length or format");
        }
        var tokens = auth.login(request.email(), request.password()).orElseThrow(AuthController::unauthorized);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tokens);
    }

    @PostMapping(path = "/auth/refresh", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AuthenticationService.Tokens> refresh(@Valid @RequestBody Refresh request) {
        var tokens = auth.refresh(request.refreshToken()).orElseThrow(AuthController::unauthorized);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(tokens);
    }

    @PostMapping("/auth/logout")
    @SecurityRequirement(name = "transioBearer")
    ResponseEntity<Void> logout(@AuthenticationPrincipal AuthSecurity.Principal principal) {
        auth.logout(principal.account().id(), principal.sessionId());
        return ResponseEntity.noContent().build();
    }

    @GetMapping({"/auth/me", "/admin/me"})
    @SecurityRequirement(name = "transioBearer")
    ResponseEntity<Profile> me(@AuthenticationPrincipal AuthSecurity.Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Profile.from(principal.account()));
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication failed");
    }
}
