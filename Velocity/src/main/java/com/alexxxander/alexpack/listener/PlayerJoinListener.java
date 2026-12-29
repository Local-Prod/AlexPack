package com.alexxxander.alexpack.listener;

import com.alexxxander.alexpack.AlexPack;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerResourcePackStatusEvent;
import com.velocitypowered.api.event.player.ServerConnectedEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.geysermc.geyser.api.GeyserApi;

public class PlayerJoinListener {
    private final AlexPack plugin;

    public PlayerJoinListener(AlexPack plugin) {
        this.plugin = plugin;
    }

    @Subscribe
    public void onServerConnected(ServerConnectedEvent event) {
        // Send plugin message to backend server to inform that AlexPack is active on Velocity proxy
        try {
            byte[] payload = "DELTAPACK_VELOCITY_ACTIVE".getBytes(StandardCharsets.UTF_8);
            event.getServer().sendPluginMessage(AlexPack.PROXY_CHANNEL, payload);
        } catch (Throwable t) {
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getLogger().warn("Failed to send proxy handshake to backend server: " + t.getMessage());
            }
        }

        if (!this.plugin.getConfigManager().isJavaPackEnabled()) {
            return;
        }
        if (event.getPreviousServer().isPresent()) {
            return;
        }
        Player player = event.getPlayer();
        if (this.plugin.isGeyserPresent()) {
            try {
                if (GeyserApi.api().isBedrockPlayer(player.getUniqueId())) {
                    return;
                }
            } catch (Throwable throwable) {
                // empty catch block
            }
        }
        if (this.plugin.getPackMerger().isMerging() || this.plugin.getPackMerger().getJavaPackHash() == null) {
            this.plugin.getWaitingPlayers().add(player.getUniqueId());
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getLogger().info("Player " + player.getUsername() + " joined while resource pack was generating. Pack will be sent upon completion.");
            }
            return;
        }
        this.plugin.getServer().getScheduler().buildTask((Object) this.plugin, () -> {
            if (player.isActive()) {
                this.plugin.sendPackToPlayer(player);
            }
        }).delay(Duration.ofMillis((long) this.plugin.getConfigManager().getJavaPackDelayTicks() * 50L)).schedule();
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!event.getIdentifier().equals(AlexPack.PROXY_CHANNEL)) {
            return;
        }
        String message = new String(event.getData(), StandardCharsets.UTF_8);
        if ("CHECK_PROXY".equals(message) && event.getSource() instanceof ServerConnection serverConnection) {
            byte[] payload = "DELTAPACK_VELOCITY_ACTIVE".getBytes(StandardCharsets.UTF_8);
            serverConnection.sendPluginMessage(AlexPack.PROXY_CHANNEL, payload);
        }
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        this.plugin.getWaitingPlayers().remove(event.getPlayer().getUniqueId());
    }

    @Subscribe
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        if (!this.plugin.getConfigManager().isJavaPackEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        this.plugin.getLogger().info("[AlexPack STATUS] Player " + player.getUsername() + " sent resource pack status: " + String.valueOf(status));
        if (!this.plugin.getConfigManager().isJavaPackRequired()) {
            return;
        }
        if (status == PlayerResourcePackStatusEvent.Status.DECLINED) {
            String kickMsg = this.plugin.getConfigManager().getJavaPackKickMessage();
            this.plugin.getServer().getScheduler().buildTask((Object) this.plugin, () -> {
                if (player.isActive()) {
                    player.disconnect(AlexPack.getComponent(kickMsg));
                    this.plugin.getLogger().info("Player " + player.getUsername() + " declined the resource pack (DECLINED) and was kicked.");
                }
            }).schedule();
        } else if (status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD) {
            String kickMsg = this.plugin.getConfigManager().getJavaPackKickMessageFailed();
            this.plugin.getServer().getScheduler().buildTask((Object) this.plugin, () -> {
                if (player.isActive()) {
                    player.disconnect(AlexPack.getComponent(kickMsg));
                    this.plugin.getLogger().warn("Resource pack download failed for " + player.getUsername() + " (FAILED_DOWNLOAD); player was kicked.");
                }
            }).schedule();
        }
    }
}
