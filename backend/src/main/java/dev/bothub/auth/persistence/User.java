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

    private String email;
    private String username;
    private String passwordHash;

    @Column(name = "is_admin")
    private boolean admin;

    @Column(name = "is_blocked")
    private boolean blocked;

    private int bottiesBalance;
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

    public void grantDailyReward(Instant rewardAt) {
        creditBotties(50);
        lastDailyRewardAt = rewardAt;
    }

    public void creditBotties(int amount) {
        bottiesBalance = Math.addExact(bottiesBalance, amount);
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
}
