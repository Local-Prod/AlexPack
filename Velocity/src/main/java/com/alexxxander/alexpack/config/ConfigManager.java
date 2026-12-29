/*
 * Decompiled with CFR 0.152.
 */
package com.alexxxander.alexpack.config;

import com.alexxxander.alexpack.AlexPack;
import org.yaml.snakeyaml.Yaml;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.util.Map;

public class ConfigManager {
    private final AlexPack plugin;
    private int httpPort;
    private String httpPublicUrl;
    private boolean javaPackEnabled;
    private boolean javaPackSendOnJoin;
    private int javaPackDelayTicks;
    private String javaPackPrompt;
    private boolean javaPackRequired;
    private String javaPackKickMessage;
    private String javaPackKickMessageFailed;
    private boolean bedrockPackEnabled;
    private boolean bedrockPackSendOnJoin;
    private String bedrockPackReloadWarning;
    private boolean watcherEnabled;
    private long watcherDebounceMs;
    private boolean debugEnabled;

    private String primaryMetadataPack;

    public ConfigManager(AlexPack plugin) {
        this.plugin = plugin;
        this.reload();
    }

    public void reload() {
        Path configPath = this.plugin.getDataDirectory().resolve("config.yml");
        File configFile = configPath.toFile();
        if (!configFile.exists()) {
            try {
                Files.createDirectories(this.plugin.getDataDirectory(), new FileAttribute[0]);
                try (InputStream in = this.getClass().getResourceAsStream("/config.yml");){
                    if (in != null) {
                        Files.copy(in, configPath, new CopyOption[0]);
                    } else {
                        configFile.createNewFile();
                    }
                }
            }
            catch (IOException e) {
                this.plugin.getLogger().error("Failed to save default config.yml: " + e.getMessage());
            }
        }
        Yaml yaml = new Yaml();
        Map data = null;
        try (FileInputStream in = new FileInputStream(configFile);){
            data = (Map)yaml.load(in);
        }
        catch (IOException e) {
            this.plugin.getLogger().error("Failed to load config.yml: " + e.getMessage());
        }
        if (data == null) {
            this.httpPort = 18888;
            this.httpPublicUrl = "http://127.0.0.1:18888/pack.zip";
            this.javaPackEnabled = true;
            this.javaPackSendOnJoin = true;
            this.javaPackDelayTicks = 20;
            this.javaPackPrompt = "Please accept the resource pack!";
            this.javaPackRequired = true;
            this.javaPackKickMessage = "You must accept the resource pack!";
            this.javaPackKickMessageFailed = "Resource pack download failed!";
            this.bedrockPackEnabled = true;
            this.bedrockPackSendOnJoin = true;
            this.bedrockPackReloadWarning = "";
            this.watcherEnabled = true;
            this.watcherDebounceMs = 3000L;
            this.primaryMetadataPack = "";
            return;
        }
        Map server = (Map)data.get("server");
        if (server == null) {
            server = (Map)data.get("http-server");
        }
        this.httpPort = server != null ? this.getInt(server.get("port"), 18888) : 18888;
        String defaultUrl = "http://127.0.0.1:" + this.httpPort + "/pack.zip";
        this.httpPublicUrl = server != null ? this.getString(server.get("public-url"), defaultUrl) : defaultUrl;
        if (this.httpPublicUrl == null || this.httpPublicUrl.trim().isEmpty()) {
            this.httpPublicUrl = defaultUrl;
        }
        Map javaPack = (Map)data.get("java-pack");
        this.javaPackEnabled = javaPack != null ? this.getBoolean(javaPack.get("enabled"), true) : true;
        this.javaPackSendOnJoin = javaPack != null ? this.getBoolean(javaPack.get("send-on-join"), true) : true;
        this.javaPackDelayTicks = javaPack != null ? this.getInt(javaPack.get("delay-ticks"), 20) : 20;
        this.javaPackPrompt = javaPack != null ? this.getString(javaPack.get("prompt"), "Please accept the resource pack!") : "Please accept the resource pack!";
        this.javaPackRequired = javaPack != null ? this.getBoolean(javaPack.get("required"), true) : true;
        this.javaPackKickMessage = javaPack != null ? this.getString(javaPack.get("kick-message"), "You must accept the resource pack!") : "You must accept the resource pack!";
        this.javaPackKickMessageFailed = javaPack != null ? this.getString(javaPack.get("kick-message-failed"), "Resource pack download failed!") : "Resource pack download failed!";
        Map bedrockPack = (Map)data.get("bedrock-pack");
        this.bedrockPackEnabled = bedrockPack != null ? this.getBoolean(bedrockPack.get("enabled"), true) : true;
        this.bedrockPackSendOnJoin = bedrockPack != null ? this.getBoolean(bedrockPack.get("send-on-join"), true) : true;
        this.bedrockPackReloadWarning = bedrockPack != null ? this.getString(bedrockPack.get("reload-warning"), "") : "";
        Map watcher = (Map)data.get("watcher");
        this.watcherEnabled = watcher != null ? this.getBoolean(watcher.get("enabled"), true) : true;
        this.watcherDebounceMs = watcher != null ? this.getLong(watcher.get("debounce-ms"), 3000L) : 3000L;
        this.debugEnabled = this.getBoolean(data.get("debug"), false);
        this.primaryMetadataPack = this.getString(data.get("primary-metadata-pack"), "");
    }

    private int getInt(Object obj, int def) {
        if (obj instanceof Number) {
            return ((Number)obj).intValue();
        }
        if (obj instanceof String) {
            try {
                return Integer.parseInt((String)obj);
            }
            catch (NumberFormatException e) {
                return def;
            }
        }
        return def;
    }

    private long getLong(Object obj, long def) {
        if (obj instanceof Number) {
            return ((Number)obj).longValue();
        }
        if (obj instanceof String) {
            try {
                return Long.parseLong((String)obj);
            }
            catch (NumberFormatException e) {
                return def;
            }
        }
        return def;
    }

    private boolean getBoolean(Object obj, boolean def) {
        if (obj instanceof Boolean) {
            return (Boolean)obj;
        }
        if (obj instanceof String) {
            return Boolean.parseBoolean((String)obj);
        }
        return def;
    }

    private String getString(Object obj, String def) {
        return obj != null ? obj.toString() : def;
    }

    public int getHttpPort() {
        return this.httpPort;
    }

    public String getHttpPublicUrl() {
        return this.httpPublicUrl;
    }

    public void setHttpPublicUrl(String url) {
        this.httpPublicUrl = url;
    }

    public boolean isJavaPackEnabled() {
        return this.javaPackEnabled;
    }

    public boolean isJavaPackSendOnJoin() {
        return this.javaPackSendOnJoin;
    }

    public int getJavaPackDelayTicks() {
        return this.javaPackDelayTicks;
    }

    public String getJavaPackPrompt() {
        return this.javaPackPrompt;
    }

    public boolean isJavaPackRequired() {
        return this.javaPackRequired;
    }

    public String getJavaPackKickMessage() {
        return this.javaPackKickMessage;
    }

    public String getJavaPackKickMessageFailed() {
        return this.javaPackKickMessageFailed;
    }

    public boolean isBedrockPackEnabled() {
        return this.bedrockPackEnabled;
    }

    public boolean isBedrockPackSendOnJoin() {
        return this.bedrockPackSendOnJoin;
    }

    public String getBedrockPackReloadWarning() {
        return this.bedrockPackReloadWarning;
    }

    public boolean isWatcherEnabled() {
        return this.watcherEnabled;
    }

    public long getWatcherDebounceMs() {
        return this.watcherDebounceMs;
    }

    public boolean isDebugEnabled() {
        return this.debugEnabled;
    }

    public String getPrimaryMetadataPack() {
        return this.primaryMetadataPack;
    }
}

