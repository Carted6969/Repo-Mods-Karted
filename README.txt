DCIS Bridge v2
==============

Bot setup (Botkeep):
1. Upload bot/index.js (or dcis-bot-index-v2.js renamed to index.js) and bot/package.json to Botkeep.
2. Keep your existing .env file:
   DISCORD_TOKEN=...
   CHANNEL_ID=...
   BRIDGE_SECRET=...
   WEBHOOK_URL=... (optional)
   GEMINI_API_KEY=... (optional, only for /dcis-ask and /dcis-critique)
3. Restart the bot. Discord bot prefix is strictly #dcis.

Mod setup (Multi-user safe):
- No personal secrets, URLs, API keys, or Discord IDs are hardcoded in the mod.
- Each player puts their bridge wsUrl and secret in config/dcis-bridge.json and runs /dcis-reload.
- Your existing config/dcis-bridge.json keeps its saved wsUrl and secret automatically.
- Every optional feature starts OFF by default per player.

Commands:
- /dcis-toggle list
- /dcis-toggle <feature> on|off
- /dcis-toggle group <snaps|chaos|hud|web|utility|sync|all> on|off
- /dcis-toggle offall
- /dcis-chaos on|off|extreme
- /dcis-link <discord_username> (optional, only if you turn on music_hud)
