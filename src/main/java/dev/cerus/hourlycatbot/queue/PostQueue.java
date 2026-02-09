package dev.cerus.hourlycatbot.queue;

import java.util.concurrent.CompletableFuture;

public interface PostQueue {
    CompletableFuture<QueuedPost> popNext();

    CompletableFuture<QueuedPost> findById(long id);

    CompletableFuture<Boolean> updatePostAlt(long id, String alt);

    CompletableFuture<Long> enqueue(byte[] image, String alt, String source, String mediaType);

    CompletableFuture<Void> allowPost(long id);

    CompletableFuture<Void> disallowPost(long id);

    CompletableFuture<Long> countPostsPending();

    CompletableFuture<Long> countPostsQueued();
}
