# Logana-AI

Logana is a Discord chat bot that gives helpful, natural replies without forced slang, fake enthusiasm, or customer-service scripts. Use `/chat` to talk with it and `/reset` to start fresh.

## Add Logana to a Discord server

1. Open the [Discord Developer Portal](https://discord.com/developers/applications) and create an application.
2. Copy the **Application ID** from **General Information**. Open **Bot**, add a bot, and copy its token. Keep the token private.
3. Replace `YOUR_APPLICATION_ID` in this invite link with your Application ID, open it, and choose your server:

   ```text
   https://discord.com/oauth2/authorize?client_id=YOUR_APPLICATION_ID&scope=bot%20applications.commands&permissions=3072
   ```

   The link grants only **View Channels** and **Send Messages**, which Logana needs to reply. You don't need to enable the Message Content privileged intent; Logana uses slash commands.

## Run Logana

You'll need Java 17 or newer, Maven, and an [OpenAI API key](https://platform.openai.com/api-keys).

1. Copy `config.example.properties` to `config.properties`.
2. Fill in `DISCORD_TOKEN` and `OPENAI_API_KEY`. `OPENAI_MODEL` is optional and defaults to `gpt-4o-mini`.
3. From the project directory, start the bot:

   ```sh
   mvn compile exec:java
   ```

On startup, Logana registers `/chat` and `/reset`. Global Discord commands can take a little while to appear. Chat history is kept in memory per user and channel, limited to five exchanges; `/reset` clears it and restarting the bot clears all history. Configuration values can also be supplied as environment variables, which take precedence over `config.properties`.

Never commit `config.properties` or share your Discord bot token or OpenAI API key.
