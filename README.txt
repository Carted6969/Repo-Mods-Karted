DCIS Bridge Minecraft Fabric Mod (26.1.2) - v2
==============================================
Pre-configured with Bridge Secret: CartedPersonalApiScrewOff

EASIEST WAY TO GET THE .JAR (No PC setup required — works from phone):
1. Create a free GitHub repository and upload all files inside the `dcis-mod/` folder
   (including the hidden `.github/workflows/build.yml` file).
2. Open the "Actions" tab in your GitHub repo.
3. Click the latest "Build DCIS Bridge Mod" workflow run (it starts automatically on upload).
4. Scroll down to "Artifacts" and download `dcis-bridge-26.1.2-jar`.
5. Extract the `.jar` and put it in your Minecraft 26.1.2 `mods/` folder alongside Fabric API 0.155.5+26.1.2.
6. Launch Minecraft once, then edit `.minecraft/config/dcis-bridge.json` to set `wsUrl` to your bot's IP:PORT (e.g. `ws://YOUR_HOST_IP:8080`). The secret is already filled in!

COMMANDS IN-GAME:
  /dcis-msg <message>  - Send a message to Discord
  /dcis-view on|off    - Show or hide incoming Discord messages
  /dcis-reload         - Reload config/dcis-bridge.json without restarting Minecraft
