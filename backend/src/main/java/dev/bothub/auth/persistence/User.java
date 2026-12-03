package dev.bothub.auth.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "users")
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, columnDefinition = "text")
    private String email;

    @Column(nullable = false, columnDefinition = "text")
    private String username;

    @Column(nullable = false, columnDefinition = "text")
    private String passwordHash;

    @Column(name = "is_admin", nullable = false)
    private boolean admin;

    @Column(name = "is_blocked", nullable = false)
    private boolean blocked;

    @Column(nullable = false)
    private int bottiesBalance;

    @Column(nullable = false)
    private Instant lastDailyRewardAt;

    protected User() {}

    public User(String email, String username, String passwordHash, Instant registeredAt) {
        this.email = email;
        this.username = username;
        this.passwordHash = passwordHash;
        this.lastDailyRewardAt = registeredAt;
        this.bottiesBalance = 150;
    }

    public long getId() {
        return id;
    }

    public String getUsername() {
        return username;
    }

    public String getEmail() {
        return email;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public boolean isAdmin() {
        return admin;
    }

    public boolean isBlocked() {
        return blocked;
    }

    public int getBottiesBalance() {
        return bottiesBalance;
    }

    public Instant getLastDailyRewardAt() {
        return lastDailyRewardAt;
    }

    public boolean tryGrantDailyReward(Instant rewardAt) {
        if (!tryCreditBotties(50)) {
            return false;
        }
        lastDailyRewardAt = rewardAt;
        return true;
    }

    public boolean tryCreditBotties(int amount) {
        if (amount < 0) {
            throw new IllegalArgumentException("A Bottie credit must be non-negative.");
        }
        if (amount > Integer.MAX_VALUE - bottiesBalance) {
            return false;
        }
        bottiesBalance += amount;
        return true;
    }

    public void spendBotties(int amount) {
        if (amount < 0 || amount > bottiesBalance) {
            throw new IllegalArgumentException("Invalid Bottie charge for the current balance.");
        }
        bottiesBalance -= amount;
    }

    public void changeUsername(String username) {
        this.username = username;
    }

    public void resetPassword(String passwordHash) {
        this.passwordHash = passwordHash;
    }
}
