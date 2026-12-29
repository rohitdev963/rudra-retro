package com.rudra.retro;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounds, imports and format checks for codes accepted by bundled libretro cores. */
final class RetroCheatPolicy {
    static final int MAX_CHEATS_PER_GAME = 64;
    static final int MAX_CODE_LENGTH = 2048;
    static final int MAX_CHT_BYTES = 1024 * 1024;
    private static final Pattern GAME_GENIE = Pattern.compile("(?i)[APZLGITYEOXUKSVN]{6}([APZLGITYEOXUKSVN]{2})?");
    private static final Pattern NES_RAW = Pattern.compile("(?i)([0-9a-f]{4}:[0-9a-f]{2}|[0-9a-f]{4}\\?[0-9a-f]{2}:[0-9a-f]{2}|[0-9a-f]{8})");
    // PCSX ReARMed accepts 32-bit codes >= 0x10000000, but only these type bytes are applied by ApplyCheats.
    private static final Pattern PS1_PAIR = Pattern.compile("(?i)[1-9a-f][0-9a-f]{7}\\s+[0-9a-f]{4}(?:\\s+[1-9a-f][0-9a-f]{7}\\s+[0-9a-f]{4})*");
    private static final Pattern CHT_KEY = Pattern.compile("(?i)^cheat([0-9]{1,4})_(code|desc|enable|address|value)$");
    private static final Pattern PS1_SEP = Pattern.compile("[+,;._]+");
    private static final Pattern WS_RUN = Pattern.compile("\\s+");
    private static final Pattern NES_SEP = Pattern.compile("[,;._]");
    private static final Pattern NES_SPLIT = Pattern.compile("[+,;._]");
    private static final Pattern HEX_PREFIX = Pattern.compile("(?i)^0x");
    private static final Pattern HEX_1_4 = Pattern.compile("[0-9a-fA-F]{1,4}");
    private static final Pattern HEX_1_2 = Pattern.compile("[0-9a-fA-F]{1,2}");
    private static final Pattern HEX_1_8 = Pattern.compile("[0-9a-fA-F]{1,8}");
    private static final Pattern GENERIC_HAS_HEX = Pattern.compile(".*[0-9A-Fa-f]{2,}.*");
    private static final Pattern GENERIC_BAD_CHARS = Pattern.compile("[^0-9A-Za-z:+\\-? ._/,]");
    private static final Pattern REGION_EXTRACT = Pattern.compile("(?i)\\((usa|europe|japan|world|asia|uk|france|germany|spain|italy|australia|korea)\\b[^)]*\\)");
    private static final Pattern PAREN_TAG = Pattern.compile("\\([^)]*\\)");
    private static final Pattern BRACKET_TAG = Pattern.compile("\\[[^\\]]*\\]");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern LEADING_ARTICLE = Pattern.compile("^(the|a|an)\\s+");
    private static final Pattern TRAILING_ARTICLE = Pattern.compile(",\\s*(the|a|an)$");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Pattern SEQUEL_TOKEN = Pattern.compile("[0-9]+|ii|iii|iv|v|vi|vii|viii|ix|x|xi|xii|dx|ex|zero|alpha|turbo");

    static final class ImportedCheat {
        final String code, description;
        final boolean enabled;
        ImportedCheat(String code, String description, boolean enabled) {
            this.code = code;
            this.description = description;
            this.enabled = enabled;
        }
    }

    static final class ChtImport {
        final List<ImportedCheat> cheats = new ArrayList<>();
        int invalidCount;
    }

    private static final class ChtRow {
        String code, description, enabled, address, value;
    }

    static String normalize(String platform, String code) {
        if (code == null) return "";
        String value = unquote(code.replace("\uFEFF", "").replace('\u201C', '"').replace('\u201D', '"').trim());
        if ("PlayStation".equals(platform)) {
            // RetroArch CHT files commonly join several address/value pairs with '+'.
            value = PS1_SEP.matcher(value).replaceAll(" ").toUpperCase(Locale.ROOT).trim();
            return WS_RUN.matcher(value).replaceAll(" ");
        }
        if ("NES".equals(platform)) {
            return NES_SEP.matcher(WS_RUN.matcher(value.toUpperCase(Locale.ROOT)).replaceAll("")).replaceAll("+");
        }
        if ("GB".equals(platform) || "GBC".equals(platform)) {
            return WS_RUN.matcher(value.toUpperCase(Locale.ROOT)).replaceAll("");
        }
        return WS_RUN.matcher(value.replace('+', ' ')).replaceAll(" ").trim();
    }

    static boolean isValid(String platform, String code) {
        if (code == null) return false;
        String value = normalize(platform, code);
        if (value.isEmpty() || value.length() > MAX_CODE_LENGTH) return false;
        if ("NES".equals(platform)) {
            String[] parts = NES_SPLIT.split(value, -1);
            if (parts.length == 0) return false;
            for (String part : parts) {
                if (part.isEmpty() || !(GAME_GENIE.matcher(part).matches() || NES_RAW.matcher(part).matches())) return false;
            }
            return true;
        }
        if("PlayStation".equals(platform)){
            if(!PS1_PAIR.matcher(value).matches())return false;
            String[] pairs=WS_RUN.split(value);
            for(int i=0;i<pairs.length;i+=2)if(!supportedPs1Type(pairs[i].substring(0,2)))return false;
            return true;
        }
        if (RetroEmulators.coreLibrary(platform) == null || value.contains("\n") || value.contains("\r")) return false;
        if (value.toUpperCase(Locale.ROOT).startsWith("ADDR:")) return false;
        return GENERIC_HAS_HEX.matcher(value).matches() && !GENERIC_BAD_CHARS.matcher(value).find();
    }

    private static boolean supportedPs1Type(String type){
        switch(type.toUpperCase(Locale.ROOT)){
            case "10":case "11":case "1F":case "20":case "21":case "30":case "50":case "80":
            case "C2":case "D0":case "D1":case "D2":case "D3":case "D4":case "E0":case "E1":case "E2":case "E3":return true;
            default:return false;
        }
    }

    /** Parses standard RetroArch .cht key/value files and retains only this core's supported codes. */
    static ChtImport parseCht(String platform, String contents) throws IOException {
        if (RetroEmulators.coreLibrary(platform) == null) throw new IOException("Unknown game system");
        if (contents == null || contents.length() > MAX_CHT_BYTES) throw new IOException("Cheat file is too large");
        if (contents.startsWith("\uFEFF")) contents = contents.substring(1);
        Properties properties = new Properties();
        try { properties.load(new StringReader(contents)); }
        catch (IllegalArgumentException malformed) { throw new IOException("The .cht file has invalid text encoding", malformed); }

        TreeMap<Integer, ChtRow> rows = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            Matcher match = CHT_KEY.matcher(key);
            if (!match.matches()) continue;
            int index;
            try { index = Integer.parseInt(match.group(1)); }
            catch (NumberFormatException ignored) { continue; }
            if (index >= 2048) continue;
            ChtRow row = rows.get(index);
            if (row == null) { row = new ChtRow(); rows.put(index, row); }
            String value = properties.getProperty(key, "").trim();
            switch (match.group(2).toLowerCase(Locale.ROOT)) {
                case "code": row.code = value; break;
                case "desc": row.description = value; break;
                case "enable": row.enabled = value; break;
                case "address": row.address = value; break;
                case "value": row.value = value; break;
            }
        }
        if (rows.isEmpty()) throw new IOException("No RetroArch cheat entries were found in this .cht file");

        ChtImport parsed = new ChtImport();
        for (Map.Entry<Integer, ChtRow> entry : rows.entrySet()) {
            ChtRow row = entry.getValue();
            String rawCode = row.code == null ? "" : unquote(row.code.trim()).trim();
            if (rawCode.isEmpty() && row.address != null && !unquote(row.address.trim()).trim().isEmpty()) {
                String addr = HEX_PREFIX.matcher(unquote(row.address.trim()).trim()).replaceFirst("");
                String val = row.value == null ? "" : HEX_PREFIX.matcher(unquote(row.value.trim()).trim()).replaceFirst("");
                if ("NES".equals(platform) && HEX_1_4.matcher(addr).matches() && HEX_1_2.matcher(val).matches()) {
                    rawCode = String.format(Locale.US, "%04X:%02X", Integer.parseInt(addr, 16), Integer.parseInt(val, 16));
                } else if ("PlayStation".equals(platform) && HEX_1_8.matcher(addr).matches() && HEX_1_4.matcher(val).matches()) {
                    rawCode = String.format(Locale.US, "%08X %04X", Long.parseLong(addr, 16), Integer.parseInt(val, 16));
                } else if (!"NES".equals(platform) && !"PlayStation".equals(platform)
                        && HEX_1_8.matcher(addr).matches() && HEX_1_4.matcher(val).matches()) {
                    int addrLen = addr.length() <= 4 ? 4 : (addr.length() <= 6 ? 6 : 8);
                    int valLen = val.length() <= 2 ? 2 : 4;
                    String addrFmt = "%0" + addrLen + "X";
                    String valFmt = "%0" + valLen + "X";
                    rawCode = String.format(Locale.US, addrFmt + ":" + valFmt, Long.parseLong(addr, 16), Integer.parseInt(val, 16));
                }
            }
            String code = normalize(platform, rawCode);
            if (!isValid(platform, code)) { parsed.invalidCount++; continue; }
            String description = unquote(row.description == null ? "" : row.description.trim()).trim();
            if (description.length() > 100) description = description.substring(0, 100);
            if (description.isEmpty()) description = "Cheat " + (entry.getKey() + 1);
            String enText = unquote(row.enabled == null ? "false" : row.enabled.trim()).trim();
            boolean enabled = "true".equalsIgnoreCase(enText) || "1".equals(enText);
            parsed.cheats.add(new ImportedCheat(code, description, enabled));
        }
        return parsed;
    }

    private static String unquote(String value) {
        if (value != null && value.length() >= 2 && value.charAt(0) == '"' && value.charAt(value.length() - 1) == '"')
            return value.substring(1, value.length() - 1);
        return value == null ? "" : value;
    }

    static String onlineCheatSystem(String platform) {
        if (!RetroEmulators.supportsCheats(platform)) return null;
        // libretro-database/cht does not currently provide folders for GameCube, Wii, or PS2.
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return null;
        return RetroArtworkPolicy.onlineSystem(platform);
    }

    static String[] onlineSuffixes(String platform) {
        if ("PlayStation".equals(platform))
            return new String[]{".cht", " (GameShark).cht", " (Game Buster).cht", " (Action Replay).cht", " (CodeBreaker).cht"};
        if ("NES".equals(platform))
            return new String[]{".cht", " (Game Genie).cht", " (Pro Action Replay).cht"};
        return new String[]{".cht", " (Action Replay).cht", " (Pro Action Replay).cht", " (Game Genie).cht", " (GameShark).cht", " (CodeBreaker).cht"};
    }

    /** Picks the closest matching .cht filename from a Libretro catalog list without guessing wrong sequels. */
    static String bestCatalogMatch(List<String> catalogFiles, String gameTitle, String gameFilename, String platform) {
        return bestAssetMatch(catalogFiles, gameTitle, gameFilename, platform, ".cht");
    }

    static String bestAssetMatch(List<String> catalogFiles, String gameTitle, String gameFilename, String platform, String ext) {
        if (catalogFiles == null || catalogFiles.isEmpty() || ext == null || ext.isEmpty()) return null;
        String extLower = ext.toLowerCase(Locale.ROOT);
        boolean discPlatform = "PlayStation".equals(platform) || "Sega CD".equals(platform);
        String romStem = stripExtension(gameFilename);
        String romRegion = extractRegion(romStem);
        String romRegionPrefix = romRegion.isEmpty() ? "" : romRegion.substring(0, romRegion.length() - 1);
        String shortTag = regionShortTag(romRegion);
        String romClean = stripTags(romStem);
        String titleClean = stripTags(gameTitle);
        if (discPlatform) {
            romClean = RetroArtworkPolicy.withoutDiscTrack(romClean);
            titleClean = RetroArtworkPolicy.withoutDiscTrack(titleClean);
        }
        String romBase = normalizeTitleKey(romClean);
        String titleBase = normalizeTitleKey(titleClean);
        if (romBase.isEmpty() && titleBase.isEmpty()) return null;
        String[] romTokens = romBase.isEmpty() ? new String[0] : romBase.split(" ");
        String romSeqSig = sequelTokenSignature(romTokens);
        String[] titleTokens = titleBase.isEmpty() ? new String[0] : titleBase.split(" ");
        String titleSeqSig = sequelTokenSignature(titleTokens);

        String bestFile = null;
        int bestScore = 0;
        for (String file : catalogFiles) {
            if (file == null || !file.toLowerCase(Locale.ROOT).endsWith(extLower)) continue;
            String baseName = file.contains("/") ? file.substring(file.lastIndexOf('/') + 1) : file;
            String stem = baseName.substring(0, baseName.length() - ext.length());
            String catalogClean = stripTags(stem);
            if (discPlatform) catalogClean = RetroArtworkPolicy.withoutDiscTrack(catalogClean);
            String catalogBase = normalizeTitleKey(catalogClean);
            if (catalogBase.isEmpty()) continue;

            int score = 0;
            if (!romStem.isEmpty() && stem.equalsIgnoreCase(romStem)) score = 10000;
            else if (catalogBase.equals(romBase) || (!titleBase.isEmpty() && catalogBase.equals(titleBase))) score = 5000;
            else {
                String[] cTokens = catalogBase.split(" ");
                String cSeqSig = sequelTokenSignature(cTokens);
                int tokenScore = tokenMatchScore(romTokens, romSeqSig, cTokens, cSeqSig);
                if (tokenScore <= 0 && !titleBase.isEmpty() && !titleBase.equals(romBase)) {
                    tokenScore = tokenMatchScore(titleTokens, titleSeqSig, cTokens, cSeqSig);
                }
                if (tokenScore <= 0) continue;
                score = tokenScore;
            }

            String lower = stem.toLowerCase(Locale.ROOT);
            if (!romRegion.isEmpty() && (lower.contains(romRegion) || (!shortTag.isEmpty() && lower.contains(shortTag)))) score += 250;
            else if (!romRegionPrefix.isEmpty() && lower.contains(romRegionPrefix)) score += 150;
            else if (lower.contains("(usa)") || lower.contains("[us]") || lower.contains(" usa") || lower.contains("(usa ")) score += 90;
            else if (lower.contains("(world)") || lower.contains(" world")) score += 80;
            else if (lower.contains("(usa, europe)")) score += 75;
            else if (lower.contains("(europe") || lower.contains("[eu]") || lower.contains(" euro")) score += 60;
            else if (lower.contains("(japan") || lower.contains("[jp]") || lower.contains(" japan")) score += 20;
            if (lower.contains("bootleg") || lower.contains("phoenix edition")) score -= 40;

            if ("PlayStation".equals(platform)) {
                if (lower.contains("(gameshark)")) score += 40;
                else if (lower.contains("(action replay)") || lower.contains("(game buster)")) score += 30;
            } else if ("NES".equals(platform)) {
                if (!lower.contains("(game genie)") && !lower.contains("(pro action replay)")) score += 45;
                else if (lower.contains("(game genie)")) score += 35;
            }

            if (score > bestScore) {
                bestScore = score;
                bestFile = file;
            }
        }
        return bestScore >= 1000 ? bestFile : null;
    }

    private static int tokenMatchScore(String[] qTokens, String qSeqSig, String[] cTokens, String cSeqSig) {
        if (qTokens.length == 0 || cTokens.length == 0 || qTokens.length != cTokens.length) return 0;
        // Require numeric/sequel tokens anywhere (not just trailing) to match so "Street Fighter 2 CE" != "Street Fighter 3 CE".
        if (!qSeqSig.equals(cSeqSig)) return 0;
        java.util.Set<String> cSet = new java.util.HashSet<>(java.util.Arrays.asList(cTokens));
        for (String t : qTokens) if (!cSet.contains(t)) return 0;
        return 2500;
    }

    private static String sequelTokenSignature(String[] tokens) {
        StringBuilder sig = new StringBuilder();
        for (String t : tokens) {
            if (SEQUEL_TOKEN.matcher(t).matches()) {
                if (sig.length() > 0) sig.append('|');
                sig.append(t);
            }
        }
        return sig.toString();
    }

    private static String stripExtension(String name) {
        if (name == null) return "";
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        String base = slash >= 0 ? name.substring(slash + 1) : name;
        int dot = base.lastIndexOf('.');
        return dot > 0 ? base.substring(0, dot) : base;
    }

    private static String extractRegion(String stem) {
        Matcher m = REGION_EXTRACT.matcher(stem);
        return m.find() ? "(" + m.group(1).toLowerCase(Locale.ROOT) + ")" : "";
    }

    private static String regionShortTag(String romRegion) {
        switch (romRegion) {
            case "(japan)": return "[jp]";
            case "(usa)": return "[us]";
            case "(europe)": return "[eu]";
            case "(uk)": return "[uk]";
            case "(australia)": return "[au]";
            case "(korea)": return "[kr]";
            case "(france)": return "[fr]";
            case "(germany)": return "[de]";
            case "(spain)": return "[es]";
            case "(italy)": return "[it]";
            default: return "";
        }
    }

    private static String stripTags(String text) {
        if (text == null) return "";
        String cleaned = PAREN_TAG.matcher(text).replaceAll(" ");
        cleaned = BRACKET_TAG.matcher(cleaned).replaceAll(" ");
        return WS_RUN.matcher(cleaned).replaceAll(" ").trim();
    }

    private static String normalizeTitleKey(String title) {
        if (title == null) return "";
        String norm = DIACRITICS.matcher(java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKD))
                .replaceAll("")
                .toLowerCase(Locale.ROOT);
        norm = LEADING_ARTICLE.matcher(norm).replaceFirst("");
        norm = TRAILING_ARTICLE.matcher(norm).replaceFirst("");
        return NON_ALNUM.matcher(norm).replaceAll(" ").trim();
    }

    static String hint(String platform) {
        if ("PS2".equals(platform))
            return "Play! (libplay.so) does not support libretro cheat injection in this build.";
        if ("Dreamcast".equals(platform))
            return "Flycast (libflycast.so) does not support libretro cheat injection in this build.";
        if ("NES".equals(platform))
            return "FCEUmm: 6/8-character Game Genie, 8-digit Pro Action Replay, or raw AAAA:VV / AAAA?CC:VV hex. Joined codes use +.";
        if ("PlayStation".equals(platform))
            return "PCSX ReARMed: supported hex address/value pairs such as 30000000 0001 or 8009C764 270F. Multiple pairs may be joined with + or line breaks.";
        if ("GameCube".equals(platform) || "Wii".equals(platform))
            return platform + ": Add Action Replay / Gecko codes manually or import a local .cht file (online database does not include " + platform + " cheats).";
        return platform + ": RetroArch .cht codes, Game Genie, Pro Action Replay, or GameShark codes.";
    }

    private RetroCheatPolicy() { }
}
