package com.transio.admin;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.databind.JsonNode;
import com.transio.user.AccountDirectory.Status;
import com.transio.user.UserManagement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/users")
@SecurityRequirement(name = "transioBearer")
class AdminUserStatusController {
    record StatusUpdate(@NotBlank @Pattern(regexp = "ACTIVE|LOCKED") String status) {
        @JsonAnySetter
        void unsupportedField(String field, JsonNode value) {
            throw new IllegalArgumentException("Unsupported field");
        }
    }

    record AccountStatus(UUID id, Status status) {}

    private final UserManagement users;

    AdminUserStatusController(UserManagement users) {
        this.users = users;
    }

    @PatchMapping(path = "/{id}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Lock or unlock a standard user as the owner")
    @ApiResponse(responseCode = "400", description = "Invalid account ID, status or unsupported field")
    @ApiResponse(responseCode = "401", description = "An active authenticated session is required")
    @ApiResponse(responseCode = "403", description = "Owner authority required")
    @ApiResponse(responseCode = "404", description = "Account not found")
    @ApiResponse(responseCode = "409", description = "The owner account cannot be changed through this endpoint")
    ResponseEntity<AccountStatus> changeStatus(@PathVariable UUID id, @Valid @RequestBody StatusUpdate update) {
        try {
            var status = users.changeStatus(id, Status.valueOf(update.status()))
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found"));
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new AccountStatus(id, status));
        } catch (UserManagement.OwnerStatusProtected error) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The owner account is protected");
        }
    }
}
