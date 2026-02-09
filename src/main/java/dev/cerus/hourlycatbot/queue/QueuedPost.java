package dev.cerus.hourlycatbot.queue;

public record QueuedPost(
        long id,
        byte[] image,
        String alt,
        String source,
        String mediaType
) {
}
