package dev.dhanush.ledgercore.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;

/**
 * Stateless JWT resource server with role-based access.
 *
 * <pre>
 *   CUSTOMER  read accounts, balances, statements, transfers; create transfers
 *   AUDITOR   read everything (incl. journal and reconciliation); run reconciliation; cannot change money
 *   OPERATOR  everything: create accounts, post journal entries, reverse transfers
 * </pre>
 * Anything not listed is denied. The HS256 secret comes from configuration and the application refuses to start
 * without one of at least 32 bytes. In production, replace the shared secret with an external identity provider
 * (issuer-uri / JWK set) and keep the same role mapping.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    SecretKey jwtSecretKey(@Value("${app.security.jwt-secret:}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("app.security.jwt-secret (env JWT_SECRET) must be set and at least 32 bytes long");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey jwtSecretKey, @Value("${app.security.issuer:ledgercore-local}") String issuer) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(jwtSecretKey).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return decoder;
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey jwtSecretKey) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(jwtSecretKey));
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthenticationConverter converter) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/actuator/health/**", "/actuator/info", "/actuator/prometheus").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/dev-token").permitAll()
                        // reads that customers must not see
                        .requestMatchers(HttpMethod.GET, "/api/v1/reconciliation/**", "/api/v1/journal-entries/**")
                        .hasAnyRole(Roles.AUDITOR, Roles.OPERATOR)
                        .requestMatchers(HttpMethod.GET, "/api/v1/**")
                        .hasAnyRole(Roles.CUSTOMER, Roles.AUDITOR, Roles.OPERATOR)
                        // writes
                        .requestMatchers(HttpMethod.POST, "/api/v1/transfers").hasAnyRole(Roles.CUSTOMER, Roles.OPERATOR)
                        .requestMatchers(HttpMethod.POST, "/api/v1/transfers/*/compensate").hasRole(Roles.OPERATOR)
                        .requestMatchers(HttpMethod.POST, "/api/v1/reconciliation/**").hasAnyRole(Roles.AUDITOR, Roles.OPERATOR)
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts", "/api/v1/journal-entries").hasRole(Roles.OPERATOR)
                        .requestMatchers(HttpMethod.PATCH, "/api/v1/accounts/*/deactivate").hasRole(Roles.OPERATOR)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(converter)));
        return http.build();
    }
}
