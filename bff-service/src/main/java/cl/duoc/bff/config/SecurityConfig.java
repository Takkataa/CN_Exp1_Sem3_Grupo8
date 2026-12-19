package cl.duoc.bff.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Seguridad del BFF (Examen): Spring Security como OAuth2 Resource Server con los
 * access tokens de Azure AD B2C (firma, emisor, audiencia, vigencia y scope tickets.access).
 *
 * <ul>
 *   <li>ADMIN o CLIENTE: ver eventos, comprar entradas, ver sus compras y descargar su comprobante.</li>
 *   <li>Solo ADMIN: agregar eventos y consumir la cola de confirmaciones.</li>
 *   <li>Público: el frontend ({@code /app/}) y el estado de salud ({@code /actuator/health}).</li>
 * </ul>
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${azure.b2c.jwk-set-uri}")
    private String jwkSetUri;

    @Value("${azure.b2c.issuer}")
    private String issuer;

    @Value("${azure.b2c.audience}")
    private String audience;

    @Value("${azure.b2c.scope:tickets.access}")
    private String scope;

    @Value("${azure.b2c.role-claim:extension_ticketRole}")
    private String roleClaim;

    @Value("${seguridad.origen.secreto:}")
    private String origenSecreto;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            // Rechaza las llamadas a /api/** que no vienen de API Gateway
            .addFilterBefore(new OrigenSecretoFilter(origenSecreto), BearerTokenAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers("/app", "/app/**", "/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/bff/eventos").hasAnyRole("ADMIN", "CLIENTE")
                .requestMatchers(HttpMethod.POST, "/api/bff/eventos").hasRole("ADMIN")
                // Consumir la cola de confirmaciones: solo ADMIN (va antes de /compras/**)
                .requestMatchers("/api/bff/compras/confirmaciones").hasRole("ADMIN")
                .requestMatchers("/api/bff/compras", "/api/bff/compras/**").hasAnyRole("ADMIN", "CLIENTE")
                .requestMatchers("/api/**").hasRole("ADMIN")
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder())
                    .jwtAuthenticationConverter(jwtAuthenticationConverter())));
        return http.build();
    }

    @Bean
    public JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();
        OAuth2TokenValidator<Jwt> conIssuer = JwtValidators.createDefaultWithIssuer(issuer);
        OAuth2TokenValidator<Jwt> conAudience = jwt -> jwt.getAudience() != null && jwt.getAudience().contains(audience)
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "aud inválido", null));
        // Solo access tokens: deben traer el scope de la API en el claim scp
        OAuth2TokenValidator<Jwt> conScope = jwt -> {
            String scp = jwt.getClaimAsString("scp");
            return scp != null && Arrays.asList(scp.split(" ")).contains(scope)
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                        "Se requiere un access token con el scope " + scope, null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(conIssuer, conAudience, conScope));
        return decoder;
    }

    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(this::roles);
        return converter;
    }

    /** Solo el valor "admin" da ROLE_ADMIN; cualquier otro valor o la ausencia del claim es CLIENTE. */
    private Collection<GrantedAuthority> roles(Jwt jwt) {
        String valor = jwt.getClaimAsString(roleClaim);
        String rol = valor != null && valor.trim().equalsIgnoreCase("admin") ? "ROLE_ADMIN" : "ROLE_CLIENTE";
        return List.of(new SimpleGrantedAuthority(rol));
    }
}
