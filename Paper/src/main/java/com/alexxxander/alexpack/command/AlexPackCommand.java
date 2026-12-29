package com.alexxxander.alexpack.command;

import com.alexxxander.alexpack.AlexPack;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

public class AlexPackCommand implements CommandExecutor, TabCompleter {
    private final AlexPack plugin;

    public AlexPackCommand(AlexPack plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("alexpack.admin")) {
            sender.sendMessage(AlexPack.getComponent("&cYou do not have permission to execute this command!"));
            return true;
        }
        if (args.length == 0) {
            sender.sendMessage(AlexPack.getComponent("&a[AlexPack] &fUsage: &7/alexpack [reload|merge|status]"));
            return true;
        }
        String subCommand = args[0].toLowerCase();
        if ("reload".equals(subCommand)) {
            sender.sendMessage(AlexPack.getComponent("&a[AlexPack] &fReloading configuration and merging resource packs..."));
            this.plugin.getConfigManager().reload();
            this.plugin.getFolderWatcher().stop();
            this.plugin.getFolderWatcher().start();
            this.plugin.getPackWebServer().stop();
            this.plugin.getPackWebServer().start();
            this.plugin.getPackMerger().mergePacksAsync(() -> {
                sender.sendMessage(AlexPack.getComponent("&a[AlexPack] &fConfiguration reloaded and resource packs merged successfully!"));
                this.plugin.sendPackToAllPlayers();
            });
        } else if ("merge".equals(subCommand)) {
            sender.sendMessage(AlexPack.getComponent("&a[AlexPack] &fManually starting resource pack merge..."));
            this.plugin.getPackMerger().mergePacksAsync(() -> {
                sender.sendMessage(AlexPack.getComponent("&a[AlexPack] &fResource packs merged successfully!"));
                this.plugin.sendPackToAllPlayers();
            });
        } else if ("status".equals(subCommand)) {
            sender.sendMessage(AlexPack.getComponent("&a=== AlexPack Status (Paper 26.2) ==="));
            sender.sendMessage(AlexPack.getComponent("&7Embedded HTTP Server: " + (this.plugin.getPackWebServer() != null ? "&aActive" : "&cStopped")));
            int activePort = this.plugin.getPackWebServer() != null ? this.plugin.getPackWebServer().getPort() : this.plugin.getConfigManager().getHttpPort();
            sender.sendMessage(AlexPack.getComponent("&7HTTP Server Port: &e" + activePort));
            sender.sendMessage(AlexPack.getComponent("&7Public URL: &e" + (this.plugin.getConfigManager().getHttpPublicUrl().isEmpty() ? "&a(Auto local fallback)" : this.plugin.getConfigManager().getHttpPublicUrl())));
            sender.sendMessage(AlexPack.getComponent("&7Mixer Watcher: " + (this.plugin.getConfigManager().isWatcherEnabled() ? "&aActive (Live-Reload)" : "&eDisabled (Waits for restart/reload)")));
            File javaPack = this.plugin.getPackMerger().getFinalJavaPack();
            sender.sendMessage(AlexPack.getComponent("&7Java Resource Pack: " + (javaPack.exists() ? "&aReady (" + javaPack.length() + " bytes)" : "&cMissing")));
            sender.sendMessage(AlexPack.getComponent("&7Java SHA-1 Hash: &e" + (this.plugin.getPackMerger().getJavaPackHashHex().isEmpty() ? "&cNone" : this.plugin.getPackMerger().getJavaPackHashHex())));
            File bedrockPack = this.plugin.getPackMerger().getFinalBedrockPack();
            sender.sendMessage(AlexPack.getComponent("&7Bedrock Resource Pack: " + (bedrockPack.exists() ? "&aReady (" + bedrockPack.length() + " bytes)" : "&cMissing")));
            sender.sendMessage(AlexPack.getComponent("&7Files in mixer: &e" + this.plugin.getPackMerger().getMixerFilesCount()));
            sender.sendMessage(AlexPack.getComponent("&7Players queued for delivery: &e" + this.plugin.getWaitingPlayers().size()));
            sender.sendMessage(AlexPack.getComponent("&7GeyserMC Integration: " + (this.plugin.isGeyserPresent() ? "&aDetected" : "&eNot found (Java players only)")));
            sender.sendMessage(AlexPack.getComponent("&7Mode: &aLocal Paper Server (Standalone)"));
            sender.sendMessage(AlexPack.getComponent("&a======================================"));
        } else {
            sender.sendMessage(AlexPack.getComponent("&cUnknown subcommand! Usage: &7/alexpack [reload|merge|status]"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> completions = new ArrayList<>();
        if (args.length == 1 && sender.hasPermission("alexpack.admin")) {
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
