/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.velocitypowered.api.scheduler.ScheduledTask
 */
package com.alexxxander.alexpack.watcher;

import com.alexxxander.alexpack.AlexPack;
import com.velocitypowered.api.scheduler.ScheduledTask;
import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.FileVisitor;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchEvent;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

public class FolderWatcher {
    private final AlexPack plugin;
    private final Path mixerPath;
    private WatchService watchService;
    private final Map<WatchKey, Path> keys;
    private Thread watchThread;
    private boolean running;
    private ScheduledTask mergeTask;

    public FolderWatcher(AlexPack plugin) {
        this.plugin = plugin;
        this.mixerPath = plugin.getPackMerger().getMixerDir().toPath();
        this.keys = new HashMap<WatchKey, Path>();
        this.running = false;
    }

    public void start() {
        if (!this.plugin.getConfigManager().isWatcherEnabled()) {
            this.plugin.getLogger().info("Automatic 'mixer' folder watching is disabled (watcher.enabled: false). Waiting for restart or manual /alexpack merge.");
            return;
        }
        try {
            this.watchService = FileSystems.getDefault().newWatchService();
            this.keys.clear();
            this.registerAll(this.mixerPath);
            this.running = true;
            this.watchThread = new Thread(this::runWatchLoop, "AlexPack-Watcher");
            this.watchThread.setDaemon(true);
            this.watchThread.start();
            this.plugin.getLogger().info("Automatic 'mixer' folder watcher started.");
        }
        catch (IOException e) {
            this.plugin.getLogger().error("Error starting FolderWatcher: " + e.getMessage());
        }
    }

    public void stop() {
        this.running = false;
        if (this.watchService != null) {
            try {
                this.watchService.close();
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
        if (this.watchThread != null) {
            this.watchThread.interrupt();
        }
        if (this.mergeTask != null) {
            this.mergeTask.cancel();
        }
        this.plugin.getLogger().info("Automatic folder watcher stopped.");
    }

    private void register(Path dir) throws IOException {
        WatchKey key = dir.register(this.watchService, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_DELETE, StandardWatchEventKinds.ENTRY_MODIFY);
        this.keys.put(key, dir);
    }

    private void registerAll(Path start) throws IOException {
        Files.walkFileTree(start, (FileVisitor<? super Path>)new SimpleFileVisitor<Path>(){

            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                FolderWatcher.this.register(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private void runWatchLoop() {
        while (this.running) {
            WatchKey key;
            try {
                key = this.watchService.take();
            }
            catch (InterruptedException | ClosedWatchServiceException e) {
                break;
            }
            Path dir = this.keys.get(key);
            if (dir == null) continue;
            for (WatchEvent<?> event : key.pollEvents()) {
                WatchEvent<?> ev;
                Path name;
                Path child;
                WatchEvent.Kind<?> kind = event.kind();
                if (kind == StandardWatchEventKinds.OVERFLOW || (child = dir.resolve(name = (Path)(ev = event).context())).toString().contains("temp") || child.toString().contains("final")) continue;
                if (kind == StandardWatchEventKinds.ENTRY_CREATE) {
                    try {
                        if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                            this.registerAll(child);
                        }
                    }
                    catch (IOException e) {
                        this.plugin.getLogger().warn("Error registering new directory: " + e.getMessage());
                    }
                }
                this.triggerMergeWithDebounce();
            }
            boolean valid = key.reset();
            if (valid) continue;
            this.keys.remove(key);
            if (!this.keys.isEmpty()) continue;
            break;
        }
    }

    private void triggerMergeWithDebounce() {
        long debounceMs;
        if (this.mergeTask != null) {
            this.mergeTask.cancel();
        }
        if ((debounceMs = this.plugin.getConfigManager().getWatcherDebounceMs()) < 1000L) {
            debounceMs = 1000L;
        }
        this.mergeTask = this.plugin.getServer().getScheduler().buildTask((Object)this.plugin, () -> {
            this.plugin.getLogger().info("Detected changes in 'mixer' folder. Starting automatic merge...");
            this.plugin.getPackMerger().mergePacksAsync(() -> this.plugin.sendPackToAllPlayers());
        }).delay(Duration.ofMillis(debounceMs)).schedule();
    }
}

