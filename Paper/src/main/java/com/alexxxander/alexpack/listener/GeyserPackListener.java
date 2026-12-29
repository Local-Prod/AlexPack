package com.alexxxander.alexpack.listener;

import com.alexxxander.alexpack.AlexPack;
import com.alexxxander.alexpack.bedrock.BedrockPackConverter;
import java.io.File;
import java.util.List;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.event.EventRegistrar;
import org.geysermc.geyser.api.event.bedrock.SessionLoadResourcePacksEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCustomItemsEvent;
import org.geysermc.geyser.api.item.custom.CustomItemData;
import org.geysermc.geyser.api.item.custom.CustomItemOptions;
import org.geysermc.geyser.api.pack.PackCodec;
import org.geysermc.geyser.api.pack.ResourcePack;

public class GeyserPackListener implements EventRegistrar {
    private final AlexPack plugin;

    public GeyserPackListener(AlexPack plugin) {
        this.plugin = plugin;
    }

    @Subscribe
    public void onDefineCustomItems(GeyserDefineCustomItemsEvent event) {
        if (this.plugin.isProxyDetected()) {
            return;
        }
        if (!this.plugin.getConfigManager().isBedrockPackEnabled()) {
            return;
        }
        List<BedrockPackConverter.CustomItemEntry> entries = this.plugin.getPackMerger().getBedrockCustomItems();
        if (entries == null || entries.isEmpty()) {
            return;
        }
        int registered = 0;
        for (BedrockPackConverter.CustomItemEntry entry : entries) {
            if (entry.javaBaseItem == null || entry.customModelData == null) {
                continue;
            }
            try {
                CustomItemOptions options = CustomItemOptions.builder()
                        .customModelData(entry.customModelData)
                        .build();
                CustomItemData data = CustomItemData.builder()
                        .name(entry.iconName)
                        .customItemOptions(options)
                        .allowOffhand(true)
                        .build();
                event.register(entry.javaBaseItem, data);
                registered++;
            } catch (Throwable t) {
                if (this.plugin.getConfigManager().isDebugEnabled()) {
                    this.plugin.getPluginLogger().warn("Failed to register Bedrock custom item " + entry.iconName + ": " + t.getMessage());
                }
            }
        }
        if (registered > 0) {
            this.plugin.getPluginLogger().info("Registered " + registered + " Bedrock custom item(s) in Geyser.");
        }
    }

    @Subscribe
    public void onSessionLoadResourcePacks(SessionLoadResourcePacksEvent event) {
        if (this.plugin.isProxyDetected()) {
            return;
        }
        if (!this.plugin.getConfigManager().isBedrockPackEnabled()) {
            return;
        }
        File bedrockPack = this.plugin.getPackMerger().getFinalBedrockPack();
        if (bedrockPack == null || !bedrockPack.exists() || bedrockPack.length() <= 22L) {
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().warn("Bedrock resource pack is not ready or empty: " + (bedrockPack != null ? bedrockPack.getAbsolutePath() : "null"));
            }
            return;
        }
        String playerName = event.connection() != null ? event.connection().name() : "Unknown";
        try {
            ResourcePack pack = ResourcePack.create(PackCodec.path(bedrockPack.toPath()));
            event.register(pack);
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().info("Sent Bedrock resource pack to " + playerName + " (" + bedrockPack.length() + " bytes)");
            }
        } catch (Throwable e) {
            this.plugin.getPluginLogger().error("Error loading Bedrock resource pack for player " + playerName + ": " + e.getMessage(), e);
        }
    }
}
