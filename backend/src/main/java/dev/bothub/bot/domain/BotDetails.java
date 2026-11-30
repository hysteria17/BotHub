package dev.bothub.bot.domain;

public record BotDetails(
        String id,
        String ownerId,
        String name,
        String description,
        String metaPrompt,
        String type,
        String greetingMessage,
        boolean published) {}
