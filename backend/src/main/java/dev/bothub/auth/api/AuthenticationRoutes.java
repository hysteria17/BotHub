package dev.bothub.auth.api;

public final class AuthenticationRoutes {
    public static final String CSRF_TOKEN = "/api/v1/auth/csrf-token";
    public static final String REGISTER = "/api/v1/auth/register";
    public static final String LOGIN = "/api/v1/auth/login";
    public static final String PASSWORD_RESET_REQUEST = "/api/v1/auth/password-reset/request";
    public static final String PASSWORD_RESET_CONFIRM = "/api/v1/auth/password-reset/confirm";
    public static final String LOGOUT = "/api/v1/auth/logout";
    public static final String CURRENT_ACCOUNT = "/api/v1/users/me";

    private AuthenticationRoutes() {}
}
