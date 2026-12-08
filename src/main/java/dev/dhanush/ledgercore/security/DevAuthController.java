package dev.dhanush.ledgercore.security;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Issues demo tokens so the API can be explored without an identity provider.
 * Exists only when {@code app.security.dev-token.enabled=true}; it is OFF by default and must stay off in production.
 */
@RestController
@RequestMapping("/api/v1/auth")
@ConditionalOnProperty(name = "app.security.dev-token.enabled", havingValue = "true")
public class DevAuthController {
    private static final Duration TTL = Duration.ofHours(1);

    public record TokenRequest(@NotBlank @Size(max = 100) String subject, @NotEmpty List<String> roles) {
    }

    public record TokenResponse(String token, String tokenType, long expiresInSeconds) {
    }

    private final JwtEncoder encoder;
    private final String issuer;

    public DevAuthController(JwtEncoder encoder, @Value("${app.security.issuer:ledgercore-local}") String issuer) {
        this.encoder = encoder;
        this.issuer = issuer;
    }

    @PostMapping("/dev-token")
    public TokenResponse issue(@Valid @RequestBody TokenRequest request) {
        for (String role : request.roles()) {
            if (!Roles.ALL.contains(role)) {
                throw new IllegalArgumentException("Unknown role: " + role + " (allowed: CUSTOMER, AUDITOR, OPERATOR)");
            }
        }
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .subject(request.subject())
                .issuedAt(now)
                .expiresAt(now.plus(TTL))
                .claim("roles", request.roles())
                .build();
        String token = encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
        return new TokenResponse(token, "Bearer", TTL.toSeconds());
    }
}
