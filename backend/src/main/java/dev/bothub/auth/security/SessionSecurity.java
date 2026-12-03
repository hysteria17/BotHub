package dev.bothub.auth.security;

import dev.bothub.auth.api.ApiProblem;
import dev.bothub.auth.api.AuthenticationRoutes;
import dev.bothub.auth.application.AccountAuthentication;
import dev.bothub.bot.api.BotRoutes;
import dev.bothub.bot.api.CatalogRoutes;
import dev.bothub.chat.api.ChatRoutes;
import dev.bothub.model.api.ModelRoutes;
import dev.bothub.payment.api.PaymentRoutes;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.InternalAuthenticationServiceException;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestHandler;
import org.springframework.security.web.csrf.HttpSessionCsrfTokenRepository;
import org.springframework.security.web.csrf.XorCsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
class SessionSecurity {
    private static final List<String> PUBLIC_ROUTES =
            List.of(
                    AuthenticationRoutes.CSRF_TOKEN,
                    AuthenticationRoutes.LOGIN,
                    AuthenticationRoutes.REGISTER,
                    AuthenticationRoutes.PASSWORD_RESET_REQUEST,
                    AuthenticationRoutes.PASSWORD_RESET_CONFIRM,
                    CatalogRoutes.COLLECTION,
                    CatalogRoutes.DETAIL);
    private static final List<String> ADMIN_ROUTES =
            List.of(ModelRoutes.COLLECTION, ModelRoutes.TEST, ModelRoutes.DETAIL);
    private static final List<String> ACCOUNT_ROUTES =
            List.of(
                    AuthenticationRoutes.CURRENT_ACCOUNT,
                    AuthenticationRoutes.LOGOUT,
                    BotRoutes.COLLECTION,
                    BotRoutes.DETAIL,
                    ChatRoutes.MODELS,
                    ChatRoutes.CURRENT,
                    ChatRoutes.MESSAGES,
                    PaymentRoutes.CARDS,
                    PaymentRoutes.CARD,
                    PaymentRoutes.PACKAGES,
                    PaymentRoutes.PURCHASES);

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
        var paths = PathPatternRequestMatcher.withDefaults();
        var publicRoutes =
                new OrRequestMatcher(PUBLIC_ROUTES.stream().map(paths::matcher).toList());
        var admins = new OrRequestMatcher(ADMIN_ROUTES.stream().map(paths::matcher).toList());
        var signedIn = new OrRequestMatcher(ACCOUNT_ROUTES.stream().map(paths::matcher).toList());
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
                .addFilterBefore(
                        new FreshAccountFilter(accounts, new OrRequestMatcher(admins, signedIn)),
                        AuthorizationFilter.class)
                .exceptionHandling(
                        errors ->
                                errors.authenticationEntryPoint(
                                                (request, response, cause) -> {
                                                    boolean serviceFailed =
                                                            cause
                                                                    instanceof
                                                                    InternalAuthenticationServiceException;
                                                    var problem =
                                                            serviceFailed
                                                                    ? ApiProblem.INTERNAL_ERROR
                                                                    : ApiProblem
                                                                            .AUTHENTICATION_REQUIRED;
                                                    problem.write(request, response, mapper);
                                                })
                                        .accessDeniedHandler(
                                                (request, response, cause) -> {
                                                    var problem =
                                                            cause instanceof CsrfException
                                                                    ? ApiProblem.CSRF_FAILED
                                                                    : ApiProblem.ACCESS_DENIED;
                                                    problem.write(request, response, mapper);
                                                }))
                .authorizeHttpRequests(
                        auth ->
                                auth.requestMatchers(publicRoutes)
                                        .permitAll()
                                        .requestMatchers(signedIn, admins)
                                        .authenticated()
                                        .requestMatchers(admins)
                                        .hasRole("ADMIN")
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
