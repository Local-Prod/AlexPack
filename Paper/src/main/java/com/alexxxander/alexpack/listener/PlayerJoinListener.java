package com.alexxxander.alexpack.listener;

import com.alexxxander.alexpack.AlexPack;
import java.nio.charset.StandardCharsets;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.geysermc.geyser.api.GeyserApi;

public class PlayerJoinListener implements Listener {
    private final AlexPack plugin;

    public PlayerJoinListener(AlexPack plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (this.plugin.isProxyDetected()) {
            return;
        }

        Player player = event.getPlayer();

        // Check if connected through a proxy with AlexPack
        try {
            byte[] checkPayload = "CHECK_PROXY".getBytes(StandardCharsets.UTF_8);
            player.sendPluginMessage(this.plugin, AlexPack.PROXY_CHANNEL, checkPayload);
        } catch (Throwable ignored) {
        }

        if (!this.plugin.getConfigManager().isJavaPackEnabled()) {
            return;
        }

        if (this.plugin.isGeyserPresent()) {
            try {
                if (GeyserApi.api().isBedrockPlayer(player.getUniqueId())) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        if (this.plugin.getPackMerger().isMerging() || this.plugin.getPackMerger().getJavaPackHash() == null) {
            this.plugin.getWaitingPlayers().add(player.getUniqueId());
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().info("Player " + player.getName() + " joined while resource pack was generating. Pack will be sent upon completion.");
            }
            return;
        }

        long delayTicks = Math.max(1L, (long) this.plugin.getConfigManager().getJavaPackDelayTicks());
        Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            if (player.isOnline() && !this.plugin.isProxyDetected()) {
                this.plugin.sendPackToPlayer(player);
            }
        }, delayTicks);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        this.plugin.getWaitingPlayers().remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
        if (this.plugin.isProxyDetected()) {
            return;
        }
        if (!this.plugin.getConfigManager().isJavaPackEnabled()) {
            return;
        }
        Player player = event.getPlayer();
        PlayerResourcePackStatusEvent.Status status = event.getStatus();
        this.plugin.getPluginLogger().info("[AlexPack STATUS] Player " + player.getName() + " sent resource pack status: " + String.valueOf(status));

        if (!this.plugin.getConfigManager().isJavaPackRequired()) {
            return;
        }

        if (status == PlayerResourcePackStatusEvent.Status.DECLINED) {
            String kickMsg = this.plugin.getConfigManager().getJavaPackKickMessage();
            Bukkit.getScheduler().runTask(this.plugin, () -> {
                if (player.isOnline()) {
                    player.kick(AlexPack.getComponent(kickMsg));
                    this.plugin.getPluginLogger().info("Player " + player.getName() + " declined the resource pack (DECLINED) and was kicked.");
                }
            });
        } else if (status == PlayerResourcePackStatusEvent.Status.FAILED_DOWNLOAD) {
            String kickMsg = this.plugin.getConfigManager().getJavaPackKickMessageFailed();
            Bukkit.getScheduler().runTask(this.plugin, () -> {
                if (player.isOnline()) {
                    player.kick(AlexPack.getComponent(kickMsg));
                    this.plugin.getPluginLogger().warn("Resource pack download failed for " + player.getName() + " (FAILED_DOWNLOAD); player was kicked.");
                }
            });
        }
    }
}
