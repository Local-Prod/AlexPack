/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  com.google.gson.Gson
 *  com.google.gson.GsonBuilder
 *  com.google.gson.JsonArray
 *  com.google.gson.JsonElement
 *  com.google.gson.JsonObject
 */
package com.alexxxander.alexpack.merger;

import com.alexxxander.alexpack.AlexPack;
import com.alexxxander.alexpack.bedrock.BedrockPackConverter;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class PackMerger {
    private final AlexPack plugin;
    private final File mixerDir;
    private final File finalJavaDir;
    private final File finalBedrockDir;
    private final File tempJavaDir;
    private final File tempBedrockDir;
    private byte[] javaPackHash = null;
    private String javaPackHashHex = "";
    private boolean isMerging = false;
    private volatile List<BedrockPackConverter.CustomItemEntry> bedrockCustomItems = java.util.Collections.emptyList();

    public PackMerger(AlexPack plugin) {
        this.plugin = plugin;
        File dataFolder = plugin.getDataDirectory().toFile();
        this.mixerDir = new File(dataFolder, "mixer");
        this.finalJavaDir = new File(dataFolder, "final/java");
        this.finalBedrockDir = new File(dataFolder, "final/bedrock");
        this.tempJavaDir = new File(dataFolder, "temp/java");
        this.tempBedrockDir = new File(dataFolder, "temp/bedrock");
        this.createDirectories();
        this.loadExistingJavaPackHash();
        this.loadExistingBedrockMappings();
    }

    private void loadExistingBedrockMappings() {
        File mappingsFile = this.getBedrockMappingsFile();
        if (!mappingsFile.exists() || mappingsFile.length() == 0L) {
            return;
        }
        try {
            String content = Files.readString(mappingsFile.toPath(), StandardCharsets.UTF_8);
            JsonElement rootEl = parseJsonLenient(content);
            if (rootEl == null || !rootEl.isJsonObject()) return;
            JsonObject root = rootEl.getAsJsonObject();
            if (!root.has("items") || !root.get("items").isJsonObject()) return;
            JsonObject itemsObj = root.getAsJsonObject("items");
            List<BedrockPackConverter.CustomItemEntry> loaded = new ArrayList<>();
            for (String baseItem : itemsObj.keySet()) {
                if (!itemsObj.get(baseItem).isJsonArray()) continue;
                for (JsonElement el : itemsObj.getAsJsonArray(baseItem)) {
                    if (!el.isJsonObject()) continue;
                    JsonObject obj = el.getAsJsonObject();
                    String name = obj.has("name") ? obj.get("name").getAsString() : null;
                    String icon = obj.has("icon") ? obj.get("icon").getAsString() : name;
                    Integer cmd = obj.has("custom_model_data") ? obj.get("custom_model_data").getAsInt() : null;
                    String modelKey = obj.has("model") ? obj.get("model").getAsString() : null;
                    if (name != null) {
                        loaded.add(new BedrockPackConverter.CustomItemEntry(baseItem, cmd, modelKey, "alexpack:" + name, icon, false));
                    }
                }
            }
            if (!loaded.isEmpty()) {
                this.bedrockCustomItems = java.util.Collections.unmodifiableList(loaded);
            }
        } catch (Exception ignored) {
        }
    }

    private void createDirectories() {
        if (!this.mixerDir.exists()) {
            this.mixerDir.mkdirs();
        }
        if (!this.finalJavaDir.exists()) {
            this.finalJavaDir.mkdirs();
        }
        if (!this.finalBedrockDir.exists()) {
            this.finalBedrockDir.mkdirs();
        }
    }

    private void loadExistingJavaPackHash() {
        File finalZip = this.getFinalJavaPack();
        if (finalZip.exists() && finalZip.length() > 0L) {
            try {
                this.javaPackHash = this.calculateSHA1(finalZip);
                this.javaPackHashHex = this.byteToHex(this.javaPackHash);
                this.plugin.getPluginLogger().info("Loaded existing Java resource pack. SHA-1: " + this.javaPackHashHex);
            }
            catch (Exception e) {
                this.plugin.getPluginLogger().warn("Failed to compute hash for existing resource pack: " + e.getMessage());
            }
        }
    }

    public File getMixerDir() {
        return this.mixerDir;
    }

    public File getFinalJavaPack() {
        return new File(this.finalJavaDir, "pack.zip");
    }

    public File getFinalBedrockPack() {
        return new File(this.finalBedrockDir, "pack.mcpack");
    }

    public File getBedrockMappingsFile() {
        return new File(this.finalBedrockDir, "geyser_mappings_v2.json");
    }

    public List<BedrockPackConverter.CustomItemEntry> getBedrockCustomItems() {
        return this.bedrockCustomItems;
    }

    public byte[] getJavaPackHash() {
        return this.javaPackHash;
    }

    public String getJavaPackHashHex() {
        return this.javaPackHashHex;
    }

    public boolean isMerging() {
        return this.isMerging;
    }

    public synchronized void mergePacksAsync(Runnable callback) {
        if (this.isMerging) {
            this.plugin.getPluginLogger().warn("Merge process is already running. Please wait...");
            return;
        }
        this.isMerging = true;
        org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(this.plugin, () -> {
            boolean success = false;
            try {
                this.mergePacks();
                success = true;
            }
            catch (Exception e) {
                this.plugin.getPluginLogger().error("An error occurred during pack merging: " + e.getMessage(), (Throwable)e);
            }
            finally {
                this.isMerging = false;
                if (success) {
                    if (callback != null) {
                        callback.run();
                    }
                } else {
                    this.plugin.sendPackToWaitingPlayers();
                }
            }
        });
    }

    private void mergePacks() throws Exception {
        this.plugin.getPluginLogger().info("Starting resource pack merge process...");
        this.deleteDirectory(this.tempJavaDir);
        this.deleteDirectory(this.tempBedrockDir);
        ArrayList<File> javaPacks = new ArrayList<File>();
        ArrayList<File> bedrockPacks = new ArrayList<File>();
        ArrayList<File> javaDirs = new ArrayList<File>();
        ArrayList<File> bedrockDirs = new ArrayList<File>();
        this.scanForPacks(this.mixerDir, javaPacks, bedrockPacks, javaDirs, bedrockDirs);
        if (javaPacks.isEmpty() && javaDirs.isEmpty()) {
            File dataFolder = this.plugin.getDataDirectory().toFile();
            this.scanForPacks(dataFolder, javaPacks, bedrockPacks, javaDirs, bedrockDirs);
            File parentDir = dataFolder.getParentFile();
            if (parentDir != null && parentDir.exists()) {
                this.scanForPacks(parentDir, javaPacks, bedrockPacks, javaDirs, bedrockDirs);
            }
        }
        if (!(javaPacks.isEmpty() && javaDirs.isEmpty() || !this.plugin.getConfigManager().isJavaPackEnabled())) {
            this.tempJavaDir.mkdirs();
            for (File dir : javaDirs) {
                this.plugin.getPluginLogger().info("Detected Java resource pack folder: " + dir.getName());
                this.extractAndMergePack(dir, this.tempJavaDir, "java", false, dir.getName());
            }
            javaPacks.sort(Comparator.comparing(File::getName));
            for (File javaPack : javaPacks) {
                this.plugin.getPluginLogger().info("Detected Java zip resource pack: " + javaPack.getName());
                this.extractAndMergePack(javaPack, this.tempJavaDir, "java", true, javaPack.getName());
            }
            this.postProcessPackMcmeta(this.tempJavaDir);
            File finalZip = this.getFinalJavaPack();
            File tempZip = new File(this.finalJavaDir, "pack.zip.tmp");
            if (tempZip.exists()) {
                tempZip.delete();
            }
            this.zipDirectory(this.tempJavaDir, tempZip);
            Files.move(tempZip.toPath(), finalZip.toPath(), StandardCopyOption.REPLACE_EXISTING);
            this.javaPackHash = this.calculateSHA1(finalZip);
            this.javaPackHashHex = this.byteToHex(this.javaPackHash);
            this.plugin.getPluginLogger().info("=== SUCCESS === Java resource pack merged successfully! Zipped to final/java/pack.zip (Size: " + finalZip.length() + " bytes, SHA-1: " + this.javaPackHashHex + ")");
        } else {
            this.plugin.getPluginLogger().warn("WARNING: No Java resource packs (.zip files or folders with pack.mcmeta) found in mixer! Place your packs in mixer/.");
        }
        if (this.plugin.getConfigManager().isBedrockPackEnabled()) {
            this.tempBedrockDir.mkdirs();
            boolean hasJavaSource = this.tempJavaDir.exists() && this.tempJavaDir.listFiles() != null && this.tempJavaDir.listFiles().length > 0;
            boolean hasNativeBedrock = !bedrockPacks.isEmpty() || !bedrockDirs.isEmpty();

            if (hasJavaSource) {
                try {
                    BedrockPackConverter converter = new BedrockPackConverter();
                    BedrockPackConverter.ConversionResult convResult = converter.convert(
                            this.tempJavaDir,
                            this.tempBedrockDir,
                            this.getBedrockMappingsFile(),
                            msg -> this.plugin.getPluginLogger().info(msg),
                            msg -> this.plugin.getPluginLogger().warn(msg)
                    );
                    this.bedrockCustomItems = java.util.Collections.unmodifiableList(convResult.customItems);
                } catch (Exception e) {
                    this.plugin.getPluginLogger().error("Error automatically converting Java pack to Bedrock: " + e.getMessage(), e);
                }
            }

            if (hasNativeBedrock) {
                for (File dir : bedrockDirs) {
                    this.extractAndMergePack(dir, this.tempBedrockDir, "bedrock", false, dir.getName());
                }
                bedrockPacks.sort(Comparator.comparing(File::getName));
                for (File bedrockPack : bedrockPacks) {
                    this.extractAndMergePack(bedrockPack, this.tempBedrockDir, "bedrock", true, bedrockPack.getName());
                }
                try {
                    BedrockPackConverter.writeManifest(this.tempBedrockDir, null);
                } catch (Exception e) {
                    this.plugin.getPluginLogger().warn("Error updating Bedrock manifest.json: " + e.getMessage());
                }
            }

            File[] bedrockContents = this.tempBedrockDir.listFiles();
            if (bedrockContents != null && bedrockContents.length > 0) {
                File finalMcpack = this.getFinalBedrockPack();
                File tempMcpack = new File(this.finalBedrockDir, "pack.mcpack.tmp");
                if (tempMcpack.exists()) {
                    tempMcpack.delete();
                }
                this.zipDirectory(this.tempBedrockDir, tempMcpack);
                Files.move(tempMcpack.toPath(), finalMcpack.toPath(), StandardCopyOption.REPLACE_EXISTING);
                this.plugin.getPluginLogger().info("=== SUCCESS === Bedrock resource pack ready: final/bedrock/" + finalMcpack.getName() + " (Size: " + finalMcpack.length() + " bytes)");
            }
        }
        this.deleteDirectory(this.tempJavaDir);
        this.deleteDirectory(this.tempBedrockDir);
        this.plugin.getPluginLogger().info("Merge process completed!");
    }

    private void convertJavaToBedrock(File javaDir, File bedrockDir) throws IOException {
        bedrockDir.mkdirs();
        ArrayList<File> javaFiles = new ArrayList<File>();
        this.scanDirectory(javaDir, javaFiles);
        ArrayList<String> itemTextureNames = new ArrayList<String>();
        ArrayList<String> blockTextureNames = new ArrayList<String>();
        for (File file : javaFiles) {
            String relativePath = javaDir.toPath().relativize(file.toPath()).toString().replace('\\', '/');
            String targetPath = null;
            if (relativePath.startsWith("assets/minecraft/textures/item/")) {
                targetPath = relativePath.replace("assets/minecraft/textures/item/", "textures/items/");
                String name = file.getName().substring(0, file.getName().lastIndexOf(46));
                itemTextureNames.add(name);
            } else if (relativePath.startsWith("assets/minecraft/textures/block/")) {
                targetPath = relativePath.replace("assets/minecraft/textures/block/", "textures/blocks/");
                String name = file.getName().substring(0, file.getName().lastIndexOf(46));
                blockTextureNames.add(name);
            } else if (relativePath.startsWith("assets/minecraft/textures/font/")) {
                targetPath = relativePath.replace("assets/minecraft/textures/font/", "textures/font/");
            } else if (relativePath.startsWith("assets/minecraft/textures/")) {
                targetPath = relativePath.replace("assets/minecraft/textures/", "textures/");
            } else if (relativePath.equals("pack.png")) {
                targetPath = "pack_icon.png";
            }
            if (targetPath == null) continue;
            File targetFile = new File(bedrockDir, targetPath);
            targetFile.getParentFile().mkdirs();
            Files.copy(file.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        ArrayList<String> locales = new ArrayList<String>();
        this.convertLangFiles(javaDir, bedrockDir, locales);
        this.convertSounds(javaDir, bedrockDir);
        this.generateTextureDefinitions(bedrockDir, itemTextureNames, blockTextureNames);
        File manifestFile = new File(bedrockDir, "manifest.json");
        JsonObject manifest = new JsonObject();
        manifest.addProperty("format_version", (Number)2);
        JsonObject header = new JsonObject();
        header.addProperty("description", "Auto-converted from Java Pack");
        header.addProperty("name", "AlexPack Bedrock (Auto)");
        header.addProperty("uuid", UUID.randomUUID().toString());
        JsonArray version = new JsonArray();
        version.add((Number)1);
        version.add((Number)0);
        version.add((Number)0);
        header.add("version", (JsonElement)version);
        JsonArray minEngineVersion = new JsonArray();
        minEngineVersion.add((Number)1);
        minEngineVersion.add((Number)16);
        minEngineVersion.add((Number)0);
        header.add("min_engine_version", (JsonElement)minEngineVersion);
        manifest.add("header", (JsonElement)header);
        JsonArray modules = new JsonArray();
        JsonObject module = new JsonObject();
        module.addProperty("description", "Auto-converted Bedrock Module");
        module.addProperty("type", "resources");
        module.addProperty("uuid", UUID.randomUUID().toString());
        module.add("version", (JsonElement)version);
        modules.add((JsonElement)module);
        manifest.add("modules", (JsonElement)modules);
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        Files.writeString(manifestFile.toPath(), (CharSequence)gson.toJson((JsonElement)manifest), StandardCharsets.UTF_8, new OpenOption[0]);
    }

    private void generateTextureDefinitions(File bedrockDir, List<String> itemTextureNames, List<String> blockTextureNames) throws IOException {
        JsonObject texObj;
        JsonObject textureData;
        File texturesDir = new File(bedrockDir, "textures");
        texturesDir.mkdirs();
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        if (!itemTextureNames.isEmpty()) {
            JsonObject itemTexture = new JsonObject();
            itemTexture.addProperty("resource_pack_name", "alexpack_bedrock");
            itemTexture.addProperty("texture_name", "atlas.items");
            textureData = new JsonObject();
            for (String name : itemTextureNames) {
                texObj = new JsonObject();
                texObj.addProperty("textures", "textures/items/" + name);
                textureData.add(name, (JsonElement)texObj);
            }
            itemTexture.add("texture_data", (JsonElement)textureData);
            File itemTexFile = new File(texturesDir, "item_texture.json");
            Files.writeString(itemTexFile.toPath(), (CharSequence)gson.toJson((JsonElement)itemTexture), StandardCharsets.UTF_8, new OpenOption[0]);
        }
        if (!blockTextureNames.isEmpty()) {
            JsonObject terrainTexture = new JsonObject();
            terrainTexture.addProperty("resource_pack_name", "alexpack_bedrock");
            terrainTexture.addProperty("texture_name", "atlas.terrain");
            terrainTexture.addProperty("padding", (Number)8);
            terrainTexture.addProperty("num_mip_levels", (Number)4);
            textureData = new JsonObject();
            for (String name : blockTextureNames) {
                texObj = new JsonObject();
                texObj.addProperty("textures", "textures/blocks/" + name);
                textureData.add(name, (JsonElement)texObj);
            }
            terrainTexture.add("texture_data", (JsonElement)textureData);
            File terrainTexFile = new File(texturesDir, "terrain_texture.json");
            Files.writeString(terrainTexFile.toPath(), (CharSequence)gson.toJson((JsonElement)terrainTexture), StandardCharsets.UTF_8, new OpenOption[0]);
        }
    }

    private void convertLangFiles(File javaDir, File bedrockDir, List<String> locales) throws IOException {
        File javaLangDir = new File(javaDir, "assets/minecraft/lang");
        if (!javaLangDir.exists() || !javaLangDir.isDirectory()) {
            return;
        }
        File bedrockTextsDir = new File(bedrockDir, "texts");
        bedrockTextsDir.mkdirs();
        File[] langFiles = javaLangDir.listFiles();
        if (langFiles == null) {
            return;
        }
        Gson gson = new Gson();
        for (File f : langFiles) {
            if (!f.isFile() || !f.getName().endsWith(".json")) continue;
            try {
                String nameWithoutExt = f.getName().substring(0, f.getName().lastIndexOf(46));
                String bedrockLocale = this.mapJavaLocaleToBedrock(nameWithoutExt);
                String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
                JsonObject json = (JsonObject)gson.fromJson(content, JsonObject.class);
                File destLangFile = new File(bedrockTextsDir, bedrockLocale + ".lang");
                try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter((OutputStream)new FileOutputStream(destLangFile), StandardCharsets.UTF_8));){
                    for (Map.Entry entry : json.entrySet()) {
                        String key = (String)entry.getKey();
                        String value = ((JsonElement)entry.getValue()).getAsString();
                        writer.write(key + "=" + value);
                        writer.newLine();
                    }
                }
                locales.add(bedrockLocale);
            }
            catch (Exception e) {
                this.plugin.getPluginLogger().warn("Error converting language file " + f.getName() + ": " + e.getMessage());
            }
        }
        if (!locales.isEmpty()) {
            File languagesFile = new File(bedrockTextsDir, "languages.json");
            JsonArray arr = new JsonArray();
            for (String loc : locales) {
                arr.add(loc);
            }
            Files.writeString(languagesFile.toPath(), (CharSequence)gson.toJson((JsonElement)arr), StandardCharsets.UTF_8, new OpenOption[0]);
        }
    }

    private String mapJavaLocaleToBedrock(String javaLocale) {
        if (javaLocale.contains("_")) {
            String[] parts = javaLocale.split("_", 2);
            return parts[0].toLowerCase() + "_" + parts[1].toUpperCase();
        }
        return javaLocale.toLowerCase();
    }

    private void convertSounds(File javaDir, File bedrockDir) throws IOException {
        File javaSoundsDir = new File(javaDir, "assets/minecraft/sounds");
        File javaSoundsJson = new File(javaDir, "assets/minecraft/sounds.json");
        if (!javaSoundsDir.exists() && !javaSoundsJson.exists()) {
            return;
        }
        File bedrockSoundsDir = new File(bedrockDir, "sounds");
        bedrockSoundsDir.mkdirs();
        if (javaSoundsDir.exists()) {
            this.copyDirectoryContents(javaSoundsDir, bedrockSoundsDir);
        }
        if (javaSoundsJson.exists()) {
            try {
                Gson gson = new GsonBuilder().setPrettyPrinting().create();
                String content = Files.readString(javaSoundsJson.toPath(), StandardCharsets.UTF_8);
                JsonObject javaJson = parseJsonLenient(content).getAsJsonObject();
                JsonObject bedrockJson = new JsonObject();
                bedrockJson.addProperty("format_version", "1.14.0");
                JsonObject soundDefinitions = new JsonObject();
                for (Map.Entry entry : javaJson.entrySet()) {
                    String eventName = (String)entry.getKey();
                    if (!((JsonElement)entry.getValue()).isJsonObject()) continue;
                    JsonObject javaDef = ((JsonElement)entry.getValue()).getAsJsonObject();
                    JsonObject bedrockDef = new JsonObject();
                    bedrockDef.addProperty("category", "neutral");
                    if (javaDef.has("sounds")) {
                        JsonArray javaSoundsArr = javaDef.getAsJsonArray("sounds");
                        JsonArray bedrockSoundsArr = new JsonArray();
                        for (JsonElement soundEl : javaSoundsArr) {
                            JsonObject soundObj;
                            if (soundEl.isJsonPrimitive()) {
                                String soundPath = soundEl.getAsString();
                                soundPath = this.mapSoundPath(soundPath);
                                bedrockSoundsArr.add("sounds/" + soundPath);
                                continue;
                            }
                            if (!soundEl.isJsonObject() || !(soundObj = soundEl.getAsJsonObject()).has("name")) continue;
                            JsonObject mappedObj = soundObj.deepCopy();
                            String soundPath = soundObj.get("name").getAsString();
                            soundPath = this.mapSoundPath(soundPath);
                            mappedObj.addProperty("name", "sounds/" + soundPath);
                            bedrockSoundsArr.add((JsonElement)mappedObj);
                        }
                        bedrockDef.add("sounds", (JsonElement)bedrockSoundsArr);
                    }
                    soundDefinitions.add(eventName, (JsonElement)bedrockDef);
                }
                bedrockJson.add("sound_definitions", (JsonElement)soundDefinitions);
                File destSoundsJson = new File(bedrockSoundsDir, "sound_definitions.json");
                Files.writeString(destSoundsJson.toPath(), (CharSequence)gson.toJson((JsonElement)bedrockJson), StandardCharsets.UTF_8, new OpenOption[0]);
            }
            catch (Exception e) {
                this.plugin.getPluginLogger().error("Error converting sounds.json: " + e.getMessage());
            }
        }
    }

    private String mapSoundPath(String path) {
        if (path.startsWith("minecraft:")) {
            path = path.substring("minecraft:".length());
        }
        if (path.endsWith(".ogg")) {
            path = path.substring(0, path.length() - 4);
        }
        return path;
    }

    private void copyDirectoryContents(File sourceDir, File destDir) throws IOException {
        ArrayList<File> files = new ArrayList<File>();
        this.scanDirectory(sourceDir, files);
        for (File f : files) {
            String relativePath = sourceDir.toPath().relativize(f.toPath()).toString().replace('\\', '/');
            File destFile = new File(destDir, relativePath);
            destFile.getParentFile().mkdirs();
            Files.copy(f.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void scanDirectory(File directory, List<File> files) {
        File[] list = directory.listFiles();
        if (list == null) {
            return;
        }
        for (File file : list) {
            if (file.isDirectory()) {
                this.scanDirectory(file, files);
                continue;
            }
            files.add(file);
        }
    }

    public int getMixerFilesCount() {
        ArrayList<File> files = new ArrayList<File>();
        this.scanDirectory(this.mixerDir, files);
        int count = 0;
        for (File f : files) {
            if (!f.getName().endsWith(".zip") && !f.getName().endsWith(".mcpack")) continue;
            ++count;
        }
        return count;
    }

    private void scanForPacks(File dir, List<File> javaPacks, List<File> bedrockPacks, List<File> javaDirs, List<File> bedrockDirs) {
        if (dir == null || !dir.exists() || !dir.isDirectory()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (f.isDirectory()) {
                if (f.getName().equalsIgnoreCase("temp") || f.getName().equalsIgnoreCase("final")) continue;
                File mcmeta = new File(f, "pack.mcmeta");
                File manifest = new File(f, "manifest.json");
                if (mcmeta.exists()) {
                    javaDirs.add(f);
                    continue;
                }
                if (manifest.exists()) {
                    bedrockDirs.add(f);
                    continue;
                }
                this.scanForPacks(f, javaPacks, bedrockPacks, javaDirs, bedrockDirs);
                continue;
            }
            if (!f.isFile() || !f.getName().endsWith(".zip") && !f.getName().endsWith(".mcpack")) continue;
            try {
                String packType = this.determinePackType(f);
                if ("java".equals(packType)) {
                    javaPacks.add(f);
                    continue;
                }
                if (!"bedrock".equals(packType)) continue;
                bedrockPacks.add(f);
            }
            catch (Exception exception) {
                // empty catch block
            }
        }
    }

    private String determinePackType(File file) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(file));){
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.equals("pack.mcmeta") || name.endsWith("/pack.mcmeta")) {
                    String string = "java";
                    return string;
                }
                if (name.equals("manifest.json") || name.endsWith("/manifest.json")) {
                    String string = "bedrock";
                    return string;
                }
                zis.closeEntry();
            }
        }
        return "unknown";
    }

    private void extractAndMergePack(File source, File destDir, String type, boolean isZip, String sourceName) throws IOException {
        String cleanSourceName = sourceName.replace(".zip", "").replace(".mcpack", "");
        String primaryName = this.plugin.getConfigManager().getPrimaryMetadataPack();
        boolean isPrimary = cleanSourceName.equalsIgnoreCase(primaryName) || sourceName.equalsIgnoreCase(primaryName);

        File tempPackDir = new File(destDir.getParentFile(), "temp_pack_" + java.util.UUID.randomUUID().toString());
        tempPackDir.mkdirs();

        try {
            if (isZip) {
                this.unzipToTempDir(source, tempPackDir);
            } else {
                this.copyFolderToTempDir(source, tempPackDir);
            }

            this.flattenSingleRootDirectory(tempPackDir);

            this.mergeExtractedPack(tempPackDir, destDir, type, isPrimary);
        } finally {
            this.deleteDirectory(tempPackDir);
        }
    }

    private void unzipToTempDir(File zipFile, File tempDir) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile));){
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (entry.isDirectory()) {
                    new File(tempDir, name).mkdirs();
                    zis.closeEntry();
                    continue;
                }

                File destFile = new File(tempDir, name);
                destFile.getParentFile().mkdirs();
                byte[] newBytes = this.readEntryBytes(zis);
                Files.write(destFile.toPath(), newBytes, new OpenOption[0]);
                zis.closeEntry();
            }
        }
    }

    private void copyFolderToTempDir(File sourceFolder, File tempDir) throws IOException {
        ArrayList<File> files = new ArrayList<File>();
        this.scanDirectory(sourceFolder, files);
        for (File f : files) {
            String relativePath = sourceFolder.toPath().relativize(f.toPath()).toString().replace('\\', '/');
            File destFile = new File(tempDir, relativePath);
            destFile.getParentFile().mkdirs();
            Files.copy(f.toPath(), destFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void flattenSingleRootDirectory(File dir) {
        File mcmeta = new File(dir, "pack.mcmeta");
        File manifest = new File(dir, "manifest.json");
        if (mcmeta.exists() || manifest.exists()) {
            return;
        }
        File[] files = dir.listFiles();
        if (files != null && files.length == 1 && files[0].isDirectory()) {
            File subDir = files[0];
            File subMcmeta = new File(subDir, "pack.mcmeta");
            File subManifest = new File(subDir, "manifest.json");
            if (subMcmeta.exists() || subManifest.exists() || new File(subDir, "assets").exists()) {
                this.plugin.getPluginLogger().info("Detected nested folder " + subDir.getName() + " in resource pack. Extracting contents to root...");
                File[] children = subDir.listFiles();
                if (children != null) {
                    for (File child : children) {
                        try {
                            Files.move(child.toPath(), new File(dir, child.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
                        }
                        catch (IOException e) {
                            this.plugin.getPluginLogger().warn("Error extracting " + child.getName() + ": " + e.getMessage());
                        }
                    }
                }
                subDir.delete();
            }
        }
    }

    private void mergeExtractedPack(File sourceDir, File destDir, String type, boolean isPrimary) throws IOException {
        ArrayList<File> files = new ArrayList<File>();
        this.scanDirectory(sourceDir, files);
        for (File f : files) {
            String relativePath = sourceDir.toPath().relativize(f.toPath()).toString().replace('\\', '/');
            File destFile = new File(destDir, relativePath);
            destFile.getParentFile().mkdirs();
            
            if (destFile.exists() && destFile.isDirectory()) {
                if (f.length() == 0) {
                    continue; // Skip ghost files (malformed directory entries from archive)
                } else {
                    this.plugin.getPluginLogger().warn("Conflict: Attempted to overwrite a directory with a file! Skipping: " + relativePath);
                    continue;
                }
            }

            byte[] bytes = Files.readAllBytes(f.toPath());
            
            if (destFile.exists()) {
                if (relativePath.equals("pack.mcmeta") || relativePath.equals("pack.png")) {
                    if (!isPrimary) {
                        continue; // Do not overwrite if we are not primary
                    }
                    Files.write(destFile.toPath(), bytes, new OpenOption[0]);
                    continue;
                }
                if (relativePath.endsWith(".json") && !relativePath.equals("pack.mcmeta")) {
                    this.mergeJsonFile(destFile, bytes);
                    continue;
                }
                if (relativePath.endsWith(".lang") && "bedrock".equals(type)) {
                    this.mergeLangFile(destFile, bytes);
                    continue;
                }
                Files.write(destFile.toPath(), bytes, new OpenOption[0]);
            } else {
                Files.write(destFile.toPath(), bytes, new OpenOption[0]);
            }
        }
    }

    private byte[] readEntryBytes(ZipInputStream zis) throws IOException {
        int len;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        while ((len = zis.read(buffer)) > 0) {
            baos.write(buffer, 0, len);
        }
        return baos.toByteArray();
    }

    private void mergePackMcmeta(File destFile, byte[] newBytes) {
        try {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String existingContent = Files.readString(destFile.toPath(), StandardCharsets.UTF_8);
            String newContent = new String(newBytes, StandardCharsets.UTF_8);
            JsonObject existingJson = parseJsonLenient(existingContent).getAsJsonObject();
            JsonObject newJson = parseJsonLenient(newContent).getAsJsonObject();
            if (existingJson.has("pack") && newJson.has("pack")) {
                JsonObject existingPack = existingJson.getAsJsonObject("pack");
                JsonObject newPack = newJson.getAsJsonObject("pack");
                int existingFormat = existingPack.has("pack_format") ? existingPack.get("pack_format").getAsInt() : 0;
                int newFormat = newPack.has("pack_format") ? newPack.get("pack_format").getAsInt() : 0;
                existingPack.addProperty("pack_format", (Number)Math.max(existingFormat, newFormat));
                String existingDesc = existingPack.has("description") ? existingPack.get("description").getAsString() : "";
                String newDesc = newPack.has("description") ? newPack.get("description").getAsString() : "";
                String combinedDesc = existingDesc.isEmpty() ? newDesc : existingDesc + " | " + newDesc;
                existingPack.addProperty("description", combinedDesc);
            }
            Files.writeString(destFile.toPath(), (CharSequence)gson.toJson((JsonElement)existingJson), StandardCharsets.UTF_8, new OpenOption[0]);
        }
        catch (Exception e) {
            this.plugin.getPluginLogger().error("Error merging pack.mcmeta: " + e.getMessage());
            try {
                Files.write(destFile.toPath(), newBytes, new OpenOption[0]);
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    private JsonElement parseJsonLenient(String json) {
        com.google.gson.stream.JsonReader reader = new com.google.gson.stream.JsonReader(new java.io.StringReader(json));
        reader.setLenient(true);
        return com.google.gson.JsonParser.parseReader(reader);
    }

    private void mergeJsonFile(File destFile, byte[] newBytes) {
        try {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String existingContent = Files.readString(destFile.toPath(), StandardCharsets.UTF_8);
            String newContent = new String(newBytes, StandardCharsets.UTF_8);
            JsonElement existingJson = parseJsonLenient(existingContent);
            JsonElement newJson = parseJsonLenient(newContent);
            JsonElement merged = this.mergeJson(existingJson, newJson);
            Files.writeString(destFile.toPath(), (CharSequence)gson.toJson(merged), StandardCharsets.UTF_8, new OpenOption[0]);
        }
        catch (Exception e) {
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().warn("Error merging JSON file " + destFile.getName() + ", overwriting directly: " + e.getMessage());
            }
            try {
                Files.write(destFile.toPath(), newBytes, new OpenOption[0]);
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    private JsonElement mergeJson(JsonElement target, JsonElement source) {
        if (target == null || target.isJsonNull()) {
            return source;
        }
        if (source == null || source.isJsonNull()) {
            return target;
        }
        if (target.isJsonObject() && source.isJsonObject()) {
            JsonObject targetObj = target.getAsJsonObject();
            JsonObject sourceObj = source.getAsJsonObject();
            for (String key : sourceObj.keySet()) {
                JsonElement sourceVal = sourceObj.get(key);
                if (targetObj.has(key)) {
                    JsonElement targetVal = targetObj.get(key);
                    if (targetVal.isJsonArray() && sourceVal.isJsonArray()) {
                        JsonArray targetArr = targetVal.getAsJsonArray();
                        JsonArray sourceArr = sourceVal.getAsJsonArray();
                        JsonArray mergedArr = new JsonArray();
                        mergedArr.addAll(targetArr);
                        mergedArr.addAll(sourceArr);
                        targetObj.add(key, (JsonElement)mergedArr);
                        continue;
                    }
                    targetObj.add(key, this.mergeJson(targetVal, sourceVal));
                    continue;
                }
                targetObj.add(key, sourceVal);
            }
            return targetObj;
        }
        if (target.isJsonArray() && source.isJsonArray()) {
            JsonArray targetArr = target.getAsJsonArray();
            JsonArray sourceArr = source.getAsJsonArray();
            JsonArray mergedArr = new JsonArray();
            mergedArr.addAll(targetArr);
            mergedArr.addAll(sourceArr);
            return mergedArr;
        }
        return source;
    }

    private void mergeLangFile(File destFile, byte[] newBytes) {
        try {
            LinkedHashMap<String, String> langMap = new LinkedHashMap<String, String>();
            this.readLangFile(destFile, langMap);
            try (BufferedReader reader = new BufferedReader(new InputStreamReader((InputStream)new ByteArrayInputStream(newBytes), StandardCharsets.UTF_8));){
                String line;
                while ((line = reader.readLine()) != null) {
                    int eqIdx;
                    if ((line = line.trim()).isEmpty() || line.startsWith("#") || line.startsWith("//") || (eqIdx = line.indexOf(61)) <= 0) continue;
                    String key = line.substring(0, eqIdx).trim();
                    String value = line.substring(eqIdx + 1).trim();
                    langMap.put(key, value);
                }
            }
            this.writeLangFile(destFile, langMap);
        }
        catch (Exception e) {
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().warn("Error merging .lang file " + destFile.getName() + ", overwriting directly: " + e.getMessage());
            }
            try {
                Files.write(destFile.toPath(), newBytes, new OpenOption[0]);
            }
            catch (IOException iOException) {
                // empty catch block
            }
        }
    }

    private void readLangFile(File file, Map<String, String> map) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader((InputStream)new FileInputStream(file), StandardCharsets.UTF_8));){
            String line;
            while ((line = reader.readLine()) != null) {
                int eqIdx;
                if ((line = line.trim()).isEmpty() || line.startsWith("#") || line.startsWith("//") || (eqIdx = line.indexOf(61)) <= 0) continue;
                String key = line.substring(0, eqIdx).trim();
                String value = line.substring(eqIdx + 1).trim();
                map.put(key, value);
            }
        }
    }

    private void writeLangFile(File file, Map<String, String> map) throws IOException {
        file.getParentFile().mkdirs();
        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter((OutputStream)new FileOutputStream(file), StandardCharsets.UTF_8));){
            for (Map.Entry<String, String> entry : map.entrySet()) {
                writer.write(entry.getKey() + "=" + entry.getValue());
                writer.newLine();
            }
        }
    }

    private void updateBedrockManifest(File manifestFile) {
        try {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String content = Files.readString(manifestFile.toPath(), StandardCharsets.UTF_8);
            JsonObject json = (JsonObject)gson.fromJson(content, JsonObject.class);
            if (json.has("header")) {
                JsonObject header = json.getAsJsonObject("header");
                header.addProperty("uuid", UUID.randomUUID().toString());
                header.addProperty("name", "AlexPack Bedrock (Merged)");
                header.addProperty("description", "Automatically merged Bedrock resource pack by AlexPack");
            }
            if (json.has("modules")) {
                JsonArray modules = json.getAsJsonArray("modules");
                for (int i = 0; i < modules.size(); ++i) {
                    JsonElement el = modules.get(i);
                    if (!el.isJsonObject()) continue;
                    JsonObject module = el.getAsJsonObject();
                    module.addProperty("uuid", UUID.randomUUID().toString());
                    module.addProperty("description", "AlexPack Bedrock Resource Module");
                }
            }
            Files.writeString(manifestFile.toPath(), (CharSequence)gson.toJson((JsonElement)json), StandardCharsets.UTF_8, new OpenOption[0]);
        }
        catch (Exception e) {
            this.plugin.getPluginLogger().warn("Error generating new Bedrock manifest UUIDs: " + e.getMessage());
        }
    }

    private void zipDirectory(File sourceFolder, File zipFile) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile));){
            this.zipSubDirectory("", sourceFolder, zos);
        }
    }

    private void zipSubDirectory(String basePath, File dir, ZipOutputStream zos) throws IOException {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        byte[] buffer = new byte[4096];
        for (File file : files) {
            if (file.isDirectory()) {
                String path = basePath + file.getName() + "/";
                zos.putNextEntry(new ZipEntry(path));
                zos.closeEntry();
                this.zipSubDirectory(path, file, zos);
                continue;
            }
            try (FileInputStream fis = new FileInputStream(file);){
                int len;
                zos.putNextEntry(new ZipEntry(basePath + file.getName()));
                while ((len = fis.read(buffer)) > 0) {
                    zos.write(buffer, 0, len);
                }
                zos.closeEntry();
            }
        }
    }

    private void deleteDirectory(File file) {
        File[] children;
        if (file.isDirectory() && (children = file.listFiles()) != null) {
            for (File child : children) {
                this.deleteDirectory(child);
            }
        }
        file.delete();
    }

    private byte[] calculateSHA1(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-1");
        try (FileInputStream fis = new FileInputStream(file);){
            int len;
            byte[] buffer = new byte[8192];
            while ((len = fis.read(buffer)) > 0) {
                digest.update(buffer, 0, len);
            }
        }
        return digest.digest();
    }

    private String byteToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private void postProcessPackMcmeta(File tempJavaDir) {
        File mcmetaFile = new File(tempJavaDir, "pack.mcmeta");
        if (!mcmetaFile.exists()) {
            try {
                JsonObject pack = new JsonObject();
                pack.addProperty("pack_format", (Number)34);
                JsonObject supported = new JsonObject();
                supported.addProperty("min_inclusive", (Number)4);
                supported.addProperty("max_inclusive", (Number)100);
                pack.add("supported_formats", (JsonElement)supported);
                pack.addProperty("description", "AlexPack Merged Resource Pack");
                JsonObject root = new JsonObject();
                root.add("pack", (JsonElement)pack);
                Gson gson = new GsonBuilder().setPrettyPrinting().create();
                Files.writeString(mcmetaFile.toPath(), (CharSequence)gson.toJson((JsonElement)root), StandardCharsets.UTF_8, new OpenOption[0]);
            }
            catch (IOException e) {
                this.plugin.getPluginLogger().error("Error generating new pack.mcmeta: " + e.getMessage());
            }
            return;
        }
        try {
            Gson gson = new GsonBuilder().setPrettyPrinting().create();
            String content = Files.readString(mcmetaFile.toPath(), StandardCharsets.UTF_8);
            JsonObject root = (JsonObject)gson.fromJson(content, JsonObject.class);
            if (root.has("pack")) {
                JsonObject pack = root.getAsJsonObject("pack");
                pack.remove("min_format");
                pack.remove("max_format");
                int existingFormat = pack.has("pack_format") ? pack.get("pack_format").getAsInt() : 34;
                pack.addProperty("pack_format", (Number)Math.max(existingFormat, 34));
                JsonObject supported = new JsonObject();
                supported.addProperty("min_inclusive", (Number)4);
                supported.addProperty("max_inclusive", (Number)100);
                pack.add("supported_formats", (JsonElement)supported);
            } else {
                JsonObject pack = new JsonObject();
                pack.addProperty("pack_format", (Number)34);
                JsonObject supported = new JsonObject();
                supported.addProperty("min_inclusive", (Number)4);
                supported.addProperty("max_inclusive", (Number)100);
                pack.add("supported_formats", (JsonElement)supported);
                pack.addProperty("description", "AlexPack Merged Resource Pack");
                root.add("pack", (JsonElement)pack);
            }
            Files.writeString(mcmetaFile.toPath(), (CharSequence)gson.toJson((JsonElement)root), StandardCharsets.UTF_8, new OpenOption[0]);
            if (this.plugin.getConfigManager().isDebugEnabled()) {
                this.plugin.getPluginLogger().info("pack.mcmeta was successfully patched with supported_formats for compatibility.");
            }
        }
        catch (Exception e) {
            this.plugin.getPluginLogger().error("Error patching pack.mcmeta: " + e.getMessage());
        }
    }
}

