package dev.bothub.auth.application;

import org.springframework.stereotype.Component;

@Component
class PasswordResetConsole {
    void printLink(String token) {
        System.out.println(
                "Password reset link: http://127.0.0.1:5173/reset-password#token=" + token);
    }
}
