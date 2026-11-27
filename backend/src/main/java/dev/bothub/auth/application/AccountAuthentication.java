package dev.bothub.auth.application;

import dev.bothub.auth.persistence.User;
import dev.bothub.auth.persistence.UserRepository;
import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AccountAuthentication {
    private final UserRepository users;
    private final PasswordEncoder passwords;
    private final String dummyHash;

    public AccountAuthentication(UserRepository users, PasswordEncoder passwords) {
        this.users = users;
        this.passwords = passwords;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    public Account signIn(String email, String password) {
        User user = users.findByLoginEmail(email).orElse(null);
        String hash = user == null ? dummyHash : user.getPasswordHash();
        if (!passwords.matches(password, hash) || user == null || user.isBlocked()) {
            throw new BadCredentialsException("The email or password is incorrect.");
        }
        return toAccount(user);
    }

    public Account currentAccount(long userId) {
        User user =
                users.findById(userId)
                        .orElseThrow(
                                () ->
                                        new AuthenticationCredentialsNotFoundException(
                                                "Sign in to continue."));
        if (user.isBlocked()) {
            throw new AccessDeniedException("Access is denied.");
        }
        return toAccount(user);
    }

    private Account toAccount(User user) {
        return new Account(user.getId(), user.getUsername(), user.isAdmin());
    }
}
