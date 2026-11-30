package dev.bothub.bot.domain;

public record BotSettings(
        String name,
        String description,
        String metaPrompt,
        String type,
        String greetingMessage,
        boolean published) {}
