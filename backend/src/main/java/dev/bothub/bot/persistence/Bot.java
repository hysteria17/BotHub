package dev.bothub.bot.persistence;

import dev.bothub.bot.domain.BotDetails;
import dev.bothub.bot.domain.BotSettings;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "bots")
public class Bot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private long ownerId;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(nullable = false, length = 2000)
    private String description;

    @Column(nullable = false, length = 10000)
    private String metaPrompt;

    @Column(nullable = false, columnDefinition = "text")
    private String type;

    @Column(columnDefinition = "text")
    private String greetingMessage;

    @Column(nullable = false)
    private boolean published;

    protected Bot() {}

    public Bot(long ownerId, BotSettings settings) {
        this.ownerId = ownerId;
        update(settings);
        published = false;
    }

    public BotSettings settings() {
        return new BotSettings(name, description, metaPrompt, type, greetingMessage, published);
    }

    public BotDetails details() {
        return new BotDetails(
                id.toString(),
                Long.toString(ownerId),
                name,
                description,
                metaPrompt,
                type,
                greetingMessage,
                published);
    }

    public void update(BotSettings settings) {
        name = settings.name();
        description = settings.description();
        metaPrompt = settings.metaPrompt();
        type = settings.type();
        greetingMessage = settings.greetingMessage();
        published = settings.published();
    }
}
