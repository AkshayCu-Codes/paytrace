package io.github.akshaycu.paytrace;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter.ReferrerPolicy;

@Configuration
class SecurityConfig {

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        // The page reads this token from a cookie and returns it in a header, which another website cannot do.
        var csrfCookie = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfCookie.setCookieCustomizer(c -> c.sameSite("Strict"));
        var csrfHeader = new CsrfTokenRequestAttributeHandler();
        csrfHeader.setCsrfRequestAttributeName(null); // sends the cookie on the first request

        return http
                .authorizeHttpRequests(a -> a
                        .requestMatchers("/api/session").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/account", "/api/account/demo").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        .requestMatchers("/actuator/health", "/actuator/prometheus").permitAll() // on the private management port
                        .requestMatchers("/actuator/**").denyAll()
                        .anyRequest().permitAll()) // the page itself
                .csrf(c -> c.csrfTokenRepository(csrfCookie).csrfTokenRequestHandler(csrfHeader))
                .exceptionHandling(e -> e.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .headers(h -> h
                        .contentSecurityPolicy(p -> p.policyDirectives(
                                "default-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'self'; frame-ancestors 'none'"))
                        .referrerPolicy(r -> r.policy(ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN)))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    /** People sign in with an email. After that they are known by account ID. */
    @Bean
    AuthenticationManager authenticationManager(AccountRepository accounts, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider(email -> accounts.findLogin(email)
                .map(login -> User.withUsername(login.id()).password(login.passwordHash()).roles("SHOP").build())
                .orElseThrow(() -> new UsernameNotFoundException("No such account")));
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }
}
