package dev.cerus.hourlycatbot.task;

import static dev.cerus.hourlycatbot.Launcher.LOGGER;
import dev.cerus.hourlycatbot.discord.DiscordBot;
import dev.cerus.hourlycatbot.mastodon.MastodonClient;
import dev.cerus.hourlycatbot.mastodon.model.StatusBuilder;
import dev.cerus.hourlycatbot.net.Result;
import dev.cerus.hourlycatbot.openai.model.ChatCompletion;
import dev.cerus.hourlycatbot.queue.PostQueue;
import dev.cerus.hourlycatbot.queue.QueuedPost;
import java.awt.Color;
import java.time.Instant;
import java.util.Calendar;
import java.util.concurrent.TimeUnit;
import net.dv8tion.jda.api.EmbedBuilder;
import okhttp3.MediaType;

public class NewStatusPostTask implements Runnable {

    private static final long MILLIS_POST_EPOCH = TimeUnit.HOURS.toMillis(3);
    private static final long MILLIS_RETRY_EPOCH = TimeUnit.MINUTES.toMillis(2);

    private static final String POST_CONTENT_DEFAULT = "Via %s\n#Bot #CatsOfMastodon #Catstodon #Cat";
    private static final String POST_CONTENT_CATURDAY = POST_CONTENT_DEFAULT + " #Caturday";
    private static final String POST_CONTENT_SUFFIX = " #AltText";

    private final MastodonClient mastodonClient;
    private final PostQueue postQueue;
    private final DiscordBot discordBot;
    private long nextRun;

    public NewStatusPostTask(MastodonClient mastodonClient, PostQueue postQueue, DiscordBot discordBot) {
        this.mastodonClient = mastodonClient;
        this.postQueue = postQueue;
        this.discordBot = discordBot;
    }

    @Override
    public void run() {
        if (System.currentTimeMillis() < this.nextRun) {
            return;
        }

        QueuedPost queuedPost = postQueue.popNext().join();
        if (queuedPost == null) {
            LOGGER.warn("No posts queued");
            sendBadAlert("Queue empty", "The queue is empty. Unable to post cat images.");
            this.nextRun = System.currentTimeMillis() + MILLIS_RETRY_EPOCH;
            return;
        }

        postQueue.countPostsPending().thenAccept(pending -> {
            postQueue.countPostsQueued().thenAccept(queued -> {
                discordBot.updateQueued(queued, pending);

                if (queued <= 10) {
                    sendBadAlert("Queue almost empty", "The queue is almost empty. Consider approving some more images.");
                }
            });
        });

        try {
            final Result<String> mediaResult = this.mastodonClient.submitMedia(MediaType.get(queuedPost.mediaType()), queuedPost.image(), queuedPost.alt());
            if (mediaResult.isErroneous()) {
                LOGGER.error("Failed to submit media: {}", mediaResult.getError());
                sendBadAlert("Media upload failed", mediaResult.getError().getName() + ": " + mediaResult.getError().getDescription());
                this.nextRun = System.currentTimeMillis() + MILLIS_RETRY_EPOCH;
                return;
            }
            final String mediaId = mediaResult.getData();
            LOGGER.info("Image was uploaded as #{}", mediaResult.getData());
            final Result<Void> statusResult = this.mastodonClient.publishStatus(new StatusBuilder()
                    .setContent(this.getPostContent(queuedPost.source()))
                    .setMediaIds(mediaId)
                    .createStatus());
            if (statusResult.isErroneous()) {
                LOGGER.error("Failed to submit status: {}", statusResult.getError());
                sendBadAlert("Post submission failed", statusResult.getError().getName() + ": " + statusResult.getError().getDescription());
                this.nextRun = System.currentTimeMillis() + MILLIS_RETRY_EPOCH;
                return;
            }
            LOGGER.info("Status was published");
            this.nextRun = System.currentTimeMillis() + MILLIS_POST_EPOCH;
        } catch (final Throwable t) {
            LOGGER.error("Failed to post status", t);
            this.nextRun = System.currentTimeMillis() + MILLIS_RETRY_EPOCH;
        }
    }

    private String getPostContent(final String imageSource) {
        return (this.isTodayCaturday() ? POST_CONTENT_CATURDAY : POST_CONTENT_DEFAULT).formatted(imageSource) + POST_CONTENT_SUFFIX;
    }

    private boolean isTodayCaturday() {
        final Calendar cal = Calendar.getInstance();
        return cal.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY;
    }

    private void sendBadAlert(String title, String desc) {
        discordBot.sendAlert(new EmbedBuilder()
                .setTitle(title)
                .setDescription(desc)
                .setColor(Color.RED)
                .setTimestamp(Instant.now())
                .build(), true);
    }
}
