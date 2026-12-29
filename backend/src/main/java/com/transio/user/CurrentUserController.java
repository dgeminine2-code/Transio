package com.transio.user;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/users/me")
@SecurityRequirement(name = "transioBearer")
@ApiResponse(responseCode = "401", description = "An active authenticated session is required")
class CurrentUserController {
    record Profile(UUID id, String email, String fullName, String role) {
        static Profile from(AccountDirectory.Account account) {
            return new Profile(account.id(), account.email(), account.fullName(), account.authorityRole());
        }
    }

    record ProfileUpdate(@NotBlank @Size(max = 120)
                         @Pattern(regexp = "(?=.*[^\\p{Z}\\s])[^\\p{Cc}]+") String fullName) {}

    private final UserManagement users;
    private final Validator validator;
    private final ObjectMapper requests;

    CurrentUserController(UserManagement users, Validator validator, ObjectMapper json) {
        this.users = users;
        this.validator = validator;
        // Apply strict payload rules only to User writes, without changing the existing Auth contract.
        requests = json.copy()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
        requests.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        requests.coercionConfigFor(LogicalType.Integer)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        requests.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
    }

    @GetMapping
    @Operation(summary = "Get the signed-in user's profile")
    ResponseEntity<Profile> profile(Principal caller) {
        return reply(users.profile(id(caller)).map(Profile::from).orElseThrow(CurrentUserController::unauthorized));
    }

    @PatchMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Update the signed-in user's display name", requestBody =
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = ProfileUpdate.class))))
    @ApiResponse(responseCode = "400", description = "Invalid display name or unsupported field")
    ResponseEntity<Profile> rename(Principal caller, @RequestBody JsonNode body) {
        var update = read(body, ProfileUpdate.class);
        return reply(users.rename(id(caller), update.fullName().strip()).map(Profile::from)
                .orElseThrow(CurrentUserController::unauthorized));
    }

    @GetMapping("/preferences")
    @Operation(summary = "Get the signed-in user's effective preferences")
    ResponseEntity<UserPreferences> preferences(Principal caller) {
        return reply(users.findPreferences(id(caller)).orElseThrow(CurrentUserController::unauthorized));
    }

    @PutMapping(path = "/preferences", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Replace the signed-in user's preferences; omitted fields return to defaults", requestBody =
            @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
                    content = @Content(schema = @Schema(implementation = UserPreferences.class))))
    @ApiResponse(responseCode = "400", description = "Invalid preference value or unsupported field")
    ResponseEntity<UserPreferences> replacePreferences(Principal caller, @RequestBody JsonNode body) {
        return reply(users.replacePreferences(id(caller), read(body, UserPreferences.class))
                .orElseThrow(CurrentUserController::unauthorized));
    }

    private <T> T read(JsonNode body, Class<T> type) {
        if (!body.isObject()) {
            throw invalid();
        }
        try {
            T data = requests.treeToValue(body, type);
            if (!validator.validate(data).isEmpty()) {
                throw invalid();
            }
            return data;
        } catch (JsonProcessingException error) {
            throw invalid();
        }
    }

    private static UUID id(Principal caller) {
        return UUID.fromString(caller.getName());
    }

    private static <T> ResponseEntity<T> reply(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }

    private static ResponseStatusException unauthorized() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid user data");
    }
}
