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
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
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
 * <p>Autorización por rol: {@code cliente} ve eventos, compra y descarga lo suyo; {@code admin} usa el resto.
 * <p>Examen: además se exige el scope {@code tickets.access} (access token) y la cabecera secreta de API Gateway.
 * El custom claim {@code extension_ticketRole} (admin | cliente)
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

    /** Scope que debe traer el access token (claim scp). */
    @Value("${azure.b2c.scope:tickets.access}")
    private String scope;

    /** Secreto que agrega API Gateway en la cabecera X-Origin-Secret (vacío = desactivado). */
    @Value("${seguridad.origen.secreto:}")
    private String origenSecreto;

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
            // Examen: rechaza las llamadas que no vienen de API Gateway (antes de validar el token)
            .addFilterBefore(new OrigenSecretoFilter(origenSecreto), BearerTokenAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> auth
                // Monitoreo: el estado de salud es público; las métricas solo para ADMIN
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers("/actuator/**").hasRole("ADMIN")
                // Semana 8: el rol CLIENTE puede DESCARGAR sus propios tickets
                // (ver TicketController.validarDueno)
                .requestMatchers(HttpMethod.GET,
                        "/api/tickets/*/descargar",
                        "/api/tickets/usuario/*/descargar",
                        "/api/tickets/evento/*/descargar").hasAnyRole("ADMIN", "CLIENTE")
                // Examen: ver eventos, ver sus compras y descargar su comprobante (ADMIN o CLIENTE).
                // Agregar eventos, ver todas las compras y administrar las colas: solo ADMIN.
                .requestMatchers(HttpMethod.GET, "/api/eventos", "/api/eventos/*").hasAnyRole("ADMIN", "CLIENTE")
                .requestMatchers(HttpMethod.GET, "/api/compras/mias").hasAnyRole("ADMIN", "CLIENTE")
                .requestMatchers(HttpMethod.GET, "/api/compras/colas/estado").hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/compras/*", "/api/compras/*/comprobante").hasAnyRole("ADMIN", "CLIENTE")
                // El rol ADMIN usa el resto de los endpoints
                .requestMatchers("/api/**").hasRole("ADMIN")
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

        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(conIssuer, conAudience, validadorScope(scope)));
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
     * Examen: exige un <b>access token</b>. Los access tokens de Azure AD B2C traen el claim
     * {@code scp} con el scope de la API ({@code tickets.access}); los ID tokens no lo traen,
     * así que un ID token se rechaza con 401.
     *
     * @param scopeRequerido scope que debe venir en el token
     * @return validador del claim scp
     */
    public static OAuth2TokenValidator<Jwt> validadorScope(String scopeRequerido) {
        return jwt -> {
            String scp = jwt.getClaimAsString("scp");
            if (scp != null && Arrays.asList(scp.split(" ")).contains(scopeRequerido)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token",
                    "Se requiere un access token con el scope " + scopeRequerido, null));
        };
    }

    /**
     * Convierte el custom claim en el rol de Spring.
     *
     * <p>Examen (retroalimentación): el usuario ya no elige su rol al registrarse. Solo es
     * ADMIN quien tiene {@code extension_ticketRole = admin}, valor que asigna un administrador
     * del tenant (Microsoft Graph). Cualquier otro valor, o la ausencia del claim, es CLIENTE.
     */
    private Converter<Jwt, Collection<GrantedAuthority>> rolesDesdeCustomClaim() {
        return jwt -> List.of(new SimpleGrantedAuthority(rolDesdeClaim(jwt.getClaimAsString(roleClaim))));
    }

    /**
     * @param valor valor del claim de rol (puede ser null)
     * @return "ROLE_ADMIN" solo si el valor es admin; "ROLE_CLIENTE" en cualquier otro caso
     */
    public static String rolDesdeClaim(String valor) {
        return valor != null && valor.trim().equalsIgnoreCase("admin") ? "ROLE_ADMIN" : "ROLE_CLIENTE";
    }
}
