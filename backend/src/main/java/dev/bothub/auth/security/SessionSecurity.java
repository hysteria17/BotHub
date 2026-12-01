package dev.bothub.auth.security;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.AuthenticationRoutes;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.bot.api.BotRequest;
import dev.bothub.bot.api.CatalogRoutes;
import dev.bothub.chat.api.ChatRoutes;
import dev.bothub.model.api.ModelRequest;
import dev.bothub.payment.api.PaymentRoutes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class SessionSecurity {
    @Bean
    Clock accountClock() {
        return Clock.systemUTC();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return Pbkdf2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    HttpSessionSecurityContextRepository securityContexts() {
        return new HttpSessionSecurityContextRepository();
    }

    @Bean
    HttpSessionCsrfTokenRepository csrfTokens() {
        return new HttpSessionCsrfTokenRepository();
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            HttpSessionSecurityContextRepository securityContexts,
            HttpSessionCsrfTokenRepository csrfTokens,
            AccountAuthentication accounts,
            ObjectMapper mapper)
            throws Exception {
        return http.securityContext(context -> context.securityContextRepository(securityContexts))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .headers(
                        headers ->
                                headers.cacheControl(cache -> cache.disable())
                                        .addHeaderWriter(
                                                new StaticHeadersWriter(
                                                        HttpHeaders.CACHE_CONTROL, "no-store")))
                .csrf(
                        csrf ->
                                csrf.csrfTokenRepository(csrfTokens)
                                        .csrfTokenRequestHandler(headerOnlyCsrfHandler()))
                .addFilterBefore(new ProtectedAccountFilter(accounts, mapper), CsrfFilter.class)
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(
                                                (request, response, cause) ->
                                                        ModelRequest.recordProblem(
                                                                        request,
                                                                        ApiProblem
                                                                                .AUTHENTICATION_REQUIRED)
                                                                .write(response, mapper))
                                        .accessDeniedHandler(
                                                (request, response, cause) -> {
                                                    ApiProblem problem =
                                                            cause instanceof CsrfException
                                                                    ? ApiProblem.CSRF_FAILED
                                                                    : ApiProblem.ACCESS_DENIED;
                                                    ModelRequest.recordProblem(request, problem)
                                                            .write(response, mapper);
                                                }))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(
                                                AuthenticationRoutes.CSRF_TOKEN,
                                                AuthenticationRoutes.LOGIN,
                                                AuthenticationRoutes.REGISTER,
                                                CatalogRoutes.COLLECTION,
                                                CatalogRoutes.DETAIL)
                                        .permitAll()
                                        .requestMatchers(
                                                AuthenticationRoutes.CURRENT_ACCOUNT,
                                                AuthenticationRoutes.LOGOUT)
                                        .authenticated()
                                        .requestMatchers(
                                                request ->
                                                        ModelRequest.route(request) != null
                                                                || BotRequest.route(request) != null
                                                                || ChatRoutes.route(request) != null
                                                                || PaymentRoutes.route(request)
                                                                        != null)
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll())
                .build();
    }

    private CsrfTokenRequestHandler headerOnlyCsrfHandler() {
        return new CsrfTokenRequestHandler() {
            private final XorCsrfTokenRequestAttributeHandler delegate =
                    new XorCsrfTokenRequestAttributeHandler();

            @Override
            public void handle(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    Supplier<CsrfToken> csrfToken) {
                delegate.handle(request, response, csrfToken);
            }

            @Override
            public String resolveCsrfTokenValue(HttpServletRequest request, CsrfToken token) {
                if (request.getHeader(token.getHeaderName()) == null) {
                    return null;
                }
                return delegate.resolveCsrfTokenValue(request, token);
            }
        };
    }
}
