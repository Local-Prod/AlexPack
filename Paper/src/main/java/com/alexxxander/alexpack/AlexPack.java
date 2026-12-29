package com.alexxxander.alexpack;

import com.alexxxander.alexpack.command.AlexPackCommand;
import com.alexxxander.alexpack.config.ConfigManager;
import com.alexxxander.alexpack.listener.GeyserPackListener;
import com.alexxxander.alexpack.listener.PlayerJoinListener;
import com.alexxxander.alexpack.merger.PackMerger;
import com.alexxxander.alexpack.server.PackWebServer;
import com.alexxxander.alexpack.util.PluginLogger;
import com.alexxxander.alexpack.watcher.FolderWatcher;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.geysermc.geyser.api.GeyserApi;

public class AlexPack extends JavaPlugin implements PluginMessageListener {
    public static final String PROXY_CHANNEL = "alexpack:proxy";

    private static AlexPack instance;
    private PluginLogger pluginLogger;
    private ConfigManager configManager;
    private PackMerger packMerger;
    private PackWebServer packWebServer;
    private FolderWatcher folderWatcher;
    private boolean geyserPresent;
    private boolean proxyDetected = false;
    private final Set<UUID> waitingPlayers = ConcurrentHashMap.newKeySet();
    private static final LegacyComponentSerializer SERIALIZER = LegacyComponentSerializer.builder().character('&').hexColors().build();

    @Override
    public void onEnable() {
        instance = this;
        this.pluginLogger = new PluginLogger(getLogger());

        // Register plugin messaging channel to communicate with proxy
        getServer().getMessenger().registerIncomingPluginChannel(this, PROXY_CHANNEL, this);
        getServer().getMessenger().registerOutgoingPluginChannel(this, PROXY_CHANNEL);

        this.configManager = new ConfigManager(this);
        this.packMerger = new PackMerger(this);
        this.packWebServer = new PackWebServer(this);
        this.packWebServer.start();
        this.folderWatcher = new FolderWatcher(this);
        this.folderWatcher.start();

        this.geyserPresent = getServer().getPluginManager().isPluginEnabled("Geyser-Spigot")
                || getServer().getPluginManager().isPluginEnabled("geyser");
        if (this.geyserPresent) {
            this.registerGeyserListener();
        } else {
            this.pluginLogger.info("GeyserMC was not found on the Paper server. Bedrock support will be disabled.");
        }

        getServer().getPluginManager().registerEvents(new PlayerJoinListener(this), this);

        AlexPackCommand commandExecutor = new AlexPackCommand(this);
        if (getCommand("alexpack") != null) {
            getCommand("alexpack").setExecutor(commandExecutor);
            getCommand("alexpack").setTabCompleter(commandExecutor);
        }

        this.packMerger.mergePacksAsync(null);
        this.pluginLogger.info("AlexPack (Paper 26.2) enabled successfully!");
    }

    @Override
    public void onDisable() {
        if (this.folderWatcher != null) {
            this.folderWatcher.stop();
        }
        if (this.packWebServer != null) {
            this.packWebServer.stop();
        }
        getServer().getMessenger().unregisterIncomingPluginChannel(this, PROXY_CHANNEL);
        getServer().getMessenger().unregisterOutgoingPluginChannel(this, PROXY_CHANNEL);
        this.pluginLogger.info("AlexPack disabled.");
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!PROXY_CHANNEL.equals(channel)) {
            return;
        }
        String msg = new String(message, StandardCharsets.UTF_8);
        if (msg.contains("DELTAPACK_VELOCITY_ACTIVE")) {
            this.proxyDetected = true;
            getLogger().severe("=======================================================================");
            getLogger().severe("[AlexPack] CRITICAL: Active AlexPack detected on the Velocity proxy server!");
            getLogger().severe("[AlexPack] Resource pack rules and distribution are managed by the proxy.");
            getLogger().severe("[AlexPack] AlexPack on this Paper server refuses to load and is disabling itself!");
            getLogger().severe("=======================================================================");

            if (this.folderWatcher != null) {
                this.folderWatcher.stop();
            }
            if (this.packWebServer != null) {
                this.packWebServer.stop();
            }
            Bukkit.getPluginManager().disablePlugin(this);
        }
    }

    private void registerGeyserListener() {
        try {
            GeyserPackListener geyserListener = new GeyserPackListener(this);
            GeyserApi.api().eventBus().register(geyserListener, geyserListener);
            this.pluginLogger.info("GeyserMC integration loaded successfully on the Paper server.");
        } catch (Throwable t) {
            this.pluginLogger.error("Failed to register GeyserMC listener: " + t.getMessage());
        }
    }

    public static AlexPack getInstance() {
        return instance;
    }

    public PluginLogger getPluginLogger() {
        return this.pluginLogger;
    }

    public Path getDataDirectory() {
        return getDataFolder().toPath();
    }

    public ConfigManager getConfigManager() {
        return this.configManager;
    }

    public PackMerger getPackMerger() {
        return this.packMerger;
    }

    public PackWebServer getPackWebServer() {
        return this.packWebServer;
    }

    public FolderWatcher getFolderWatcher() {
        return this.folderWatcher;
    }

    public boolean isGeyserPresent() {
        return this.geyserPresent;
    }

    public boolean isProxyDetected() {
        return this.proxyDetected;
    }

    public Set<UUID> getWaitingPlayers() {
        return this.waitingPlayers;
    }

    public static Component getComponent(String input) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        return SERIALIZER.deserialize(input);
    }

    public String getPackUrlForPlayer(Player player) {
        String configuredUrl = this.configManager.getHttpPublicUrl();
        int activePort = this.packWebServer != null ? this.packWebServer.getPort() : this.configManager.getHttpPort();

        String baseUrl;
        if (configuredUrl != null && !configuredUrl.trim().isEmpty()) {
            baseUrl = configuredUrl.trim();
        } else {
            baseUrl = "http://127.0.0.1:" + activePort + "/pack.zip";
        }

        String hashHex = this.packMerger.getJavaPackHashHex();
        if (hashHex != null && !hashHex.isEmpty()) {
            String separator = baseUrl.contains("?") ? "&" : "?";
            return baseUrl + separator + "v=" + hashHex;
        }
        return baseUrl;
    }

    public void sendPackToPlayer(Player player) {
        if (this.proxyDetected) {
            return;
        }
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            this.pluginLogger.error("[AlexPack ERROR] Cannot send resource pack to " + player.getName() + " - merged pack is not ready or missing in final/java/pack.zip!");
            return;
        }
        String downloadUrl = this.getPackUrlForPlayer(player);
        String prompt = this.configManager.getJavaPackPrompt();
        boolean force = this.configManager.isJavaPackRequired();
        try {
            UUID packId = UUID.nameUUIDFromBytes(hash);
            player.removeResourcePacks();
            player.setResourcePack(packId, downloadUrl, hash, AlexPack.getComponent(prompt), force);
            this.pluginLogger.info("[AlexPack] Sent resource pack offer to player " + player.getName() + " (URL: " + downloadUrl + ", Pack UUID: " + packId + ")");
        } catch (Throwable t) {
            this.pluginLogger.error("Error sending resource pack to " + player.getName() + ": " + t.getMessage(), t);
        }
    }

    public void sendPackToAllPlayers() {
        if (this.proxyDetected) {
            return;
        }
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            boolean isBedrock = false;
            if (this.geyserPresent) {
                try {
                    isBedrock = GeyserApi.api().isBedrockPlayer(player.getUniqueId());
                } catch (Throwable throwable) {
                    // empty catch block
                }
            }
            if (isBedrock) {
                String warning = this.configManager.getBedrockPackReloadWarning();
                if (warning == null || warning.isEmpty()) continue;
                player.sendMessage(AlexPack.getComponent(warning));
                continue;
            }
            boolean wasWaiting = this.waitingPlayers.remove(player.getUniqueId());
            this.sendPackToPlayer(player);
            if (!wasWaiting || !this.configManager.isDebugEnabled()) continue;
            this.pluginLogger.info("Sending resource pack to " + player.getName() + " (joined while pack was being generated).");
        }
        this.waitingPlayers.clear();
    }

    public void sendPackToWaitingPlayers() {
        if (this.proxyDetected) {
            this.waitingPlayers.clear();
            return;
        }
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            this.waitingPlayers.clear();
            return;
        }
        for (UUID uuid : this.waitingPlayers) {
            Player player = Bukkit.getPlayer(uuid);
            if (player == null || !player.isOnline()) continue;
            this.sendPackToPlayer(player);
            this.pluginLogger.info("Fallback: Sent previous working resource pack to " + player.getName() + " after a failed merge.");
        }
        this.waitingPlayers.clear();
    }
}
