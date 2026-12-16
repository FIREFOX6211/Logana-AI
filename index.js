import {
  Client,
  Events,
  GatewayIntentBits,
  REST,
  Routes,
  SlashCommandBuilder,
} from "discord.js";

const {
  DISCORD_TOKEN,
  DISCORD_CLIENT_ID,
  DISCORD_GUILD_ID,
  OPENAI_API_KEY,
} = process.env;

if (!DISCORD_TOKEN || !DISCORD_CLIENT_ID || !OPENAI_API_KEY) {
  throw new Error(
    "Set DISCORD_TOKEN, DISCORD_CLIENT_ID, and OPENAI_API_KEY before starting Logana.",
  );
}

const MODEL = process.env.OPENAI_MODEL?.trim() || "gpt-4o-mini";
const MAX_PROMPT_LENGTH = 1_500;
const MAX_HISTORY_MESSAGES = 10;
const MAX_SESSIONS = 500;
const sessions = new Map();

const commands = [
  new SlashCommandBuilder()
    .setName("chat")
    .setDescription("Talk something through with Logana")
    .addStringOption((option) =>
      option
        .setName("message")
        .setDescription("What do you want to talk about?")
        .setMaxLength(MAX_PROMPT_LENGTH)
        .setRequired(true),
    ),
  new SlashCommandBuilder()
    .setName("reset")
    .setDescription("Start a fresh conversation with Logana"),
].map((command) => command.toJSON());

const rest = new REST({ version: "10" }).setToken(DISCORD_TOKEN);
const commandRoute = DISCORD_GUILD_ID
  ? Routes.applicationGuildCommands(DISCORD_CLIENT_ID, DISCORD_GUILD_ID)
  : Routes.applicationCommands(DISCORD_CLIENT_ID);

await rest.put(commandRoute, { body: commands });

const client = new Client({ intents: [GatewayIntentBits.Guilds] });

client.once(Events.ClientReady, (readyClient) => {
  console.log(`Logged in as ${readyClient.user.tag}`);
});

client.on(Events.InteractionCreate, (interaction) => {
  void handleInteraction(interaction).catch((error) => {
    console.error("Could not handle Discord interaction:", error);
  });
});

await client.login(DISCORD_TOKEN);

async function handleInteraction(interaction) {
  if (!interaction.isChatInputCommand()) return;

  const sessionKey = `${interaction.channelId}:${interaction.user.id}`;

  if (interaction.commandName === "reset") {
    sessions.delete(sessionKey);
    await interaction.reply({
      content: "All good — fresh start. What’s on your mind?",
      ephemeral: true,
    });
    return;
  }

  if (interaction.commandName !== "chat") return;

  const prompt = interaction.options.getString("message", true).trim();
  if (!prompt) {
    await interaction.reply({
      content: "Send me a message and I’ll jump in.",
      ephemeral: true,
    });
    return;
  }

  await interaction.deferReply();

  const previousMessages = getSession(sessionKey);
  const userMessage = { role: "user", content: prompt };

  try {
    const response = await fetch("https://api.openai.com/v1/chat/completions", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${OPENAI_API_KEY}`,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({
        model: MODEL,
        messages: [
          {
            role: "system",
            content:
              "You are Logana, a helpful presence in a Discord community. " +
              "Talk like a thoughtful person: natural, warm, direct, and relaxed. " +
              "Use contractions and ordinary language. Don't sound like a corporate " +
              "assistant, force slang, overdo enthusiasm or emojis, or pretend to be human. " +
              "Keep simple answers concise, give more detail when it helps, and be honest " +
              "when you are unsure.",
          },
          ...previousMessages,
          userMessage,
        ],
        max_tokens: 700,
      }),
      signal: AbortSignal.timeout(45_000),
    });

    if (!response.ok) {
      console.error(`OpenAI request failed with status ${response.status}`);
      throw new Error("The AI service returned an unsuccessful response.");
    }

    const result = await response.json();
    const answer = result.choices?.[0]?.message?.content?.trim();
    if (typeof answer !== "string" || !answer) {
      throw new Error("The AI service returned an empty response.");
    }

    saveSession(sessionKey, [
      ...previousMessages,
      userMessage,
      { role: "assistant", content: answer },
    ]);

    const reply =
      answer.length > 2_000 ? `${answer.slice(0, 1_997).trimEnd()}...` : answer;
    await interaction.editReply({
      content: reply,
      allowedMentions: { parse: [] },
    });
  } catch (error) {
    console.error("Could not generate a chat response:", error);
    await interaction.editReply({
      content: "I hit a snag putting a reply together. Try me again in a moment?",
      allowedMentions: { parse: [] },
    });
  }
}

function getSession(key) {
  const messages = sessions.get(key) ?? [];
  if (sessions.has(key)) {
    sessions.delete(key);
    sessions.set(key, messages);
  }
  return messages;
}

function saveSession(key, messages) {
  sessions.delete(key);
  sessions.set(key, messages.slice(-MAX_HISTORY_MESSAGES));
  if (sessions.size > MAX_SESSIONS) {
    sessions.delete(sessions.keys().next().value);
  }
}
