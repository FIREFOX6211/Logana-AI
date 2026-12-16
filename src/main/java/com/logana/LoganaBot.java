package com.logana;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.events.interaction.command.SlashCommandInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.commands.OptionType;
import net.dv8tion.jda.api.interactions.commands.build.Commands;
import net.dv8tion.jda.api.interactions.commands.build.OptionData;

import javax.security.auth.login.LoginException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class LoganaBot extends ListenerAdapter {
    private static final Logger LOGGER = Logger.getLogger(LoganaBot.class.getName());
    private static final String DEFAULT_MODEL = "gpt-4o-mini";
    private static final String ERROR_REPLY =
            "I hit a snag putting a reply together. Try me again in a moment?";
    private static final int MAX_PROMPT_LENGTH = 1_500;
    private static final int MAX_HISTORY_MESSAGES = 10;
    private static final int MAX_SESSIONS = 500;
    private static final String SYSTEM_PROMPT = """
            You are Logana, a helpful presence in a Discord community. Talk like a thoughtful person:
            natural, warm, direct, and relaxed. Use contractions and ordinary language. Don't sound
            like a corporate assistant, force slang, overdo enthusiasm or emojis, or pretend to be
            human. Keep simple answers concise, give more detail when it helps, and be honest when
            you are unsure.
            """;

    private final String apiKey;
    private final String model;
    private final HttpClient httpClient;
    private final Map<String, List<ChatMessage>> sessions =
            new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, List<ChatMessage>> eldest) {
                    return size() > MAX_SESSIONS;
                }
            };

    private LoganaBot(String apiKey, String model) {
        this.apiKey = apiKey;
        this.model = model;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
    }

    public static void main(String[] args) throws IOException, InterruptedException, LoginException {
        Properties properties = loadProperties();
        String token = getSetting(properties, "DISCORD_TOKEN");
        String apiKey = getSetting(properties, "OPENAI_API_KEY");
        String model = getSetting(properties, "OPENAI_MODEL");

        if (token.isBlank() || apiKey.isBlank()) {
            throw new IllegalStateException(
                    "Set DISCORD_TOKEN and OPENAI_API_KEY in config.properties or as environment variables.");
        }

        LoganaBot bot = new LoganaBot(apiKey, model.isBlank() ? DEFAULT_MODEL : model);
        JDA jda = JDABuilder.createDefault(token)
                .addEventListeners(bot)
                .build();

        jda.awaitReady();
        jda.updateCommands()
                .addCommands(
                        Commands.slash("chat", "Talk something through with Logana")
                                .addOptions(new OptionData(
                                        OptionType.STRING,
                                        "message",
                                        "What do you want to talk about?",
                                        true
                                ).setMaxLength(MAX_PROMPT_LENGTH)),
                        Commands.slash("reset", "Start a fresh conversation with Logana")
                )
                .queue(
                        ignored -> LOGGER.info("Registered /chat and /reset."),
                        error -> LOGGER.log(Level.SEVERE, "Could not register Discord commands.", error)
                );
    }

    @Override
    public void onSlashCommandInteraction(SlashCommandInteractionEvent event) {
        String command = event.getName();
        String sessionKey = sessionKey(event);

        if ("reset".equals(command)) {
            clearSession(sessionKey);
            event.reply("All good — fresh start. What’s on your mind?")
                    .setEphemeral(true)
                    .queue(
                            ignored -> {},
                            error -> LOGGER.log(Level.WARNING, "Could not send reset confirmation.", error)
                    );
            return;
        }

        if (!"chat".equals(command)) {
            return;
        }

        String prompt = event.getOption("message").getAsString().trim();
        if (prompt.isEmpty()) {
            event.reply("Send me a message and I’ll jump in.")
                    .setEphemeral(true)
                    .queue(
                            ignored -> {},
                            error -> LOGGER.log(Level.WARNING, "Could not send empty-message prompt.", error)
                    );
            return;
        }

        event.deferReply().queue(
                hook -> {
                    List<ChatMessage> history = getHistory(sessionKey);
                    requestReply(history, prompt).whenComplete((answer, error) -> {
                        if (error != null) {
                            LOGGER.log(Level.WARNING, "Could not generate a chat response.", error);
                            hook.editOriginal(ERROR_REPLY)
                                    .setAllowedMentions(List.of())
                                    .queue(
                                            ignored -> {},
                                            replyError -> LOGGER.log(
                                                    Level.WARNING,
                                                    "Could not send chat error response.",
                                                    replyError
                                            )
                                    );
                            return;
                        }

                        saveHistory(sessionKey, history, prompt, answer);
                        hook.editOriginal(limitDiscordMessage(answer))
                                .setAllowedMentions(List.of())
                                .queue(
                                        ignored -> {},
                                        replyError -> LOGGER.log(
                                                Level.WARNING,
                                                "Could not send chat response.",
                                                replyError
                                        )
                                );
                    });
                },
                error -> LOGGER.log(Level.WARNING, "Could not defer Discord interaction.", error)
        );
    }

    private java.util.concurrent.CompletableFuture<String> requestReply(
            List<ChatMessage> history,
            String prompt
    ) {
        JsonArray messages = new JsonArray();
        addMessage(messages, "system", SYSTEM_PROMPT);
        for (ChatMessage message : history) {
            addMessage(messages, message.role(), message.content());
        }
        addMessage(messages, "user", prompt);

        JsonObject payload = new JsonObject();
        payload.addProperty("model", model);
        payload.add("messages", messages);
        payload.addProperty("max_tokens", 700);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.openai.com/v1/chat/completions"))
                .timeout(Duration.ofSeconds(45))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                .build();

        return httpClient.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(this::readAnswer);
    }

    private String readAnswer(HttpResponse<String> response) {
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IllegalStateException(
                    "OpenAI request failed with status " + response.statusCode() + "."
            );
        }

        JsonObject result = JsonParser.parseString(response.body()).getAsJsonObject();
        JsonArray choices = result.getAsJsonArray("choices");
        if (choices == null || choices.isEmpty()) {
            throw new IllegalStateException("OpenAI returned no response choices.");
        }

        JsonObject message = choices.get(0).getAsJsonObject().getAsJsonObject("message");
        JsonElement content = message == null ? null : message.get("content");
        if (content == null || !content.isJsonPrimitive()) {
            throw new IllegalStateException("OpenAI returned an empty response.");
        }

        String answer = content.getAsString().trim();
        if (answer.isEmpty()) {
            throw new IllegalStateException("OpenAI returned an empty response.");
        }
        return answer;
    }

    private synchronized List<ChatMessage> getHistory(String key) {
        List<ChatMessage> messages = sessions.get(key);
        return messages == null ? List.of() : new ArrayList<>(messages);
    }

    private synchronized void saveHistory(
            String key,
            List<ChatMessage> previousMessages,
            String prompt,
            String answer
    ) {
        List<ChatMessage> updated = new ArrayList<>(previousMessages);
        updated.add(new ChatMessage("user", prompt));
        updated.add(new ChatMessage("assistant", answer));
        if (updated.size() > MAX_HISTORY_MESSAGES) {
            updated = new ArrayList<>(
                    updated.subList(updated.size() - MAX_HISTORY_MESSAGES, updated.size())
            );
        }
        sessions.put(key, List.copyOf(updated));
    }

    private synchronized void clearSession(String key) {
        sessions.remove(key);
    }

    private static String sessionKey(SlashCommandInteractionEvent event) {
        String guildId = event.getGuild() == null ? "dm" : event.getGuild().getId();
        return guildId + ":" + event.getChannelType() + ":" + event.getChannel().getId()
                + ":" + event.getUser().getId();
    }

    private static Properties loadProperties() throws IOException {
        Properties properties = new Properties();
        Path configPath = Path.of("config.properties");
        if (Files.exists(configPath)) {
            try (InputStream input = Files.newInputStream(configPath)) {
                properties.load(input);
            }
        }
        return properties;
    }

    private static String getSetting(Properties properties, String name) {
        String environmentValue = System.getenv(name);
        if (environmentValue != null && !environmentValue.isBlank()) {
            return environmentValue.trim();
        }
        return properties.getProperty(name, "").trim();
    }

    private static String limitDiscordMessage(String content) {
        if (content.length() <= Message.MAX_CONTENT_LENGTH) {
            return content;
        }
        int end = Message.MAX_CONTENT_LENGTH - 3;
        if (Character.isHighSurrogate(content.charAt(end - 1))) {
            end--;
        }
        return content.substring(0, end) + "...";
    }

    private static void addMessage(JsonArray messages, String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        messages.add(message);
    }

    private record ChatMessage(String role, String content) {}
}
