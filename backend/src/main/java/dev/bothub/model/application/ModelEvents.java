package dev.bothub.model.application;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class ModelEvents {
    private static final Logger LOGGER = LoggerFactory.getLogger(ModelEvents.class);
    private final ApplicationEventPublisher events;

    ModelEvents(ApplicationEventPublisher events) {
        this.events = events;
    }

    enum Change {
        CREATED("model_created"),
        UPDATED("model_updated"),
        DELETED("model_deleted");

        private final String event;

        Change(String event) {
            this.event = event;
        }
    }

    void onCommit(Change change, long accountId, long modelId) {
        events.publishEvent(new ModelChange(change, accountId, modelId));
    }

    @TransactionalEventListener
    void onCommitted(ModelChange change) {
        success(change.change().event, change.accountId(), change.modelId());
    }

    public static void success(String event, Long accountId, Long modelId) {
        log(event, accountId, modelId, null);
    }

    public static void failure(String event, Long accountId, Long modelId, String reason) {
        log(event, accountId, modelId, reason);
    }

    private static void log(String event, Long accountId, Long modelId, String reason) {
        var entry =
                LOGGER.atInfo()
                        .addKeyValue("event", event)
                        .addKeyValue("outcome", reason == null ? "success" : "failure");
        if (accountId != null) {
            entry.addKeyValue("accountId", accountId);
        }
        if (modelId != null) {
            entry.addKeyValue("modelId", modelId);
        }
        if (reason != null) {
            entry.addKeyValue("reason", reason);
        }
        entry.log("Model request outcome");
    }

    record ModelChange(Change change, long accountId, long modelId) {}
}
