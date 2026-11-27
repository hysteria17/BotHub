package dev.bothub.auth.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class AccountEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger(AccountEvents.class);
    private final ApplicationEventPublisher events;

    AccountEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    enum Change {
        ACCOUNT_REGISTERED("account_registered", "Account registered"),
        DAILY_REWARD_GRANTED("daily_reward_granted", "Daily reward granted"),
        USERNAME_CHANGED("username_changed", "Username changed");

        private final String event;
        private final String message;

        Change(String event, String message) {
            this.event = event;
            this.message = message;
        }
    }

    void recordOnCommit(Change change, long accountId) {
        events.publishEvent(new AccountChange(change, accountId));
    }

    @TransactionalEventListener
    void onAccountCommitted(AccountChange event) {
        success(event.change().event, event.change().message, event.accountId());
    }

    public void signedIn(long accountId) {
        success("sign_in_succeeded", "Signed in", accountId);
    }

    public void signInFailed() {
        LOGGER.atInfo()
                .addKeyValue("event", "sign_in_failed")
                .addKeyValue("outcome", "failure")
                .addKeyValue("reason", "invalid_credentials")
                .log("Sign-in failed");
    }

    public void signedOut(long accountId) {
        success("signed_out", "Signed out", accountId);
    }

    private static void success(String event, String message, long accountId) {
        LOGGER.atInfo()
                .addKeyValue("event", event)
                .addKeyValue("outcome", "success")
                .addKeyValue("accountId", accountId)
                .log(message);
    }

    record AccountChange(Change change, long accountId) {}
}
