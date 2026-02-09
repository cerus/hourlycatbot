package dev.cerus.hourlycatbot.discord;

import static dev.cerus.hourlycatbot.Launcher.LOGGER;
import dev.cerus.hourlycatbot.catsource.CatImage;
import dev.cerus.hourlycatbot.catsource.CatSource;
import dev.cerus.hourlycatbot.net.Result;
import dev.cerus.hourlycatbot.openai.OpenAiClient;
import dev.cerus.hourlycatbot.openai.model.ChatCompletion;
import dev.cerus.hourlycatbot.queue.PostQueue;
import dev.cerus.hourlycatbot.queue.QueuedPost;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.label.Label;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.mediagallery.MediaGalleryItem;
import net.dv8tion.jda.api.components.replacer.ComponentReplacer;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.textinput.TextInput;
import net.dv8tion.jda.api.components.textinput.TextInputStyle;
import net.dv8tion.jda.api.components.tree.MessageComponentTree;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.InteractionHook;
import net.dv8tion.jda.api.modals.Modal;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageEditBuilder;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.jetbrains.annotations.NotNull;

public class DiscordQueueListener extends ListenerAdapter {

    private final PostQueue postQueue;
    private final OpenAiClient openAiClient;
    private final OkHttpClient sourceClient;
    private final CatSource[] catSources;
    private final DiscordBot discordBot;

    public DiscordQueueListener(PostQueue postQueue, OpenAiClient openAiClient, OkHttpClient sourceClient, CatSource[] catSources, DiscordBot discordBot) {
        this.postQueue = postQueue;
        this.openAiClient = openAiClient;
        this.sourceClient = sourceClient;
        this.catSources = catSources;
        this.discordBot = discordBot;
    }

    @Override
    public void onModalInteraction(@NotNull ModalInteractionEvent event) {
        if (!event.getModalId().startsWith("hcb-edit-form-")) {
            return;
        }

        long id = Long.parseLong(Arrays.asList(event.getModalId().split("-")).getLast());
        String alt = event.getValue("alt").getAsString();
        event.deferEdit().queue(h -> {
            postQueue.updatePostAlt(id, alt).thenAccept(updated -> {
                if (!updated) {
                    return;
                }

                Message message = event.getMessage();
                MessageComponentTree newTree = message.getComponentTree()
                        .replace(ComponentReplacer.byUniqueId(0xB, TextDisplay.of(alt).withUniqueId(0xB)));
                message.editMessage(new MessageEditBuilder()
                        .useComponentsV2()
                        .setComponents(newTree)
                        .build()).queue();
            });
        });
    }

    @Override
    public void onButtonInteraction(@NotNull ButtonInteractionEvent event) {
        Button button = event.getButton();
        String customId = button.getCustomId();
        if (customId == null || !customId.startsWith("hcb-")) {
            return;
        }

        if (customId.startsWith("hcb-edit-")) {
            long id = Long.parseLong(Arrays.asList(customId.split("-")).getLast());
            edit(event, id);
            return;
        }

        Message message = event.getMessage();
        MessageComponentTree newTree = message.getComponentTree()
                .replace(ComponentReplacer.byUniqueId(0xA, MediaGallery.of(MediaGalleryItem.fromUrl("https://i.giphy.com/pVXyJy2k7WO1n49bGg.webp")).withUniqueId(0xA)))
                .replace(ComponentReplacer.byUniqueId(0xB, TextDisplay.of("Loading post...").withUniqueId(0xB)))
                .replace(ComponentReplacer.byUniqueId(0xC, Button.success("a", "Accept").asDisabled().withUniqueId(0xC)))
                .replace(ComponentReplacer.byUniqueId(0xD, Button.danger("b", "Deny").asDisabled().withUniqueId(0xD)))
                .replace(ComponentReplacer.byUniqueId(0xE, Button.secondary("c", "Edit alt text").asDisabled().withUniqueId(0xE)));

        event.deferEdit().useComponentsV2().setComponents(newTree).queue(hook -> {
            if (!customId.equals("hcb-refresh")) {
                long id = Long.parseLong(Arrays.asList(customId.split("-")).getLast());
                System.out.println(customId + " " + id);
                if (customId.startsWith("hcb-accept-")) {
                    allow(id);
                } else if (customId.startsWith("hcb-deny-")) {
                    deny(id);
                }
            }

            generatePost().whenComplete((postPair, throwable) -> {
                if (throwable != null) {
                    LOGGER.error("Failed to generate post", throwable);
                    updateMessageFailed(hook, message);
                    return;
                }
                if (postPair == null) {
                    updateMessageFailed(hook, message);
                    return;
                }

                postQueue.countPostsQueued().thenAccept(queued -> {
                    postQueue.countPostsPending().thenAccept(pending -> {
                        updateMessage(postPair.post(), postPair.url(), hook, message, pending, queued);
                    });
                });
            });
        });
    }

    private void edit(ButtonInteractionEvent event, long id) {
        Message message = event.getMessage();
/*        MessageComponentTree newTree = message.getComponentTree()
                .replace(ComponentReplacer.byUniqueId(0xC, Button.success("a", "Accept").asDisabled().withUniqueId(0xC)))
                .replace(ComponentReplacer.byUniqueId(0xD, Button.danger("b", "Deny").asDisabled().withUniqueId(0xD)))
                .replace(ComponentReplacer.byUniqueId(0xE, Button.secondary("c", "Edit alt text").asDisabled().withUniqueId(0xE)));
        event.deferEdit().useComponentsV2().setComponents(newTree).queue(hook -> {

        });*/

        postQueue.findById(id).whenComplete((post, throwable) -> {
            if (throwable != null) {
                LOGGER.error("Failed to fetch queued post", throwable);
                return;
            }

            event.replyModal(Modal.create("hcb-edit-form-" + id, "Edit alt text")
                    .addComponents(Label.of("Alt text", TextInput.create("alt", TextInputStyle.PARAGRAPH)
                            .setRequired(true)
                            .setPlaceholder("Lorem ipsum")
                            .setValue(post.alt())
                            .build()))
                    .build()).queue();
        });
    }

    private void updateMessageFailed(InteractionHook hook, Message message) {
        MessageComponentTree newTree = message.getComponentTree()
                .replace(ComponentReplacer.byUniqueId(0xA, MediaGallery.of(MediaGalleryItem.fromUrl("https://s.kas.lu/u/s1J6C2.jpg")).withUniqueId(0xA)))
                .replace(ComponentReplacer.byUniqueId(0xB, TextDisplay.of(":warning: Failed to queue post").withUniqueId(0xB)))
                .replace(ComponentReplacer.byUniqueId(0xC, Button.primary("hcb-refresh", "Refresh").withUniqueId(0xC)))
                .replace(ComponentReplacer.byUniqueId(0xD, Button.secondary("a", "Ignore").asDisabled().withUniqueId(0xD)))
                .replace(ComponentReplacer.byUniqueId(0xE, Button.secondary("b", "Ignore").asDisabled().withUniqueId(0xE)));
        message.editMessage(new MessageEditBuilder()
                .useComponentsV2()
                .setComponents(newTree)
                .build()).queue();
    }

    private void updateMessage(QueuedPost queuedPost, String originalImageLink, InteractionHook hook, Message message, long queued, long pending) {
        String fileType = "png";
        if (originalImageLink.substring(originalImageLink.lastIndexOf('/')).contains(".")) {
            fileType = originalImageLink.substring(originalImageLink.lastIndexOf('.') + 1);
        }

        MessageComponentTree newTree = message.getComponentTree()
                .replace(ComponentReplacer.byUniqueId(0xA, MediaGallery.of(MediaGalleryItem.fromFile(FileUpload.fromData(queuedPost.image(), "image." + fileType))).withUniqueId(0xA)))
                .replace(ComponentReplacer.byUniqueId(0xB, TextDisplay.of(queuedPost.alt()).withUniqueId(0xB)))
                .replace(ComponentReplacer.byUniqueId(0xC, Button.success("hcb-accept-" + queuedPost.id(), "Accept").withUniqueId(0xC)))
                .replace(ComponentReplacer.byUniqueId(0xD, Button.danger("hcb-deny-" + queuedPost.id(), "Deny").withUniqueId(0xD)))
                .replace(ComponentReplacer.byUniqueId(0xE, Button.secondary("hcb-edit-" + queuedPost.id(), "Edit alt text").withUniqueId(0xE)))
                .replace(ComponentReplacer.byUniqueId(0x1, TextDisplay.of("""
                                            ### Stats
                                            Pending posting: %,d
                                            """.formatted(pending))));
        message.editMessage(new MessageEditBuilder()
                .useComponentsV2()
                .setComponents(newTree)
                .build()).queue();
    }

    private void allow(long id) {
        postQueue.allowPost(id);

        postQueue.countPostsPending().thenAccept(pending -> {
            postQueue.countPostsQueued().thenAccept(queued -> {
                discordBot.updateQueued(queued, pending);
            });
        });
    }

    private void deny(long id) {
        postQueue.disallowPost(id);
    }

    private CompletableFuture<PostPair> generatePost() {
        return generatePost(6);
    }

    private CompletableFuture<PostPair> generatePost(int remaining) {
        if (remaining <= 0) {
            return null;
        }

        CompletableFuture<PostPair> future = generatePost0();
        return future.thenCompose(queuedPost -> {
            if (queuedPost != null) {
                return CompletableFuture.completedFuture(queuedPost);
            }
            return generatePost(remaining - 1);
        });
    }

    private CompletableFuture<PostPair> generatePost0() {
        return CompletableFuture.supplyAsync(() -> {
            // Fetch a cat image
            final CatImage catImage;
            final byte[] actualCatImage;

            final int idx = ThreadLocalRandom.current().nextInt(0, this.catSources.length);
            try {
                catImage = this.catSources[idx].fetch();
            } catch (final Throwable t) {
                LOGGER.error("Failed to fetch cat image from " + this.catSources[idx].getClass().getSimpleName(), t);
                return null;
            }

            try {
                final Response response = this.sourceClient.newCall(new Request.Builder()
                        .url(catImage.url())
                        .build()).execute();
                actualCatImage = response.body().bytes();
            } catch (final Throwable t) {
                LOGGER.error("Failed to fetch actual cat image from " + this.catSources[idx].getClass().getSimpleName(), t);
                return null;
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
            LOGGER.info("Queued post #{} from source {}", id, catImage.source());
            return new PostPair(
                    new QueuedPost(id, actualCatImage, altText, catImage.source(), mediaType),
                    catImage.url()
            );
        });
    }

    private record PostPair(QueuedPost post, String url) {}
}
