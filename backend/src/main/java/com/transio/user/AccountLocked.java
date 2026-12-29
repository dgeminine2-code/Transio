package com.transio.user;

import java.time.Instant;
import java.util.UUID;

/** Synchronous lifecycle event published inside the account write transaction. */
public record AccountLocked(UUID userId, Instant occurredAt) {}
