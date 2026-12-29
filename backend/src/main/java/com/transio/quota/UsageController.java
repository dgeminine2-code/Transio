package com.transio.quota;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class UsageController {
    private final QuotaService quota;

    UsageController(QuotaService quota) {
        this.quota = quota;
    }

    @GetMapping("/api/v1/users/me/usage")
    @Operation(summary = "Read the authenticated account's current usage, reservations and limits")
    @SecurityRequirement(name = "transioBearer")
    ResponseEntity<List<QuotaService.Balance>> current(Principal principal) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(quota.usage(UUID.fromString(principal.getName())));
    }
}
