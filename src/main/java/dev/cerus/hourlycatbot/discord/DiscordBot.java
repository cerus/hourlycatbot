package dev.cerus.hourlycatbot.discord;

import dev.cerus.hourlycatbot.catsource.CatSource;
import dev.cerus.hourlycatbot.openai.OpenAiClient;
import dev.cerus.hourlycatbot.queue.PostQueue;
import java.awt.Color;
import java.time.Instant;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.components.actionrow.ActionRow;
import net.dv8tion.jda.api.components.buttons.Button;
import net.dv8tion.jda.api.components.container.Container;
import net.dv8tion.jda.api.components.mediagallery.MediaGallery;
import net.dv8tion.jda.api.components.mediagallery.MediaGalleryItem;
import net.dv8tion.jda.api.components.section.Section;
import net.dv8tion.jda.api.components.separator.Separator;
import net.dv8tion.jda.api.components.textdisplay.TextDisplay;
import net.dv8tion.jda.api.components.thumbnail.Thumbnail;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.messages.MessageCreateBuilder;
import net.dv8tion.jda.api.utils.messages.MessageCreateData;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

public class DiscordBot {

    private final DiscordConfig config;
    private final PostQueue postQueue;
    private final OpenAiClient openAiClient;
    private final OkHttpClient sourceClient;
    private final CatSource[] catSources;
    private JDA jda;
    private TextChannel queueChannel;
    private TextChannel alertsChannel;
    private Role alertsRole;

    public DiscordBot(DiscordConfig config, PostQueue postQueue, OpenAiClient openAiClient, OkHttpClient sourceClient, CatSource[] catSources) {
        this.config = config;
        this.postQueue = postQueue;
        this.openAiClient = openAiClient;
        this.sourceClient = sourceClient;
        this.catSources = catSources;
    }

    public void start() throws InterruptedException {
        jda = JDABuilder.createDefault(config.token())
                .addEventListeners(new DiscordQueueListener(postQueue, openAiClient, sourceClient, catSources, this))
                .build().awaitReady();

        Guild guild = jda.getGuildById(config.guildId());
        queueChannel = guild.getTextChannelById(config.queueChannelId());
        alertsChannel = guild.getTextChannelById(config.alertsChannelId());
        alertsRole = guild.getRoleById(config.alertsRoleId());

        if (config.messageId() == null) {
            queueChannel.sendMessage(new MessageCreateBuilder()
                    .useComponentsV2()
                    .setComponents(
                            Container.of(
                                    MediaGallery.of(MediaGalleryItem.fromUrl("https://s.kas.lu/u/s1J6C2.jpg")).withUniqueId(0xA),
                                    TextDisplay.of("Placeholder").withUniqueId(0xB),
                                    Separator.createDivider(Separator.Spacing.SMALL),
                                    TextDisplay.of("""
                                            ## Stats
                                            Pending posting: %,d
                                            """).withUniqueId(0x1),
                                    Separator.createDivider(Separator.Spacing.SMALL),
                                    ActionRow.of(
                                            Button.primary("hcb-refresh", "Refresh").withUniqueId(0xC),
                                            Button.secondary("abc", "Ignore this").asDisabled().withUniqueId(0xD),
                                            Button.secondary("def", "Ignore this too").asDisabled().withUniqueId(0xE)
                                    )
                            )
                    )
                    .build()).queue();
        }
    }

    public void stop() {
        jda.shutdownNow();
    }

    public void updateQueued(long queued, long pending) {
        queueChannel.getManager().setTopic("In queue: %,d | Pending posting: %,d".formatted(pending, queued)).queue();
    }

    public void postQueueNotification(long id, byte[] image, String alt, String source, String originalImageLink) {
        queueChannel.sendMessage(new MessageCreateBuilder()
                .setEmbeds(new EmbedBuilder()
                        .setColor(Color.WHITE)
                        .setImage(originalImageLink)
                        .setTitle(source)
                        .setDescription(alt)
                        .setTimestamp(Instant.now())
                        .build())
                .setComponents(ActionRow.of(
                        Button.success("hcb-allow-" + id, "Allow"),
                        Button.danger("hcb-deny-" + id, "Deny")
                ))
                .build()).queue();

        queueChannel.sendMessage(new MessageCreateBuilder()
                .useComponentsV2()
                .setComponents()
                .build()).queue();
    }

    public void sendAlert(MessageEmbed embed, boolean ping) {
        MessageCreateData data = new MessageCreateBuilder()
                .setContent(ping ? alertsRole.getAsMention() : null)
                .setEmbeds(embed)
                .build();
        alertsChannel.sendMessage(data).queue();
    }
}
