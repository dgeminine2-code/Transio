package com.transio.auth;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Component;

@Component
class AccessTokens {
    static final String ISSUER = "transio";
    static final String AUDIENCE = "transio-api";

    private final JwtEncoder encoder;
    private final AuthProperties properties;

    AccessTokens(JwtEncoder encoder, AuthProperties properties) {
        this.encoder = encoder;
        this.properties = properties;
    }

    Jwt issue(AuthSession session, Instant now) {
        var issued = now.truncatedTo(ChronoUnit.SECONDS);
        var expiry = issued.plus(properties.accessTtl());
        if (expiry.isAfter(session.expiresAt())) {
            expiry = session.expiresAt();
        }
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER).audience(List.of(AUDIENCE))
                .subject(session.userId().toString()).claim("sid", session.id().toString())
                .claim("token_use", "access").id(UUID.randomUUID().toString())
                .issuedAt(issued).notBefore(issued).expiresAt(expiry).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
    }
}
