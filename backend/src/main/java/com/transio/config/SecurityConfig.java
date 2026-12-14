package com.transio.config;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
@Configuration
public class SecurityConfig {
 @Bean SecurityFilterChain securityFilterChain(HttpSecurity http, Environment env) throws Exception {
  return http.authorizeHttpRequests(a -> {
   a.requestMatchers(HttpMethod.GET, "/api/v1/health", "/actuator/health").permitAll();
   if (env.acceptsProfiles(Profiles.of("(local | test) & !staging & !prod"))) {
    a.requestMatchers(HttpMethod.GET, "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll();
   }
   a.anyRequest().denyAll();
  }).build();
 }
}
