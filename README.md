# Logana-AI

Logana is a Discord chat bot designed to be useful and easy to talk to. It answers in a natural, relaxed voice without forcing slang, fake enthusiasm, or customer-service scripts. Use `/chat` to talk with it and `/reset` to clear your recent conversation.

## Run it

You'll need Node.js 20 or newer, a Discord application/bot, and an OpenAI API key.

1. In the [Discord Developer Portal](https://discord.com/developers/applications), create an application and add a bot. Copy the bot token and application ID.
2. Invite the bot to your server with the `bot` and `applications.commands` scopes. It only needs the `Send Messages` permission.
3. Copy `.env.example` to `.env` and fill in `DISCORD_TOKEN`, `DISCORD_CLIENT_ID`, and `OPENAI_API_KEY`. For faster command updates while testing, set `DISCORD_GUILD_ID` to your server ID.
4. Install dependencies and start the bot:

   ```sh
   npm install
   npm start
   ```

On startup, Logana registers `/chat` and `/reset`. Without `DISCORD_GUILD_ID`, commands are registered globally and can take a little while to appear. Conversation history is kept in memory per user and channel, limited to five exchanges; `/reset` clears it. Restarting the process clears all history.

Set `OPENAI_MODEL` in `.env` to use a different model. Keep `.env` private and never commit bot or API tokens.
