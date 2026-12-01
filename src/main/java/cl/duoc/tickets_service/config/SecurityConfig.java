package cl.duoc.tickets_service.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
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
import org.springframework.security.web.SecurityFilterChain;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/**
 * Configuración de seguridad del microservicio (Semana 6).
 *
 * <p>La aplicación funciona como <b>OAuth2 Resource Server</b>: toda petición a
 * {@code /api/**} debe traer en la cabecera {@code Authorization: Bearer <token>}
 * un JWT emitido por <b>Azure AD B2C</b>. Si no viene o no es válido, responde 401.
 *
 * <p>Validaciones del token:
 * <ul>
 *   <li><b>Firma:</b> con las llaves públicas publicadas en el {@code jwks_uri} del User Flow.</li>
 *   <li><b>Issuer (iss):</b> debe ser el issuer del User Flow.</li>
 *   <li><b>Audience (aud):</b> debe contener el client ID del App Registration.</li>
 *   <li><b>Expiración (exp):</b> el token no puede estar vencido.</li>
 * </ul>
 *
 * <p>Autorización por rol: el custom claim {@code extension_ticketRole} (admin | cliente)
 * se convierte en las autoridades {@code ROLE_ADMIN} y {@code ROLE_CLIENTE}.
 * Si el rol no alcanza, Spring responde 403 Forbidden.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    /** URL con las llaves públicas para verificar la firma del token. */
    @Value("${azure.b2c.jwk-set-uri}")
    private String jwkSetUri;

    /** Emisor esperado del token (claim iss). */
    @Value("${azure.b2c.issuer}")
    private String issuer;

    /** Client ID del App Registration (claim aud). */
    @Value("${azure.b2c.audience}")
    private String audience;

    /** Nombre del custom claim que trae el rol del usuario. */
    @Value("${azure.b2c.role-claim}")
    private String roleClaim;

    /**
     * Reglas de acceso por endpoint.
     *
     * <ul>
     *   <li>ADMIN: modificar, eliminar, historial y estadísticas.</li>
     *   <li>ADMIN o CLIENTE: generar, consultar, subir a S3 y descargar tickets.</li>
     * </ul>
     * Las reglas más específicas van primero, porque Spring usa la primera que coincide.
     */
    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
            // API REST sin sesión ni formularios: el token viaja en cada petición
            .csrf(csrf -> csrf.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> auth
                // Reportes e historial: solo administradores
                .requestMatchers(HttpMethod.GET, "/api/tickets/estadisticas").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/tickets/evento/*/estadisticas").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/tickets/historial").hasRole("ADMIN")
                // Modificar y eliminar tickets: solo administradores
                .requestMatchers(HttpMethod.PUT, "/api/tickets/**").hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/tickets/**").hasRole("ADMIN")
                // Resto de la API: cualquier usuario con un rol válido del sistema
                .requestMatchers("/api/**").hasAnyRole("ADMIN", "CLIENTE")
                // Cualquier otra ruta también exige token
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt
                    .decoder(jwtDecoder())
                    .jwtAuthenticationConverter(jwtAuthenticationConverter())));
        return http.build();
    }

    /**
     * Decodificador que verifica firma, issuer, expiración y audience del JWT.
     *
     * @return decoder configurado con las llaves de Azure AD B2C
     */
    @Bean
    public JwtDecoder jwtDecoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri).build();

        // Validadores por defecto (exp, nbf) + issuer
        OAuth2TokenValidator<Jwt> conIssuer = JwtValidators.createDefaultWithIssuer(issuer);

        // El token debe haber sido emitido para esta aplicación
        OAuth2TokenValidator<Jwt> conAudience = jwt -> {
            List<String> aud = jwt.getAudience();
            if (aud != null && aud.contains(audience)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(
                    new OAuth2Error("invalid_token", "El token no fue emitido para esta API (aud)", null));
        };

        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(conIssuer, conAudience));
        return decoder;
    }

    /**
     * Convierte el token validado en un usuario autenticado con sus roles.
     *
     * @return convertidor que toma los roles desde el custom claim
     */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(rolesDesdeCustomClaim());
        return converter;
    }

    /**
     * Lee el custom claim (ej: "admin") y lo transforma en "ROLE_ADMIN".
     * Admite varios roles separados por coma ("admin,cliente").
     */
    private Converter<Jwt, Collection<GrantedAuthority>> rolesDesdeCustomClaim() {
        return jwt -> {
            String valor = jwt.getClaimAsString(roleClaim);
            if (valor == null || valor.isBlank()) {
                return List.of(); // Token válido pero sin rol: tendrá 403 en /api/**
            }
            return Arrays.stream(valor.split(","))
                    .map(String::trim)
                    .filter(rol -> !rol.isEmpty())
                    .map(rol -> (GrantedAuthority) new SimpleGrantedAuthority("ROLE_" + rol.toUpperCase()))
                    .toList();
        };
    }
}
