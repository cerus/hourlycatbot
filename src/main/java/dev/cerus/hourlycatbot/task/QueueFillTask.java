package dev.cerus.hourlycatbot.task;

import static dev.cerus.hourlycatbot.Launcher.LOGGER;
import dev.cerus.hourlycatbot.catsource.CatImage;
import dev.cerus.hourlycatbot.catsource.CatSource;
import dev.cerus.hourlycatbot.discord.DiscordBot;
import dev.cerus.hourlycatbot.net.Result;
import dev.cerus.hourlycatbot.openai.OpenAiClient;
import dev.cerus.hourlycatbot.openai.model.ChatCompletion;
import dev.cerus.hourlycatbot.queue.PostQueue;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import javax.imageio.ImageIO;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class QueueFillTask implements Runnable {
    private final OpenAiClient openAiClient;
    private final OkHttpClient sourceClient;
    private final CatSource[] catSources;
    private final PostQueue postQueue;
    private final DiscordBot discordBot;
    protected boolean lock;

    public QueueFillTask(OpenAiClient openAiClient, OkHttpClient sourceClient, CatSource[] catSources, PostQueue postQueue, DiscordBot discordBot) {
        this.openAiClient = openAiClient;
        this.sourceClient = sourceClient;
        this.catSources = catSources;
        this.postQueue = postQueue;
        this.discordBot = discordBot;
    }

    @Override
    public void run() {
        if (lock) {
            return;
        }

        LOGGER.info("Run queue filler");

        lock = true;
        postQueue.countPostsPending().thenCompose(pendingPosts -> {
            postQueue.countPostsQueued().thenAccept(queuedPosts -> {
               discordBot.updateQueued(queuedPosts, pendingPosts);
            });

            LOGGER.info("pending {}", pendingPosts);

            if (pendingPosts >= 10) {
                return CompletableFuture.completedFuture(null);
            }

            int toGenerate = (int) (10 - pendingPosts);
            LOGGER.info("gen {}", toGenerate);
            CompletableFuture[] futures = new CompletableFuture[toGenerate];
            for (int i = 0; i < toGenerate; i++) {
                futures[i] = generatePost();
            }
            return CompletableFuture.allOf(futures);
        }).whenComplete((unused, throwable) -> {
            if (throwable != null) {
                LOGGER.error("err", throwable);
            }
            lock = false;
        });
    }

    private CompletableFuture<?> generatePost() {
        return CompletableFuture.runAsync(() -> {
            // Fetch a cat image
            final CatImage catImage;
            final byte[] actualCatImage;

            final int idx = ThreadLocalRandom.current().nextInt(0, this.catSources.length);
            try {
                catImage = this.catSources[idx].fetch();
            } catch (final Throwable t) {
                LOGGER.error("Failed to fetch cat image from " + this.catSources[idx].getClass().getSimpleName(), t);
                return;
            }

            try {
                final Response response = this.sourceClient.newCall(new Request.Builder()
                        .url(catImage.url())
                        .build()).execute();
                actualCatImage = response.body().bytes();
            } catch (final Throwable t) {
                LOGGER.error("Failed to fetch actual cat image from " + this.catSources[idx].getClass().getSimpleName(), t);
                return;
            }

            String mediaType = "image/png";
            if (catImage.url().substring(catImage.url().lastIndexOf('/')).contains(".")) {
                mediaType = "image/" + catImage.url().substring(catImage.url().lastIndexOf('.') + 1);
            }

            String altText;
            try {
                Result<ChatCompletion> visionResult = this.openAiClient.vision("Generate an alt text for this image.", catImage.url());
                if (visionResult.isErroneous()) {
                    LOGGER.warn("Failed to generate alt text for url {}: {}", catImage.url(), visionResult.getError());
                    altText = catImage.description();
                } else {
                    altText = visionResult.getData().choices().get(0).message().content(); // This is ugly
                    LOGGER.info("Generated alt text for image {}: '{}'", catImage.url(), altText);
                }
            } catch (IOException e) {
                LOGGER.error("Failed to generate alt text", e);
                altText = null;
            }

            long id = postQueue.enqueue(actualCatImage, altText, catImage.source(), mediaType).join();
            discordBot.postQueueNotification(id, actualCatImage, altText, catImage.source(), catImage.url());
            LOGGER.info("Queued post #{} from source {}", id, catImage.source());
        }).whenComplete((unused, throwable) -> {
            if (throwable != null) {
                LOGGER.error("Could not generate queued post", throwable);
            }
        });
    }
}
