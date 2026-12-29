package com.alexxxander.alexpack;

import com.alexxxander.alexpack.command.AlexPackCommand;
import com.alexxxander.alexpack.config.ConfigManager;
import com.alexxxander.alexpack.listener.GeyserPackListener;
import com.alexxxander.alexpack.listener.PlayerJoinListener;
import com.alexxxander.alexpack.merger.PackMerger;
import com.alexxxander.alexpack.server.PackWebServer;
import com.alexxxander.alexpack.watcher.FolderWatcher;
import com.google.inject.Inject;
import com.velocitypowered.api.command.Command;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.proxy.ProxyInitializeEvent;
import com.velocitypowered.api.event.proxy.ProxyShutdownEvent;
import com.velocitypowered.api.plugin.Dependency;
import com.velocitypowered.api.plugin.Plugin;
import com.velocitypowered.api.plugin.annotation.DataDirectory;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.player.ResourcePackInfo;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.geysermc.geyser.api.GeyserApi;
import org.slf4j.Logger;

@Plugin(id = "alexpack", name = "AlexPack", version = "1.5.0", authors = {"Alexxx_ander"}, description = "Custom Resource Pack Merger and Server Proxy Plugin for Velocity", dependencies = {@Dependency(id = "geyser", optional = true)})
public class AlexPack {
    public static final MinecraftChannelIdentifier PROXY_CHANNEL = MinecraftChannelIdentifier.from("alexpack:proxy");

    private static AlexPack instance;
    private final ProxyServer server;
    private final Logger logger;
    private final Path dataDirectory;
    private ConfigManager configManager;
    private PackMerger packMerger;
    private PackWebServer packWebServer;
    private FolderWatcher folderWatcher;
    private boolean geyserPresent;
    private final Set<UUID> waitingPlayers = ConcurrentHashMap.newKeySet();
    private static final LegacyComponentSerializer SERIALIZER;

    @Inject
    public AlexPack(ProxyServer server, Logger logger, @DataDirectory Path dataDirectory) {
        this.server = server;
        this.logger = logger;
        this.dataDirectory = dataDirectory;
        instance = this;
    }

    @Subscribe
    public void onProxyInitialization(ProxyInitializeEvent event) {
        this.server.getChannelRegistrar().register(PROXY_CHANNEL);
        this.configManager = new ConfigManager(this);
        this.packMerger = new PackMerger(this);
        this.packWebServer = new PackWebServer(this);
        this.packWebServer.start();
        this.folderWatcher = new FolderWatcher(this);
        this.folderWatcher.start();
        this.geyserPresent = this.server.getPluginManager().getPlugin("geyser").isPresent();
        if (this.geyserPresent) {
            this.registerGeyserListener();
        } else {
            this.logger.info("GeyserMC was not found on the proxy. Bedrock support will be disabled.");
        }
        this.server.getEventManager().register(this, new PlayerJoinListener(this));
        CommandManager commandManager = this.server.getCommandManager();
        CommandMeta meta = commandManager.metaBuilder("alexpack").build();
        commandManager.register(meta, (Command) new AlexPackCommand(this));
        this.packMerger.mergePacksAsync(null);
        this.logger.info("AlexPack (Velocity) enabled successfully!");
    }

    @Subscribe
    public void onProxyShutdown(ProxyShutdownEvent event) {
        if (this.folderWatcher != null) {
            this.folderWatcher.stop();
        }
        if (this.packWebServer != null) {
            this.packWebServer.stop();
        }
        this.logger.info("AlexPack disabled.");
    }

    private void registerGeyserListener() {
        try {
            GeyserPackListener geyserListener = new GeyserPackListener(this);
            GeyserApi.api().eventBus().register(geyserListener, geyserListener);
            this.logger.info("GeyserMC integration loaded successfully on the proxy.");
        } catch (Throwable t) {
            this.logger.error("Failed to register GeyserMC listener: " + t.getMessage());
        }
    }

    public static AlexPack getInstance() {
        return instance;
    }

    public ProxyServer getServer() {
        return this.server;
    }

    public Logger getLogger() {
        return this.logger;
    }

    public Path getDataDirectory() {
        return this.dataDirectory;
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
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            this.logger.error("[AlexPack ERROR] Cannot send resource pack to " + player.getUsername() + " - merged pack is not ready or missing in final/java/pack.zip!");
            return;
        }
        String downloadUrl = this.getPackUrlForPlayer(player);
        String prompt = this.configManager.getJavaPackPrompt();
        boolean force = this.configManager.isJavaPackRequired();
        try {
            UUID packId = UUID.nameUUIDFromBytes(hash);
            player.clearResourcePacks();
            ResourcePackInfo packInfo = this.server.createResourcePackBuilder(downloadUrl).setId(packId).setHash(hash).setPrompt(AlexPack.getComponent(prompt)).setShouldForce(force).build();
            player.sendResourcePackOffer(packInfo);
            this.logger.info("[AlexPack] Sent resource pack offer to player " + player.getUsername() + " (URL: " + downloadUrl + ", Pack UUID: " + String.valueOf(packId) + ")");
        } catch (Throwable t) {
            this.logger.error("Error sending resource pack to " + player.getUsername() + ": " + t.getMessage(), t);
        }
    }

    public void sendPackToAllPlayers() {
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            return;
        }
        for (Player player : this.server.getAllPlayers()) {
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
            this.logger.info("Sending resource pack to " + player.getUsername() + " (joined while pack was being generated).");
        }
        this.waitingPlayers.clear();
    }

    public void sendPackToWaitingPlayers() {
        byte[] hash = this.packMerger.getJavaPackHash();
        if (hash == null) {
            this.waitingPlayers.clear();
            return;
        }
        for (UUID uuid : this.waitingPlayers) {
            Player player = this.server.getPlayer(uuid).orElse(null);
            if (player == null || !player.isActive()) continue;
            this.sendPackToPlayer(player);
            this.logger.info("Fallback: Sent previous working resource pack to " + player.getUsername() + " after a failed merge.");
        }
        this.waitingPlayers.clear();
    }

    static {
        SERIALIZER = LegacyComponentSerializer.builder().character('&').hexColors().build();
    }
}
