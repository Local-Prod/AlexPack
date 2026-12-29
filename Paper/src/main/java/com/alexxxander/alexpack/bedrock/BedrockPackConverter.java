package com.alexxxander.alexpack.bedrock;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Full-featured Java-to-Bedrock Resource Pack Converter for AlexPack.
 * Converts:
 * - Bitmap fonts / ranks / emojis -> Bedrock font/glyph_XX.png (16x16 sheets), hiding large GUI overlays & negative spaces
 * - 1.21.4+ items/*.json & Legacy custom_model_data overrides (2D & 3D) -> .geo.json, attachables, animations, UV-stitched textures & isometric 2D icons
 * - Multi-namespace sounds.json + .ogg -> sound_definitions.json + sounds/
 * - Lang files -> texts/*.lang + languages.json
 * - Vanilla textures (filtering out unused Java mod namespaces & incompatible GUI/shader assets)
 * - Geyser Custom Item Mappings (for GeyserDefineCustomItemsEvent & v2 JSON export)
 */
public class BedrockPackConverter {

    private static final int GLYPH_CELL_SIZE = 32;
    private static final int GLYPH_SHEET_SIZE = GLYPH_CELL_SIZE * 16; // 512x512
    private static final int MAX_VISIBLE_FONT_HEIGHT = 32;
    private static final int ICON_SIZE = 64;

    private static final Set<String> VALID_VANILLA_TEXTURE_DIRS = Set.of(
            "item", "block", "entity", "environment", "particle", "painting", "colormap", "misc"
    );

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public static class CustomItemEntry {
        public final String javaBaseItem;      // e.g., "minecraft:paper" (nullable for pure 1.21.4+ item_model)
        public final Integer customModelData;  // e.g., 1 (nullable for pure 1.21.4+ item_model)
        public final String itemModelKey;      // e.g., "myfurniture:black_computer" (nullable for legacy CMD)
        public final String bedrockIdentifier; // e.g., "alexpack:myfurniture_black_computer"
        public final String iconName;          // e.g., "alexpack_myfurniture_black_computer"
        public final boolean is3D;

        public CustomItemEntry(String javaBaseItem, Integer customModelData, String itemModelKey,
                               String bedrockIdentifier, String iconName, boolean is3D) {
            this.javaBaseItem = javaBaseItem;
            this.customModelData = customModelData;
            this.itemModelKey = itemModelKey;
            this.bedrockIdentifier = bedrockIdentifier;
            this.iconName = iconName;
            this.is3D = is3D;
        }
    }

    public static class ConversionResult {
        public int glyphsConverted = 0;
        public int hiddenGuiGlyphs = 0;
        public int glyphSheetsWritten = 0;
        public int items2DConverted = 0;
        public int items3DConverted = 0;
        public int soundsConverted = 0;
        public int langFilesConverted = 0;
        public int vanillaTexturesCopied = 0;
        public final List<CustomItemEntry> customItems = new ArrayList<>();
    }

    public ConversionResult convert(File javaDir, File bedrockDir, File mappingsOutFile,
                                    Consumer<String> infoLog, Consumer<String> warnLog) throws IOException {
        bedrockDir.mkdirs();
        ConversionResult result = new ConversionResult();

        Map<String, String> itemTextureAtlas = new LinkedHashMap<>();
        Map<String, String> terrainTextureAtlas = new LinkedHashMap<>();

        // 1. Copy pack icon
        copyPackIcon(javaDir, bedrockDir);

        // 2. Copy valid vanilla textures (skip Java GUI sprites, shaders, and mod namespaces)
        copyVanillaTextures(javaDir, bedrockDir, itemTextureAtlas, terrainTextureAtlas, result);

        // 3. Convert fonts (ranks, emojis, icons -> font/glyph_XX.png; hide negative spaces & tall GUI overlays)
        convertFonts(javaDir, bedrockDir, result, warnLog);

        // 4. Convert custom items (1.21.4+ items/*.json + legacy custom_model_data overrides) -> 2D & 3D Bedrock assets
        convertCustomItems(javaDir, bedrockDir, itemTextureAtlas, result, warnLog);

        // 5. Write item_texture.json & terrain_texture.json
        writeTextureDefinitions(bedrockDir, itemTextureAtlas, terrainTextureAtlas);

        // 6. Convert lang files
        convertLangFiles(javaDir, bedrockDir, result, warnLog);

        // 7. Convert sounds (all namespaces)
        convertSounds(javaDir, bedrockDir, result, warnLog);

        // 8. Export Geyser mappings JSON (v2 format)
        if (mappingsOutFile != null && !result.customItems.isEmpty()) {
            writeGeyserMappingsJson(mappingsOutFile, result.customItems);
        }

        // 9. Generate deterministic manifest.json
        writeManifest(bedrockDir, result);

        if (infoLog != null) {
            infoLog.accept(String.format(
                    "Bedrock conversion complete: %d glyphs (%d pages, %d hidden GUI/space), %d 3D models, %d 2D items, %d sounds, %d langs, %d vanilla textures.",
                    result.glyphsConverted, result.glyphSheetsWritten, result.hiddenGuiGlyphs,
                    result.items3DConverted, result.items2DConverted,
                    result.soundsConverted, result.langFilesConverted, result.vanillaTexturesCopied
            ));
        }

        return result;
    }

    private void copyPackIcon(File javaDir, File bedrockDir) {
        File packPng = new File(javaDir, "pack.png");
        if (!packPng.exists() || !packPng.isFile()) {
            return;
        }
        try {
            BufferedImage img = ImageIO.read(packPng);
            if (img != null) {
                File dest = new File(bedrockDir, "pack_icon.png");
                ImageIO.write(img, "PNG", dest);
            }
        } catch (Exception ignored) {
        }
    }

    private void copyVanillaTextures(File javaDir, File bedrockDir,
                                     Map<String, String> itemTextureAtlas,
                                     Map<String, String> terrainTextureAtlas,
                                     ConversionResult result) throws IOException {
        File mcTexturesDir = new File(javaDir, "assets/minecraft/textures");
        if (!mcTexturesDir.exists() || !mcTexturesDir.isDirectory()) {
            return;
        }

        List<File> files = new ArrayList<>();
        scanDirectory(mcTexturesDir, files);

        for (File file : files) {
            String rel = mcTexturesDir.toPath().relativize(file.toPath()).toString().replace('\\', '/');
            if (!rel.endsWith(".png")) {
                continue; // Skip .mcmeta and non-png files
            }

            int slashIdx = rel.indexOf('/');
            if (slashIdx <= 0) {
                continue;
            }
            String category = rel.substring(0, slashIdx);
            if (!VALID_VANILLA_TEXTURE_DIRS.contains(category)) {
                continue; // Skip gui/, font/, flags/ etc.
            }

            String targetPath;
            if (category.equals("item")) {
                String sub = rel.substring("item/".length());
                targetPath = "textures/items/" + sub;
                String name = stripExtension(sub).replace('/', '_');
                itemTextureAtlas.put(name, "textures/items/" + stripExtension(sub));
            } else if (category.equals("block")) {
                String sub = rel.substring("block/".length());
                targetPath = "textures/blocks/" + sub;
                String name = stripExtension(sub).replace('/', '_');
                terrainTextureAtlas.put(name, "textures/blocks/" + stripExtension(sub));
            } else {
                targetPath = "textures/" + rel;
            }

            File targetFile = new File(bedrockDir, targetPath);
            targetFile.getParentFile().mkdirs();
            Files.copy(file.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
            result.vanillaTexturesCopied++;
        }
    }

    // =========================================================================
    // 1. FONT / GLYPH CONVERTER (Ranks, Emojis, Icons -> font/glyph_XX.png)
    // =========================================================================

    private void convertFonts(File javaDir, File bedrockDir, ConversionResult result, Consumer<String> warnLog) {
        File assetsDir = new File(javaDir, "assets");
        if (!assetsDir.exists() || !assetsDir.isDirectory()) {
            return;
        }

        List<File> fontFiles = new ArrayList<>();
        File defaultFont = new File(javaDir, "assets/minecraft/font/default.json");
        if (defaultFont.exists() && defaultFont.isFile()) {
            fontFiles.add(defaultFont);
        }

        File[] namespaces = assetsDir.listFiles(File::isDirectory);
        if (namespaces != null) {
            for (File nsDir : namespaces) {
                File fontDir = new File(nsDir, "font");
                if (!fontDir.exists() || !fontDir.isDirectory()) continue;
                File[] jsons = fontDir.listFiles((d, name) -> name.endsWith(".json"));
                if (jsons == null) continue;
                for (File f : jsons) {
                    if (!f.equals(defaultFont)) {
                        fontFiles.add(f);
                    }
                }
            }
        }

        if (fontFiles.isEmpty()) {
            return;
        }

        Map<Integer, BufferedImage> pages = new LinkedHashMap<>();
        Set<Integer> writtenCodePoints = new HashSet<>();

        for (File fontFile : fontFiles) {
            try {
                JsonElement rootEl = parseJsonLenient(Files.readString(fontFile.toPath(), StandardCharsets.UTF_8));
                if (rootEl == null || !rootEl.isJsonObject()) continue;
                JsonObject root = rootEl.getAsJsonObject();
                if (!root.has("providers") || !root.get("providers").isJsonArray()) continue;

                JsonArray providers = root.getAsJsonArray("providers");
                for (JsonElement provEl : providers) {
                    if (!provEl.isJsonObject()) continue;
                    JsonObject prov = provEl.getAsJsonObject();
                    String type = prov.has("type") ? prov.get("type").getAsString() : "";

                    if ("space".equals(type) && prov.has("advances") && prov.get("advances").isJsonObject()) {
                        JsonObject advances = prov.getAsJsonObject("advances");
                        for (String key : advances.keySet()) {
                            if (key.isEmpty()) continue;
                            int cp = key.codePointAt(0);
                            if (isPrivateUseArea(cp) && !writtenCodePoints.contains(cp)) {
                                // Ensure PUA negative/positive space chars map to transparent glyph instead of missing-box
                                getOrCreateGlyphPage(pages, cp >> 8);
                                writtenCodePoints.add(cp);
                                result.hiddenGuiGlyphs++;
                            }
                        }
                    } else if ("bitmap".equals(type)) {
                        processBitmapProvider(javaDir, prov, pages, writtenCodePoints, result, warnLog);
                    }
                }
            } catch (Exception e) {
                if (warnLog != null) {
                    warnLog.accept("Error converting font " + fontFile.getName() + ": " + e.getMessage());
                }
            }
        }

        if (!pages.isEmpty()) {
            File fontOutDir = new File(bedrockDir, "font");
            fontOutDir.mkdirs();
            for (Map.Entry<Integer, BufferedImage> entry : pages.entrySet()) {
                String hex = String.format("%02X", entry.getKey());
                File outFile = new File(fontOutDir, "glyph_" + hex + ".png");
                try {
                    ImageIO.write(entry.getValue(), "PNG", outFile);
                    result.glyphSheetsWritten++;
                } catch (IOException e) {
                    if (warnLog != null) {
                        warnLog.accept("Failed to write " + outFile.getName() + ": " + e.getMessage());
                    }
                }
            }
        }
    }

    private void processBitmapProvider(File javaDir, JsonObject prov,
                                       Map<Integer, BufferedImage> pages,
                                       Set<Integer> writtenCodePoints,
                                       ConversionResult result,
                                       Consumer<String> warnLog) {
        if (!prov.has("file") || !prov.has("chars") || !prov.get("chars").isJsonArray()) {
            return;
        }
        String fileRef = prov.get("file").getAsString();
        int height = prov.has("height") ? prov.get("height").getAsInt() : 8;
        JsonArray charsArr = prov.getAsJsonArray("chars");
        if (charsArr.isEmpty()) {
            return;
        }

        List<int[]> rows = new ArrayList<>();
        int maxCols = 0;
        for (JsonElement rowEl : charsArr) {
            if (!rowEl.isJsonPrimitive()) continue;
            int[] cps = rowEl.getAsString().codePoints().toArray();
            rows.add(cps);
            if (cps.length > maxCols) {
                maxCols = cps.length;
            }
        }
        if (rows.isEmpty() || maxCols == 0) {
            return;
        }

        // Tall GUI overlays / giant banners (e.g. height 160-256) cannot render properly in Bedrock text.
        // Map their PUA codepoints to transparent cells so Bedrock players don't see broken boxes or squished GUI textures.
        if (height > MAX_VISIBLE_FONT_HEIGHT) {
            for (int[] row : rows) {
                for (int cp : row) {
                    if (cp != 0 && isPrivateUseArea(cp) && !writtenCodePoints.contains(cp)) {
                        getOrCreateGlyphPage(pages, cp >> 8);
                        writtenCodePoints.add(cp);
                        result.hiddenGuiGlyphs++;
                    }
                }
            }
            return;
        }

        File texFile = resolveTextureFile(javaDir, fileRef);
        if (texFile == null || !texFile.exists()) {
            return;
        }

        BufferedImage srcImg;
        try {
            srcImg = ImageIO.read(texFile);
            if (srcImg == null) return;
        } catch (Exception e) {
            if (warnLog != null) {
                warnLog.accept("Failed to read bitmap texture " + fileRef + ": " + e.getMessage());
            }
            return;
        }

        int srcCellW = Math.max(1, srcImg.getWidth() / maxCols);
        int srcCellH = Math.max(1, srcImg.getHeight() / rows.size());

        for (int r = 0; r < rows.size(); r++) {
            int[] row = rows.get(r);
            for (int c = 0; c < row.length; c++) {
                int cp = row[c];
                if (cp == 0 || cp < 0x20 || cp > 0xFFFF) continue;
                if (writtenCodePoints.contains(cp)) continue;

                int sx = c * srcCellW;
                int sy = r * srcCellH;
                int sw = Math.min(srcCellW, srcImg.getWidth() - sx);
                int sh = Math.min(srcCellH, srcImg.getHeight() - sy);
                if (sw <= 0 || sh <= 0) continue;

                BufferedImage cell = srcImg.getSubimage(sx, sy, sw, sh);
                drawGlyphIntoPage(pages, cp, cell);
                writtenCodePoints.add(cp);
                result.glyphsConverted++;
            }
        }
    }

    private void drawGlyphIntoPage(Map<Integer, BufferedImage> pages, int codePoint, BufferedImage glyph) {
        int pageNum = (codePoint >> 8) & 0xFF;
        int cellRow = (codePoint & 0xFF) >> 4;
        int cellCol = codePoint & 0x0F;

        BufferedImage sheet = getOrCreateGlyphPage(pages, pageNum);
        int destX = cellCol * GLYPH_CELL_SIZE;
        int destY = cellRow * GLYPH_CELL_SIZE;

        // Trim empty transparent margins horizontally/vertically only if needed to preserve aspect ratio cleanly
        int gw = glyph.getWidth();
        int gh = glyph.getHeight();
        double scale = Math.min((double) GLYPH_CELL_SIZE / gw, (double) GLYPH_CELL_SIZE / gh);
        int drawW = Math.max(1, (int) Math.round(gw * scale));
        int drawH = Math.max(1, (int) Math.round(gh * scale));
        int offsetX = (GLYPH_CELL_SIZE - drawW) / 2;
        int offsetY = (GLYPH_CELL_SIZE - drawH) / 2;

        Graphics2D g = sheet.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(glyph, destX + offsetX, destY + offsetY, drawW, drawH, null);
        } finally {
            g.dispose();
        }
    }

    private BufferedImage getOrCreateGlyphPage(Map<Integer, BufferedImage> pages, int pageNum) {
        return pages.computeIfAbsent(pageNum, k -> new BufferedImage(GLYPH_SHEET_SIZE, GLYPH_SHEET_SIZE, BufferedImage.TYPE_INT_ARGB));
    }

    private boolean isPrivateUseArea(int cp) {
        return cp >= 0xE000 && cp <= 0xF8FF;
    }

    // =========================================================================
    // 2. CUSTOM ITEMS & 3D MODEL CONVERTER (1.21.4+ items/ & Legacy CMD)
    // =========================================================================

    private static class ResolvedModel {
        final Map<String, String> textures = new LinkedHashMap<>();
        JsonArray elements = null;
        JsonObject display = null;
    }

    private void convertCustomItems(File javaDir, File bedrockDir,
                                    Map<String, String> itemTextureAtlas,
                                    ConversionResult result,
                                    Consumer<String> warnLog) {
        File assetsDir = new File(javaDir, "assets");
        if (!assetsDir.exists() || !assetsDir.isDirectory()) {
            return;
        }

        // A. Scan 1.21.4+ assets/<ns>/items/*.json
        File[] nsDirs = assetsDir.listFiles(File::isDirectory);
        if (nsDirs != null) {
            for (File nsDir : nsDirs) {
                String ns = nsDir.getName();
                File itemsDir = new File(nsDir, "items");
                if (!itemsDir.exists() || !itemsDir.isDirectory()) continue;

                List<File> itemFiles = new ArrayList<>();
                scanDirectory(itemsDir, itemFiles);
                itemFiles.sort(Comparator.comparing(File::getPath));

                for (File itemFile : itemFiles) {
                    if (!itemFile.getName().endsWith(".json")) continue;
                    String relItem = itemsDir.toPath().relativize(itemFile.toPath()).toString().replace('\\', '/');
                    String itemName = stripExtension(relItem);
                    String itemModelKey = ns + ":" + itemName;
                    try {
                        JsonElement rootEl = parseJsonLenient(Files.readString(itemFile.toPath(), StandardCharsets.UTF_8));
                        if (rootEl == null || !rootEl.isJsonObject()) continue;
                        String modelRef = extractModelFromItemDefinition(rootEl.getAsJsonObject());
                        if (modelRef == null) continue;

                        String safeId = sanitizeIdentifier(ns + "_" + itemName);
                        convertSingleCustomItem(javaDir, bedrockDir, safeId, null, null, itemModelKey, modelRef, itemTextureAtlas, result, warnLog);
                    } catch (Exception e) {
                        if (warnLog != null) {
                            warnLog.accept("Error converting item " + itemModelKey + ": " + e.getMessage());
                        }
                    }
                }
            }
        }

        // B. Scan legacy assets/minecraft/models/item/*.json for custom_model_data overrides
        File mcItemModelsDir = new File(javaDir, "assets/minecraft/models/item");
        if (mcItemModelsDir.exists() && mcItemModelsDir.isDirectory()) {
            File[] modelFiles = mcItemModelsDir.listFiles((d, name) -> name.endsWith(".json"));
            if (modelFiles != null) {
                for (File mf : modelFiles) {
                    String baseName = stripExtension(mf.getName());
                    String javaBaseItem = "minecraft:" + baseName;
                    try {
                        JsonElement rootEl = parseJsonLenient(Files.readString(mf.toPath(), StandardCharsets.UTF_8));
                        if (rootEl == null || !rootEl.isJsonObject()) continue;
                        JsonObject obj = rootEl.getAsJsonObject();
                        if (!obj.has("overrides") || !obj.get("overrides").isJsonArray()) continue;

                        JsonArray overrides = obj.getAsJsonArray("overrides");
                        for (JsonElement ovEl : overrides) {
                            if (!ovEl.isJsonObject()) continue;
                            JsonObject ov = ovEl.getAsJsonObject();
                            if (!ov.has("predicate") || !ov.get("predicate").isJsonObject() || !ov.has("model")) continue;
                            JsonObject pred = ov.getAsJsonObject("predicate");
                            if (!pred.has("custom_model_data")) continue;
                            int cmd = pred.get("custom_model_data").getAsInt();
                            String modelRef = ov.get("model").getAsString();
                            String safeId = sanitizeIdentifier(baseName + "_cmd_" + cmd);

                            convertSingleCustomItem(javaDir, bedrockDir, safeId, javaBaseItem, cmd, null, modelRef, itemTextureAtlas, result, warnLog);
                        }
                    } catch (Exception e) {
                        if (warnLog != null) {
                            warnLog.accept("Error processing override in " + mf.getName() + ": " + e.getMessage());
                        }
                    }
                }
            }
        }
    }

    private String extractModelFromItemDefinition(JsonObject itemDef) {
        if (!itemDef.has("model") || !itemDef.get("model").isJsonObject()) {
            return null;
        }
        return extractModelRecursive(itemDef.getAsJsonObject("model"));
    }

    private String extractModelRecursive(JsonObject node) {
        if (node == null) return null;
        if (node.has("model") && node.get("model").isJsonPrimitive()) {
            return node.get("model").getAsString();
        }
        if (node.has("fallback") && node.get("fallback").isJsonObject()) {
            String m = extractModelRecursive(node.getAsJsonObject("fallback"));
            if (m != null) return m;
        }
        if (node.has("on_false") && node.get("on_false").isJsonObject()) {
            String m = extractModelRecursive(node.getAsJsonObject("on_false"));
            if (m != null) return m;
        }
        if (node.has("on_true") && node.get("on_true").isJsonObject()) {
            String m = extractModelRecursive(node.getAsJsonObject("on_true"));
            if (m != null) return m;
        }
        if (node.has("cases") && node.get("cases").isJsonArray()) {
            for (JsonElement el : node.getAsJsonArray("cases")) {
                if (el.isJsonObject() && el.getAsJsonObject().has("model") && el.getAsJsonObject().get("model").isJsonObject()) {
                    String m = extractModelRecursive(el.getAsJsonObject().getAsJsonObject("model"));
                    if (m != null) return m;
                }
            }
        }
        if (node.has("models") && node.get("models").isJsonArray()) {
            for (JsonElement el : node.getAsJsonArray("models")) {
                if (el.isJsonObject()) {
                    String m = extractModelRecursive(el.getAsJsonObject());
                    if (m != null) return m;
                }
            }
        }
        return null;
    }

    private void convertSingleCustomItem(File javaDir, File bedrockDir, String safeId,
                                         String javaBaseItem, Integer cmd, String itemModelKey,
                                         String modelRef, Map<String, String> itemTextureAtlas,
                                         ConversionResult result, Consumer<String> warnLog) throws IOException {
        ResolvedModel resolved = resolveModelChain(javaDir, modelRef, new HashSet<>());
        String bedrockId = "alexpack:" + safeId;
        String iconKey = "alexpack_" + safeId;

        boolean is3D = resolved.elements != null && !resolved.elements.isEmpty();

        if (is3D) {
            boolean ok = build3DModelAssets(javaDir, bedrockDir, safeId, bedrockId, iconKey, resolved, itemTextureAtlas, warnLog);
            if (ok) {
                result.items3DConverted++;
                result.customItems.add(new CustomItemEntry(javaBaseItem, cmd, itemModelKey, bedrockId, iconKey, true));
                return;
            }
        }

        // 2D fallback (or true 2D item / invisible item)
        build2DItemAssets(javaDir, bedrockDir, safeId, iconKey, resolved, itemTextureAtlas);
        result.items2DConverted++;
        result.customItems.add(new CustomItemEntry(javaBaseItem, cmd, itemModelKey, bedrockId, iconKey, false));
    }

    private ResolvedModel resolveModelChain(File javaDir, String modelRef, Set<String> visited) {
        ResolvedModel out = new ResolvedModel();
        if (modelRef == null || modelRef.isEmpty() || !visited.add(modelRef)) {
            return out;
        }

        File modelFile = resolveModelFile(javaDir, modelRef);
        if (modelFile == null || !modelFile.exists()) {
            return out;
        }

        try {
            JsonElement el = parseJsonLenient(Files.readString(modelFile.toPath(), StandardCharsets.UTF_8));
            if (el == null || !el.isJsonObject()) return out;
            JsonObject obj = el.getAsJsonObject();

            if (obj.has("parent") && obj.get("parent").isJsonPrimitive()) {
                String parentRef = obj.get("parent").getAsString();
                if (!parentRef.startsWith("builtin/") && !parentRef.equals("minecraft:builtin/generated")) {
                    ResolvedModel parentModel = resolveModelChain(javaDir, parentRef, visited);
                    out.textures.putAll(parentModel.textures);
                    out.elements = parentModel.elements;
                    out.display = parentModel.display;
                }
            }

            if (obj.has("textures") && obj.get("textures").isJsonObject()) {
                JsonObject texObj = obj.getAsJsonObject("textures");
                for (String key : texObj.keySet()) {
                    if (texObj.get(key).isJsonPrimitive()) {
                        out.textures.put(key, texObj.get(key).getAsString());
                    }
                }
            }

            if (obj.has("elements") && obj.get("elements").isJsonArray()) {
                out.elements = obj.getAsJsonArray("elements");
            }

            if (obj.has("display") && obj.get("display").isJsonObject()) {
                out.display = obj.getAsJsonObject("display");
            }
        } catch (Exception ignored) {
        }

        return out;
    }

    private String resolveTextureRef(Map<String, String> textures, String ref) {
        if (ref == null) return null;
        String current = ref;
        for (int depth = 0; depth < 8 && current != null && current.startsWith("#"); depth++) {
            String key = current.substring(1);
            current = textures.get(key);
        }
        return (current != null && !current.startsWith("#")) ? current : null;
    }

    private static class AtlasRegion {
        final int x, y, w, h;
        final BufferedImage image;

        AtlasRegion(int x, int y, int w, int h, BufferedImage image) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.image = image;
        }
    }

    private boolean build3DModelAssets(File javaDir, File bedrockDir, String safeId, String bedrockId,
                                       String iconKey, ResolvedModel model,
                                       Map<String, String> itemTextureAtlas,
                                       Consumer<String> warnLog) throws IOException {
        // 1. Collect all unique textures referenced by faces
        LinkedHashSet<String> usedTexRefs = new LinkedHashSet<>();
        for (JsonElement elemEl : model.elements) {
            if (!elemEl.isJsonObject()) continue;
            JsonObject elem = elemEl.getAsJsonObject();
            if (!elem.has("faces") || !elem.get("faces").isJsonObject()) continue;
            JsonObject faces = elem.getAsJsonObject("faces");
            for (String faceKey : faces.keySet()) {
                JsonObject face = faces.getAsJsonObject(faceKey);
                if (face.has("texture") && face.get("texture").isJsonPrimitive()) {
                    String resolvedTex = resolveTextureRef(model.textures, face.get("texture").getAsString());
                    if (resolvedTex != null) {
                        usedTexRefs.add(resolvedTex);
                    }
                }
            }
        }

        // Load textures & stitch atlas if > 1
        Map<String, BufferedImage> loadedTextures = new LinkedHashMap<>();
        for (String texRef : usedTexRefs) {
            File f = resolveTextureFile(javaDir, texRef);
            if (f != null && f.exists()) {
                try {
                    BufferedImage img = ImageIO.read(f);
                    if (img != null) {
                        loadedTextures.put(texRef, img);
                    }
                } catch (Exception ignored) {
                }
            }
        }

        if (loadedTextures.isEmpty()) {
            // Create a tiny 16x16 fallback white/transparent texture
            BufferedImage fallback = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            loadedTextures.put("__fallback__", fallback);
        }

        Map<String, AtlasRegion> regions = new HashMap<>();
        BufferedImage atlasImage;
        int atlasW, atlasH;

        if (loadedTextures.size() == 1) {
            Map.Entry<String, BufferedImage> only = loadedTextures.entrySet().iterator().next();
            atlasImage = only.getValue();
            atlasW = atlasImage.getWidth();
            atlasH = atlasImage.getHeight();
            regions.put(only.getKey(), new AtlasRegion(0, 0, atlasW, atlasH, atlasImage));
        } else {
            int maxW = 16, maxH = 16;
            for (BufferedImage img : loadedTextures.values()) {
                maxW = Math.max(maxW, img.getWidth());
                maxH = Math.max(maxH, img.getHeight());
            }
            int cols = (int) Math.ceil(Math.sqrt(loadedTextures.size()));
            int rows = (int) Math.ceil((double) loadedTextures.size() / cols);
            atlasW = cols * maxW;
            atlasH = rows * maxH;
            atlasImage = new BufferedImage(atlasW, atlasH, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = atlasImage.createGraphics();
            try {
                int idx = 0;
                for (Map.Entry<String, BufferedImage> entry : loadedTextures.entrySet()) {
                    int col = idx % cols;
                    int row = idx / cols;
                    int x = col * maxW;
                    int y = row * maxH;
                    BufferedImage img = entry.getValue();
                    g.drawImage(img, x, y, null);
                    regions.put(entry.getKey(), new AtlasRegion(x, y, img.getWidth(), img.getHeight(), img));
                    idx++;
                }
            } finally {
                g.dispose();
            }
        }

        // Write stitched model texture
        File modelTexFile = new File(bedrockDir, "textures/alexpack/models/" + safeId + ".png");
        modelTexFile.getParentFile().mkdirs();
        ImageIO.write(atlasImage, "PNG", modelTexFile);

        // 2. Build Bedrock .geo.json (format_version 1.12.0)
        JsonObject geoRoot = new JsonObject();
        geoRoot.addProperty("format_version", "1.12.0");
        JsonArray geoArr = new JsonArray();
        JsonObject geoEntry = new JsonObject();

        JsonObject desc = new JsonObject();
        desc.addProperty("identifier", "geometry.alexpack." + safeId);
        desc.addProperty("texture_width", atlasW);
        desc.addProperty("texture_height", atlasH);
        desc.addProperty("visible_bounds_width", 3);
        desc.addProperty("visible_bounds_height", 3);
        JsonArray boundsOffset = new JsonArray();
        boundsOffset.add(0);
        boundsOffset.add(0.5);
        boundsOffset.add(0);
        desc.add("visible_bounds_offset", boundsOffset);
        geoEntry.add("description", desc);

        JsonArray bones = new JsonArray();
        JsonObject rootBone = new JsonObject();
        rootBone.addProperty("name", "alexpack_root");
        rootBone.add("pivot", jsonVec3(0, 0, 0));
        JsonArray rootCubes = new JsonArray();

        int rotBoneIndex = 0;
        for (JsonElement elemEl : model.elements) {
            if (!elemEl.isJsonObject()) continue;
            JsonObject elem = elemEl.getAsJsonObject();
            if (!elem.has("from") || !elem.has("to")) continue;

            JsonArray from = elem.getAsJsonArray("from");
            JsonArray to = elem.getAsJsonArray("to");
            double x1 = from.get(0).getAsDouble(), y1 = from.get(1).getAsDouble(), z1 = from.get(2).getAsDouble();
            double x2 = to.get(0).getAsDouble(), y2 = to.get(1).getAsDouble(), z2 = to.get(2).getAsDouble();

            // Java [0..16] -> Bedrock centered around [8, 0, 8] with inverted X
            double bx = 8.0 - x2;
            double by = y1;
            double bz = z1 - 8.0;
            double sx = Math.abs(x2 - x1);
            double sy = Math.abs(y2 - y1);
            double sz = Math.abs(z2 - z1);

            JsonObject cube = new JsonObject();
            cube.add("origin", jsonVec3(bx, by, bz));
            cube.add("size", jsonVec3(sx, sy, sz));

            // Per-face UV mapping
            if (elem.has("faces") && elem.get("faces").isJsonObject()) {
                JsonObject javaFaces = elem.getAsJsonObject("faces");
                JsonObject bedrockUv = new JsonObject();
                for (String faceName : javaFaces.keySet()) {
                    JsonObject jFace = javaFaces.getAsJsonObject(faceName);
                    String resolvedTex = jFace.has("texture") ? resolveTextureRef(model.textures, jFace.get("texture").getAsString()) : null;
                    AtlasRegion region = resolvedTex != null ? regions.get(resolvedTex) : null;
                    if (region == null) {
                        region = regions.values().iterator().next();
                    }

                    double u1 = 0, v1 = 0, u2 = 16, v2 = 16;
                    if (jFace.has("uv") && jFace.get("uv").isJsonArray()) {
                        JsonArray uvArr = jFace.getAsJsonArray("uv");
                        if (uvArr.size() >= 4) {
                            u1 = uvArr.get(0).getAsDouble();
                            v1 = uvArr.get(1).getAsDouble();
                            u2 = uvArr.get(2).getAsDouble();
                            v2 = uvArr.get(3).getAsDouble();
                        }
                    }

                    double pxU1 = region.x + (u1 / 16.0) * region.w;
                    double pxV1 = region.y + (v1 / 16.0) * region.h;
                    double pxU2 = region.x + (u2 / 16.0) * region.w;
                    double pxV2 = region.y + (v2 / 16.0) * region.h;

                    String bFaceName = mapFaceName(faceName);
                    JsonObject bFace = new JsonObject();
                    if ("up".equals(bFaceName) || "down".equals(bFaceName)) {
                        bFace.add("uv", jsonVec2(pxU2, pxV2));
                        bFace.add("uv_size", jsonVec2(pxU1 - pxU2, pxV1 - pxV2));
                    } else {
                        bFace.add("uv", jsonVec2(pxU1, pxV1));
                        bFace.add("uv_size", jsonVec2(pxU2 - pxU1, pxV2 - pxV1));
                    }
                    bedrockUv.add(bFaceName, bFace);
                }
                cube.add("uv", bedrockUv);
            }

            // Handle per-element rotation via child bone
            if (elem.has("rotation") && elem.get("rotation").isJsonObject()) {
                JsonObject rot = elem.getAsJsonObject("rotation");
                double angle = rot.has("angle") ? rot.get("angle").getAsDouble() : 0.0;
                if (Math.abs(angle) > 0.001 && rot.has("origin") && rot.has("axis")) {
                    JsonArray rOrig = rot.getAsJsonArray("origin");
                    double ox = 8.0 - rOrig.get(0).getAsDouble();
                    double oy = rOrig.get(1).getAsDouble();
                    double oz = rOrig.get(2).getAsDouble() - 8.0;
                    String axis = rot.get("axis").getAsString();

                    double rx = 0, ry = 0, rz = 0;
                    switch (axis) {
                        case "x" -> rx = -angle;
                        case "y" -> ry = -angle;
                        case "z" -> rz = angle;
                    }

                    JsonObject rotBone = new JsonObject();
                    rotBone.addProperty("name", "rot_" + (rotBoneIndex++));
                    rotBone.addProperty("parent", "alexpack_root");
                    rotBone.add("pivot", jsonVec3(ox, oy, oz));
                    rotBone.add("rotation", jsonVec3(rx, ry, rz));
                    JsonArray rotCubes = new JsonArray();
                    rotCubes.add(cube);
                    rotBone.add("cubes", rotCubes);
                    bones.add(rotBone);
                    continue;
                }
            }

            rootCubes.add(cube);
        }

        if (!rootCubes.isEmpty()) {
            rootBone.add("cubes", rootCubes);
        }
        // Root bone must be first in bones array
        JsonArray orderedBones = new JsonArray();
        orderedBones.add(rootBone);
        for (JsonElement b : bones) {
            orderedBones.add(b);
        }

        geoEntry.add("bones", orderedBones);
        geoArr.add(geoEntry);
        geoRoot.add("minecraft:geometry", geoArr);

        File geoFile = new File(bedrockDir, "models/entity/alexpack/" + safeId + ".geo.json");
        geoFile.getParentFile().mkdirs();
        Files.writeString(geoFile.toPath(), GSON.toJson(geoRoot), StandardCharsets.UTF_8);

        // 3. Build attachable & animation
        writeAttachableAndAnimation(bedrockDir, safeId, bedrockId, model.display);

        // 4. Generate 2D isometric preview icon for Bedrock inventory slot
        BufferedImage iconImg = renderIsometricIcon(model, loadedTextures);
        File iconFile = new File(bedrockDir, "textures/alexpack/icons/" + safeId + ".png");
        iconFile.getParentFile().mkdirs();
        ImageIO.write(iconImg, "PNG", iconFile);
        itemTextureAtlas.put(iconKey, "textures/alexpack/icons/" + safeId);

        return true;
    }

    private String mapFaceName(String javaFace) {
        return switch (javaFace) {
            case "east" -> "west";
            case "west" -> "east";
            default -> javaFace;
        };
    }

    private void writeAttachableAndAnimation(File bedrockDir, String safeId, String bedrockId, JsonObject display) throws IOException {
        // Attachable
        JsonObject root = new JsonObject();
        root.addProperty("format_version", "1.10.0");

        JsonObject attachable = new JsonObject();
        JsonObject desc = new JsonObject();
        desc.addProperty("identifier", bedrockId);

        JsonObject materials = new JsonObject();
        materials.addProperty("default", "entity_alphatest");
        materials.addProperty("enchanted", "entity_alphatest_glint");
        desc.add("materials", materials);

        JsonObject textures = new JsonObject();
        textures.addProperty("default", "textures/alexpack/models/" + safeId);
        textures.addProperty("enchanted", "textures/misc/enchanted_item_glint");
        desc.add("textures", textures);

        JsonObject geometry = new JsonObject();
        geometry.addProperty("default", "geometry.alexpack." + safeId);
        desc.add("geometry", geometry);

        JsonObject animations = new JsonObject();
        animations.addProperty("thirdperson_main_hand", "animation.alexpack." + safeId + ".thirdperson");
        animations.addProperty("firstperson_main_hand", "animation.alexpack." + safeId + ".firstperson");
        desc.add("animations", animations);

        JsonObject scripts = new JsonObject();
        JsonArray animate = new JsonArray();
        JsonObject tpCond = new JsonObject();
        tpCond.addProperty("thirdperson_main_hand", "!c.is_first_person");
        animate.add(tpCond);
        JsonObject fpCond = new JsonObject();
        fpCond.addProperty("firstperson_main_hand", "c.is_first_person");
        animate.add(fpCond);
        scripts.add("animate", animate);
        desc.add("scripts", scripts);

        JsonArray rcs = new JsonArray();
        rcs.add("controller.render.item_default");
        desc.add("render_controllers", rcs);

        attachable.add("description", desc);
        root.add("minecraft:attachable", attachable);

        File attachFile = new File(bedrockDir, "attachables/alexpack/" + safeId + ".json");
        attachFile.getParentFile().mkdirs();
        Files.writeString(attachFile.toPath(), GSON.toJson(root), StandardCharsets.UTF_8);

        // Animation
        JsonObject animRoot = new JsonObject();
        animRoot.addProperty("format_version", "1.8.0");
        JsonObject anims = new JsonObject();

        anims.add("animation.alexpack." + safeId + ".thirdperson", buildDisplayAnimation(display, "thirdperson_righthand"));
        anims.add("animation.alexpack." + safeId + ".firstperson", buildDisplayAnimation(display, "firstperson_righthand"));
        animRoot.add("animations", anims);

        File animFile = new File(bedrockDir, "animations/alexpack/" + safeId + ".animation.json");
        animFile.getParentFile().mkdirs();
        Files.writeString(animFile.toPath(), GSON.toJson(animRoot), StandardCharsets.UTF_8);
    }

    private JsonObject buildDisplayAnimation(JsonObject display, String key) {
        JsonObject anim = new JsonObject();
        anim.addProperty("loop", true);

        double[] rot = {0, 0, 0};
        double[] pos = {0, 0, 0};
        double[] scale = {1, 1, 1};

        if (display != null && display.has(key) && display.get(key).isJsonObject()) {
            JsonObject d = display.getAsJsonObject(key);
            if (d.has("rotation") && d.get("rotation").isJsonArray()) {
                JsonArray a = d.getAsJsonArray("rotation");
                rot = new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
            }
            if (d.has("translation") && d.get("translation").isJsonArray()) {
                JsonArray a = d.getAsJsonArray("translation");
                pos = new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
            }
            if (d.has("scale") && d.get("scale").isJsonArray()) {
                JsonArray a = d.getAsJsonArray("scale");
                scale = new double[]{a.get(0).getAsDouble(), a.get(1).getAsDouble(), a.get(2).getAsDouble()};
            }
        }

        JsonObject bone = new JsonObject();
        bone.add("rotation", jsonVec3(rot[0], rot[1], rot[2]));
        bone.add("position", jsonVec3(pos[0], pos[1], pos[2]));
        bone.add("scale", jsonVec3(scale[0], scale[1], scale[2]));

        JsonObject bones = new JsonObject();
        bones.add("alexpack_root", bone);
        anim.add("bones", bones);
        return anim;
    }

    /**
     * Lightweight isometric software renderer for 3D Java models -> 64x64 2D Bedrock inventory icon.
     */
    private BufferedImage renderIsometricIcon(ResolvedModel model, Map<String, BufferedImage> loadedTextures) {
        BufferedImage icon = new BufferedImage(ICON_SIZE, ICON_SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = icon.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

            // Compute bounding box of all elements
            double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
            double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;

            List<double[]> boxes = new ArrayList<>();
            List<Color> colors = new ArrayList<>();

            for (JsonElement elemEl : model.elements) {
                if (!elemEl.isJsonObject()) continue;
                JsonObject elem = elemEl.getAsJsonObject();
                if (!elem.has("from") || !elem.has("to")) continue;
                JsonArray from = elem.getAsJsonArray("from");
                JsonArray to = elem.getAsJsonArray("to");
                double x1 = from.get(0).getAsDouble(), y1 = from.get(1).getAsDouble(), z1 = from.get(2).getAsDouble();
                double x2 = to.get(0).getAsDouble(), y2 = to.get(1).getAsDouble(), z2 = to.get(2).getAsDouble();

                minX = Math.min(minX, Math.min(x1, x2));
                minY = Math.min(minY, Math.min(y1, y2));
                minZ = Math.min(minZ, Math.min(z1, z2));
                maxX = Math.max(maxX, Math.max(x1, x2));
                maxY = Math.max(maxY, Math.max(y1, y2));
                maxZ = Math.max(maxZ, Math.max(z1, z2));

                boxes.add(new double[]{Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                        Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2)});
                colors.add(sampleElementColor(elem, model.textures, loadedTextures));
            }

            if (boxes.isEmpty()) {
                return icon;
            }

            double cx = (minX + maxX) / 2.0;
            double cy = (minY + maxY) / 2.0;
            double cz = (minZ + maxZ) / 2.0;
            double span = Math.max(8.0, Math.max(maxX - minX, Math.max(maxY - minY, maxZ - minZ)));
            double scale = (ICON_SIZE * 0.42) / (span * 0.5);

            // Painter's algorithm sort (back to front)
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < boxes.size(); i++) order.add(i);
            order.sort(Comparator.comparingDouble(i -> {
                double[] b = boxes.get(i);
                return (b[0] + b[3]) * 0.5 + (b[2] + b[5]) * 0.5 + (b[1] + b[4]) * 0.25;
            }));

            double cos30 = 0.8660254;
            double sin30 = 0.5;

            for (int idx : order) {
                double[] b = boxes.get(idx);
                Color base = colors.get(idx);
                Color topCol = adjustBrightness(base, 1.15);
                Color rightCol = adjustBrightness(base, 0.90);
                Color leftCol = adjustBrightness(base, 0.72);

                double x1 = b[0] - cx, y1 = b[1] - cy, z1 = b[2] - cz;
                double x2 = b[3] - cx, y2 = b[4] - cy, z2 = b[5] - cz;

                // Project 8 corners
                int[][] p = new int[8][2];
                double[][] corners = {
                        {x1, y1, z1}, {x2, y1, z1}, {x2, y1, z2}, {x1, y1, z2},
                        {x1, y2, z1}, {x2, y2, z1}, {x2, y2, z2}, {x1, y2, z2}
                };
                for (int i = 0; i < 8; i++) {
                    double px = (corners[i][0] - corners[i][2]) * cos30 * scale + ICON_SIZE / 2.0;
                    double py = ((corners[i][0] + corners[i][2]) * sin30 - corners[i][1]) * scale + ICON_SIZE / 2.0;
                    p[i][0] = (int) Math.round(px);
                    p[i][1] = (int) Math.round(py);
                }

                // Left visible face (z = z2: corners 3, 2, 6, 7)
                g.setColor(leftCol);
                g.fillPolygon(new int[]{p[3][0], p[2][0], p[6][0], p[7][0]},
                        new int[]{p[3][1], p[2][1], p[6][1], p[7][1]}, 4);

                // Right visible face (x = x2: corners 1, 2, 6, 5)
                g.setColor(rightCol);
                g.fillPolygon(new int[]{p[1][0], p[2][0], p[6][0], p[5][0]},
                        new int[]{p[1][1], p[2][1], p[6][1], p[5][1]}, 4);

                // Top visible face (y = y2: corners 4, 5, 6, 7)
                g.setColor(topCol);
                g.fillPolygon(new int[]{p[4][0], p[5][0], p[6][0], p[7][0]},
                        new int[]{p[4][1], p[5][1], p[6][1], p[7][1]}, 4);
            }
        } finally {
            g.dispose();
        }
        return icon;
    }

    private Color sampleElementColor(JsonObject elem, Map<String, String> textures, Map<String, BufferedImage> loadedTextures) {
        if (elem.has("faces") && elem.get("faces").isJsonObject()) {
            JsonObject faces = elem.getAsJsonObject("faces");
            for (String faceKey : new String[]{"up", "north", "south", "east", "west", "down"}) {
                if (!faces.has(faceKey) || !faces.get(faceKey).isJsonObject()) continue;
                JsonObject face = faces.getAsJsonObject(faceKey);
                String texRef = face.has("texture") ? resolveTextureRef(textures, face.get("texture").getAsString()) : null;
                BufferedImage img = texRef != null ? loadedTextures.get(texRef) : null;
                if (img == null && !loadedTextures.isEmpty()) {
                    img = loadedTextures.values().iterator().next();
                }
                if (img != null) {
                    int sx = 0, sy = 0, sw = img.getWidth(), sh = img.getHeight();
                    if (face.has("uv") && face.get("uv").isJsonArray()) {
                        JsonArray uv = face.getAsJsonArray("uv");
                        if (uv.size() >= 4) {
                            double u1 = Math.min(uv.get(0).getAsDouble(), uv.get(2).getAsDouble());
                            double v1 = Math.min(uv.get(1).getAsDouble(), uv.get(3).getAsDouble());
                            double u2 = Math.max(uv.get(0).getAsDouble(), uv.get(2).getAsDouble());
                            double v2 = Math.max(uv.get(1).getAsDouble(), uv.get(3).getAsDouble());
                            sx = Math.max(0, Math.min(img.getWidth() - 1, (int) ((u1 / 16.0) * img.getWidth())));
                            sy = Math.max(0, Math.min(img.getHeight() - 1, (int) ((v1 / 16.0) * img.getHeight())));
                            sw = Math.max(1, Math.min(img.getWidth() - sx, (int) Math.ceil(((u2 - u1) / 16.0) * img.getWidth())));
                            sh = Math.max(1, Math.min(img.getHeight() - sy, (int) Math.ceil(((v2 - v1) / 16.0) * img.getHeight())));
                        }
                    }
                    long rSum = 0, gSum = 0, bSum = 0, count = 0;
                    for (int y = sy; y < sy + sh; y++) {
                        for (int x = sx; x < sx + sw; x++) {
                            int argb = img.getRGB(x, y);
                            int alpha = (argb >>> 24) & 0xFF;
                            if (alpha < 32) continue;
                            rSum += (argb >> 16) & 0xFF;
                            gSum += (argb >> 8) & 0xFF;
                            bSum += argb & 0xFF;
                            count++;
                        }
                    }
                    if (count > 0) {
                        return new Color((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
                    }
                }
            }
        }
        return new Color(180, 180, 180);
    }

    private Color adjustBrightness(Color c, double factor) {
        int r = Math.max(0, Math.min(255, (int) Math.round(c.getRed() * factor)));
        int g = Math.max(0, Math.min(255, (int) Math.round(c.getGreen() * factor)));
        int b = Math.max(0, Math.min(255, (int) Math.round(c.getBlue() * factor)));
        return new Color(r, g, b, c.getAlpha());
    }

    private void build2DItemAssets(File javaDir, File bedrockDir, String safeId, String iconKey,
                                   ResolvedModel model, Map<String, String> itemTextureAtlas) throws IOException {
        String texRef = resolveTextureRef(model.textures, "#layer0");
        if (texRef == null && !model.textures.isEmpty()) {
            texRef = resolveTextureRef(model.textures, model.textures.values().iterator().next());
        }

        File dest = new File(bedrockDir, "textures/alexpack/items/" + safeId + ".png");
        dest.getParentFile().mkdirs();

        File src = texRef != null ? resolveTextureFile(javaDir, texRef) : null;
        if (src != null && src.exists()) {
            Files.copy(src.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } else {
            // Transparent 16x16 fallback (e.g. for minecraft:item/invisible)
            BufferedImage transparent = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            ImageIO.write(transparent, "PNG", dest);
        }

        itemTextureAtlas.put(iconKey, "textures/alexpack/items/" + safeId);
    }

    // =========================================================================
    // 3. TEXTURE ATLAS DEFINITIONS, LANG, SOUNDS, GEYSER MAPPINGS, MANIFEST
    // =========================================================================

    private void writeTextureDefinitions(File bedrockDir,
                                         Map<String, String> itemTextureAtlas,
                                         Map<String, String> terrainTextureAtlas) throws IOException {
        File texturesDir = new File(bedrockDir, "textures");
        texturesDir.mkdirs();

        if (!itemTextureAtlas.isEmpty()) {
            JsonObject root = new JsonObject();
            root.addProperty("resource_pack_name", "alexpack_bedrock");
            root.addProperty("texture_name", "atlas.items");
            JsonObject data = new JsonObject();
            for (Map.Entry<String, String> entry : itemTextureAtlas.entrySet()) {
                JsonObject obj = new JsonObject();
                obj.addProperty("textures", entry.getValue());
                data.add(entry.getKey(), obj);
            }
            root.add("texture_data", data);
            Files.writeString(new File(texturesDir, "item_texture.json").toPath(), GSON.toJson(root), StandardCharsets.UTF_8);
        }

        if (!terrainTextureAtlas.isEmpty()) {
            JsonObject root = new JsonObject();
            root.addProperty("resource_pack_name", "alexpack_bedrock");
            root.addProperty("texture_name", "atlas.terrain");
            root.addProperty("padding", 8);
            root.addProperty("num_mip_levels", 4);
            JsonObject data = new JsonObject();
            for (Map.Entry<String, String> entry : terrainTextureAtlas.entrySet()) {
                JsonObject obj = new JsonObject();
                obj.addProperty("textures", entry.getValue());
                data.add(entry.getKey(), obj);
            }
            root.add("texture_data", data);
            Files.writeString(new File(texturesDir, "terrain_texture.json").toPath(), GSON.toJson(root), StandardCharsets.UTF_8);
        }
    }

    private void convertLangFiles(File javaDir, File bedrockDir, ConversionResult result, Consumer<String> warnLog) throws IOException {
        File javaLangDir = new File(javaDir, "assets/minecraft/lang");
        if (!javaLangDir.exists() || !javaLangDir.isDirectory()) {
            return;
        }
        File[] langFiles = javaLangDir.listFiles((d, name) -> name.endsWith(".json"));
        if (langFiles == null || langFiles.length == 0) {
            return;
        }

        File bedrockTextsDir = new File(bedrockDir, "texts");
        bedrockTextsDir.mkdirs();
        List<String> locales = new ArrayList<>();

        for (File f : langFiles) {
            try {
                String nameWithoutExt = stripExtension(f.getName());
                String bedrockLocale = mapJavaLocaleToBedrock(nameWithoutExt);
                JsonElement parsed = parseJsonLenient(Files.readString(f.toPath(), StandardCharsets.UTF_8));
                if (parsed == null || !parsed.isJsonObject()) continue;
                JsonObject json = parsed.getAsJsonObject();

                File destLangFile = new File(bedrockTextsDir, bedrockLocale + ".lang");
                try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(destLangFile), StandardCharsets.UTF_8))) {
                    for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
                        if (!entry.getValue().isJsonPrimitive()) continue;
                        String val = entry.getValue().getAsString().replace("\r", "").replace("\n", "\\n");
                        writer.write(entry.getKey() + "=" + val);
                        writer.newLine();
                    }
                }
                locales.add(bedrockLocale);
                result.langFilesConverted++;
            } catch (Exception e) {
                if (warnLog != null) {
                    warnLog.accept("Error converting language file " + f.getName() + ": " + e.getMessage());
                }
            }
        }

        if (!locales.isEmpty()) {
            JsonArray arr = new JsonArray();
            for (String loc : locales) {
                arr.add(loc);
            }
            Files.writeString(new File(bedrockTextsDir, "languages.json").toPath(), GSON.toJson(arr), StandardCharsets.UTF_8);
        }
    }

    private void convertSounds(File javaDir, File bedrockDir, ConversionResult result, Consumer<String> warnLog) throws IOException {
        File assetsDir = new File(javaDir, "assets");
        if (!assetsDir.exists() || !assetsDir.isDirectory()) {
            return;
        }

        File[] nsDirs = assetsDir.listFiles(File::isDirectory);
        if (nsDirs == null) return;

        File bedrockSoundsDir = new File(bedrockDir, "sounds");
        JsonObject soundDefinitions = new JsonObject();

        for (File nsDir : nsDirs) {
            String ns = nsDir.getName();
            File nsSoundsDir = new File(nsDir, "sounds");
            File nsSoundsJson = new File(nsDir, "sounds.json");

            if (nsSoundsDir.exists() && nsSoundsDir.isDirectory()) {
                File destSubDir = "minecraft".equals(ns) ? bedrockSoundsDir : new File(bedrockSoundsDir, ns);
                copyDirectoryContents(nsSoundsDir, destSubDir);
            }

            if (nsSoundsJson.exists() && nsSoundsJson.isFile()) {
                try {
                    JsonElement parsed = parseJsonLenient(Files.readString(nsSoundsJson.toPath(), StandardCharsets.UTF_8));
                    if (parsed == null || !parsed.isJsonObject()) continue;
                    JsonObject javaJson = parsed.getAsJsonObject();

                    for (Map.Entry<String, JsonElement> entry : javaJson.entrySet()) {
                        if (!entry.getValue().isJsonObject()) continue;
                        String eventKey = "minecraft".equals(ns) ? entry.getKey() : (ns + "." + entry.getKey());
                        JsonObject javaDef = entry.getValue().getAsJsonObject();
                        JsonObject bedrockDef = new JsonObject();
                        bedrockDef.addProperty("category", "neutral");

                        if (javaDef.has("sounds") && javaDef.get("sounds").isJsonArray()) {
                            JsonArray bedrockSoundsArr = new JsonArray();
                            for (JsonElement soundEl : javaDef.getAsJsonArray("sounds")) {
                                if (soundEl.isJsonPrimitive()) {
                                    bedrockSoundsArr.add("sounds/" + mapSoundPath(soundEl.getAsString(), ns));
                                } else if (soundEl.isJsonObject() && soundEl.getAsJsonObject().has("name")) {
                                    JsonObject mappedObj = soundEl.getAsJsonObject().deepCopy();
                                    mappedObj.addProperty("name", "sounds/" + mapSoundPath(mappedObj.get("name").getAsString(), ns));
                                    bedrockSoundsArr.add(mappedObj);
                                }
                            }
                            bedrockDef.add("sounds", bedrockSoundsArr);
                        }
                        soundDefinitions.add(eventKey, bedrockDef);
                        result.soundsConverted++;
                    }
                } catch (Exception e) {
                    if (warnLog != null) {
                        warnLog.accept("Error converting sounds.json (" + ns + "): " + e.getMessage());
                    }
                }
            }
        }

        if (soundDefinitions.size() > 0) {
            bedrockSoundsDir.mkdirs();
            JsonObject root = new JsonObject();
            root.addProperty("format_version", "1.14.0");
            root.add("sound_definitions", soundDefinitions);
            Files.writeString(new File(bedrockSoundsDir, "sound_definitions.json").toPath(), GSON.toJson(root), StandardCharsets.UTF_8);
        }
    }

    private void writeGeyserMappingsJson(File outFile, List<CustomItemEntry> items) throws IOException {
        outFile.getParentFile().mkdirs();
        JsonObject root = new JsonObject();
        root.addProperty("format_version", 2);

        JsonObject itemsObj = new JsonObject();
        Map<String, JsonArray> byBaseItem = new LinkedHashMap<>();

        for (CustomItemEntry entry : items) {
            String base = entry.javaBaseItem != null ? entry.javaBaseItem : "minecraft:paper";
            JsonArray arr = byBaseItem.computeIfAbsent(base, k -> new JsonArray());

            JsonObject itemDef = new JsonObject();
            itemDef.addProperty("name", entry.iconName);
            itemDef.addProperty("icon", entry.iconName);
            itemDef.addProperty("allow_offhand", true);
            if (entry.customModelData != null) {
                itemDef.addProperty("custom_model_data", entry.customModelData);
            }
            if (entry.itemModelKey != null) {
                itemDef.addProperty("model", entry.itemModelKey);
            }
            arr.add(itemDef);
        }

        for (Map.Entry<String, JsonArray> e : byBaseItem.entrySet()) {
            itemsObj.add(e.getKey(), e.getValue());
        }
        root.add("items", itemsObj);
        Files.writeString(outFile.toPath(), GSON.toJson(root), StandardCharsets.UTF_8);
    }

    public static void writeManifest(File bedrockDir, ConversionResult result) throws IOException {
        int buildNumber = computeDeterministicBuildNumber(bedrockDir);
        UUID headerUuid = UUID.nameUUIDFromBytes("AlexPack-Bedrock-Header-v2".getBytes(StandardCharsets.UTF_8));
        UUID moduleUuid = UUID.nameUUIDFromBytes("AlexPack-Bedrock-Module-v2".getBytes(StandardCharsets.UTF_8));

        JsonObject manifest = new JsonObject();
        manifest.addProperty("format_version", 2);

        JsonArray version = new JsonArray();
        version.add(1);
        version.add(0);
        version.add(buildNumber);

        JsonArray minEngine = new JsonArray();
        minEngine.add(1);
        minEngine.add(20);
        minEngine.add(0);

        JsonObject header = new JsonObject();
        header.addProperty("name", "AlexPack Bedrock");
        header.addProperty("description", "Auto-converted & stabilized Bedrock Pack by AlexPack");
        header.addProperty("uuid", headerUuid.toString());
        header.add("version", version);
        header.add("min_engine_version", minEngine);
        manifest.add("header", header);

        JsonArray modules = new JsonArray();
        JsonObject module = new JsonObject();
        module.addProperty("description", "AlexPack Bedrock Resources");
        module.addProperty("type", "resources");
        module.addProperty("uuid", moduleUuid.toString());
        module.add("version", version);
        modules.add(module);
        manifest.add("modules", modules);

        Files.writeString(new File(bedrockDir, "manifest.json").toPath(), GSON.toJson(manifest), StandardCharsets.UTF_8);
    }

    public static int computeDeterministicBuildNumber(File dir) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            List<File> files = new ArrayList<>();
            scanDirectoryStatic(dir, files);
            files.sort(Comparator.comparing(f -> dir.toPath().relativize(f.toPath()).toString().replace('\\', '/')));
            for (File f : files) {
                if (f.getName().equals("manifest.json")) continue;
                String rel = dir.toPath().relativize(f.toPath()).toString().replace('\\', '/');
                md.update(rel.getBytes(StandardCharsets.UTF_8));
                md.update(Long.toString(f.length()).getBytes(StandardCharsets.UTF_8));
            }
            byte[] hash = md.digest();
            int val = ((hash[0] & 0x7F) << 16) | ((hash[1] & 0xFF) << 8) | (hash[2] & 0xFF);
            return Math.max(1, val % 999999);
        } catch (Exception e) {
            return (int) (System.currentTimeMillis() / 1000L % 999999L) + 1;
        }
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private File resolveTextureFile(File javaDir, String ref) {
        String ns = "minecraft";
        String path = ref;
        int colon = ref.indexOf(':');
        if (colon >= 0) {
            ns = ref.substring(0, colon);
            path = ref.substring(colon + 1);
        }
        if (!path.endsWith(".png")) {
            path = path + ".png";
        }
        return new File(javaDir, "assets/" + ns + "/textures/" + path);
    }

    private File resolveModelFile(File javaDir, String ref) {
        String ns = "minecraft";
        String path = ref;
        int colon = ref.indexOf(':');
        if (colon >= 0) {
            ns = ref.substring(0, colon);
            path = ref.substring(colon + 1);
        }
        if (!path.endsWith(".json")) {
            path = path + ".json";
        }
        return new File(javaDir, "assets/" + ns + "/models/" + path);
    }

    private String mapSoundPath(String path, String defaultNs) {
        String ns = defaultNs;
        int colon = path.indexOf(':');
        if (colon >= 0) {
            ns = path.substring(0, colon);
            path = path.substring(colon + 1);
        }
        if (path.endsWith(".ogg")) {
            path = path.substring(0, path.length() - 4);
        }
        return "minecraft".equals(ns) ? path : (ns + "/" + path);
    }

    private String mapJavaLocaleToBedrock(String javaLocale) {
        if (javaLocale.contains("_")) {
            String[] parts = javaLocale.split("_", 2);
            return parts[0].toLowerCase(Locale.ROOT) + "_" + parts[1].toUpperCase(Locale.ROOT);
        }
        return javaLocale.toLowerCase(Locale.ROOT);
    }

    private String sanitizeIdentifier(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        if (lower.isEmpty() || Character.isDigit(lower.charAt(0))) {
            lower = "item_" + lower;
        }
        return lower;
    }

    private String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private JsonArray jsonVec2(double x, double y) {
        JsonArray arr = new JsonArray();
        arr.add(round2(x));
        arr.add(round2(y));
        return arr;
    }

    private JsonArray jsonVec3(double x, double y, double z) {
        JsonArray arr = new JsonArray();
        arr.add(round2(x));
        arr.add(round2(y));
        arr.add(round2(z));
        return arr;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private JsonElement parseJsonLenient(String json) {
        JsonReader reader = new JsonReader(new StringReader(json));
        reader.setLenient(true);
        return JsonParser.parseReader(reader);
    }

    private void copyDirectoryContents(File sourceDir, File destDir) throws IOException {
        List<File> files = new ArrayList<>();
        scanDirectory(sourceDir, files);
        for (File f : files) {
            String rel = sourceDir.toPath().relativize(f.toPath()).toString().replace('\\', '/');
            File dest = new File(destDir, rel);
            dest.getParentFile().mkdirs();
            Files.copy(f.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private void scanDirectory(File dir, List<File> out) {
        scanDirectoryStatic(dir, out);
    }

    private static void scanDirectoryStatic(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) {
                scanDirectoryStatic(f, out);
            } else {
                out.add(f);
            }
        }
    }
}
