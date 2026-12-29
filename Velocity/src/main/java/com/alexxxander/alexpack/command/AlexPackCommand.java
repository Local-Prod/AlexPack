package com.alexxxander.alexpack.command;

import com.alexxxander.alexpack.AlexPack;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class AlexPackCommand implements SimpleCommand {
    private final AlexPack plugin;

    public AlexPackCommand(AlexPack plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(SimpleCommand.Invocation invocation) {
        CommandSource source = invocation.source();
        String[] args = invocation.arguments();
        if (!source.hasPermission("alexpack.admin")) {
            source.sendMessage(AlexPack.getComponent("&cYou do not have permission to execute this command!"));
            return;
        }
        if (args.length == 0) {
            source.sendMessage(AlexPack.getComponent("&a[AlexPack] &fUsage: &7/alexpack [reload|merge|status]"));
            return;
        }
        String subCommand = args[0].toLowerCase();
        if ("reload".equals(subCommand)) {
            source.sendMessage(AlexPack.getComponent("&a[AlexPack] &fReloading configuration and merging resource packs..."));
            this.plugin.getConfigManager().reload();
            this.plugin.getFolderWatcher().stop();
            this.plugin.getFolderWatcher().start();
            this.plugin.getPackWebServer().stop();
            this.plugin.getPackWebServer().start();
            this.plugin.getPackMerger().mergePacksAsync(() -> {
                source.sendMessage(AlexPack.getComponent("&a[AlexPack] &fConfiguration reloaded and resource packs merged successfully!"));
                this.plugin.sendPackToAllPlayers();
            });
        } else if ("merge".equals(subCommand)) {
            source.sendMessage(AlexPack.getComponent("&a[AlexPack] &fManually starting resource pack merge..."));
            this.plugin.getPackMerger().mergePacksAsync(() -> {
                source.sendMessage(AlexPack.getComponent("&a[AlexPack] &fResource packs merged successfully!"));
                this.plugin.sendPackToAllPlayers();
            });
        } else if ("status".equals(subCommand)) {
            source.sendMessage(AlexPack.getComponent("&a=== AlexPack Status (Velocity) ==="));
            source.sendMessage(AlexPack.getComponent("&7Embedded HTTP Server: " + (this.plugin.getPackWebServer() != null ? "&aActive" : "&cStopped")));
            int activePort = this.plugin.getPackWebServer() != null ? this.plugin.getPackWebServer().getPort() : this.plugin.getConfigManager().getHttpPort();
            source.sendMessage(AlexPack.getComponent("&7HTTP Server Port: &e" + activePort));
            source.sendMessage(AlexPack.getComponent("&7Public URL: &e" + (this.plugin.getConfigManager().getHttpPublicUrl().isEmpty() ? "&a(Auto local fallback)" : this.plugin.getConfigManager().getHttpPublicUrl())));
            source.sendMessage(AlexPack.getComponent("&7Mixer Watcher: " + (this.plugin.getConfigManager().isWatcherEnabled() ? "&aActive (Live-Reload)" : "&eDisabled (Waits for restart/reload)")));
            File javaPack = this.plugin.getPackMerger().getFinalJavaPack();
            source.sendMessage(AlexPack.getComponent("&7Java Resource Pack: " + (javaPack.exists() ? "&aReady (" + javaPack.length() + " bytes)" : "&cMissing")));
            source.sendMessage(AlexPack.getComponent("&7Java SHA-1 Hash: &e" + (this.plugin.getPackMerger().getJavaPackHashHex().isEmpty() ? "&cNone" : this.plugin.getPackMerger().getJavaPackHashHex())));
            File bedrockPack = this.plugin.getPackMerger().getFinalBedrockPack();
            source.sendMessage(AlexPack.getComponent("&7Bedrock Resource Pack: " + (bedrockPack.exists() ? "&aReady (" + bedrockPack.length() + " bytes)" : "&cMissing")));
            source.sendMessage(AlexPack.getComponent("&7Files in mixer: &e" + this.plugin.getPackMerger().getMixerFilesCount()));
            source.sendMessage(AlexPack.getComponent("&7Players queued for delivery: &e" + this.plugin.getWaitingPlayers().size()));
            source.sendMessage(AlexPack.getComponent("&7GeyserMC Integration: " + (this.plugin.isGeyserPresent() ? "&aDetected" : "&eNot found (Java players only)")));
            source.sendMessage(AlexPack.getComponent("&a=================================="));
        } else {
            source.sendMessage(AlexPack.getComponent("&cUnknown subcommand! Usage: &7/alexpack [reload|merge|status]"));
        }
    }

    @Override
    public List<String> suggest(SimpleCommand.Invocation invocation) {
        String[] args = invocation.arguments();
        List<String> completions = new ArrayList<>();
        if (args.length == 1 && invocation.source().hasPermission("alexpack.admin")) {
            String input = args[0].toLowerCase();
            if ("reload".startsWith(input)) {
                completions.add("reload");
            }
            if ("merge".startsWith(input)) {
                completions.add("merge");
            }
            if ("status".startsWith(input)) {
                completions.add("status");
            }
        }
        return completions;
    }
}
