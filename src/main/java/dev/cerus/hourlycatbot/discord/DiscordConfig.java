package dev.cerus.hourlycatbot.discord;

public record DiscordConfig(
        String token,
        long guildId,
        long queueChannelId,
        long alertsChannelId,
        long alertsRoleId,
        Long messageId
) {
}
