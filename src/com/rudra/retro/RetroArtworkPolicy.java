package com.rudra.retro;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Local cover matching and online thumbnail lookup rules for supported games. */
final class RetroArtworkPolicy {
    static final class MatchKeys {
        final String exact, base, qualifier;
        MatchKeys(String exact, String base, String qualifier) {
            this.exact = exact;
            this.base = base;
            this.qualifier = qualifier;
        }
    }

    static boolean isArtwork(String name) {
        String ext = RetroGamePolicy.extension(name);
        return "png".equals(ext) || "jpg".equals(ext) || "jpeg".equals(ext) || "webp".equals(ext);
    }

    /** Public Libretro thumbnail-server playlist name for supported systems. */
    static String onlineSystem(String platform){
        if("NES".equals(platform))return "Nintendo - Nintendo Entertainment System";
        if("PlayStation".equals(platform))return "Sony - PlayStation";
        if("SNES".equals(platform))return "Nintendo - Super Nintendo Entertainment System";
        if("GBA".equals(platform))return "Nintendo - Game Boy Advance";
        if("GB".equals(platform))return "Nintendo - Game Boy";
        if("GBC".equals(platform))return "Nintendo - Game Boy Color";
        if("Genesis".equals(platform))return "Sega - Mega Drive - Genesis";
        if("Master System".equals(platform))return "Sega - Master System - Mark III";
        if("Game Gear".equals(platform))return "Sega - Game Gear";
        if("Sega CD".equals(platform))return "Sega - Mega-CD - Sega CD";
        if("SG-1000".equals(platform))return "Sega - SG-1000";
        if("N64".equals(platform))return "Nintendo - Nintendo 64";
        if("NDS".equals(platform))return "Nintendo - Nintendo DS";
        if("PSP".equals(platform))return "Sony - PlayStation Portable";
        if("Dreamcast".equals(platform))return "Sega - Dreamcast";
        if("Saturn".equals(platform))return "Sega - Saturn";
        if("GameCube".equals(platform))return "Nintendo - GameCube";
        if("Wii".equals(platform))return "Nintendo - Wii";
        if("PS2".equals(platform))return "Sony - PlayStation 2";
        if(RetroEmulators.isArcadePlatform(platform))return "FBNeo - Arcade Games";
        return null;
    }

    /** Official per-system repository slug used as a fallback when the thumbnail CDN has no match. */
    static String onlineRepository(String platform){
        String sys=onlineSystem(platform);
        return sys==null?null:sys.replace(' ','_');
    }

    /** Likely database names, exact ROM name first and then conservative tag/region fallbacks. */
    static List<String> onlineFilenames(String gameFilename,String platform){
        LinkedHashSet<String> names=new LinkedHashSet<>();
        if(RetroEmulators.isArcadePlatform(platform)){
            String arcadeTitle=RetroGamePolicy.title(gameFilename);
            if(arcadeTitle!=null&&!arcadeTitle.isEmpty()){
                addOnlineName(names,arcadeTitle.replace(": "," - "));
                addOnlineName(names,arcadeTitle);
            }
        }
        String original=stem(gameFilename);
        addOnlineName(names,original);
        String releaseClean=withoutReleaseTags(original);
        if(!releaseClean.equals(original))addOnlineName(names,releaseClean);
        String clean=releaseClean;
        if(RetroEmulators.isDiscPlatform(platform)){
            String withoutTrack=withoutDiscTrack(releaseClean);
            if(!withoutTrack.equals(releaseClean))addOnlineName(names,withoutTrack);
            clean=withoutDiscTrack(withoutReleaseTags(withoutTrack));
        }
        addOnlineName(names,clean);
        String base=withoutQualifier(clean);
        addOnlineName(names,base);
        String cleanArticleAlias=articleAlias(clean);
        if(cleanArticleAlias!=null)addOnlineName(names,cleanArticleAlias);
        String baseArticleAlias=articleAlias(base);
        if(baseArticleAlias!=null)addOnlineName(names,baseArticleAlias);
        if(!base.isEmpty())for(String region:new String[]{" (USA)"," (USA, Europe)"," (World)"," (Europe)"," (Japan)"," (Asia)"}){
            addOnlineName(names,base+region);
            if(names.size()<12&&baseArticleAlias!=null)addOnlineName(names,baseArticleAlias+region);
            if(names.size()>=12)break;
        }
        return new ArrayList<>(names);
    }

    private static final java.util.regex.Pattern REGION_SUFFIX_PATTERN = java.util.regex.Pattern.compile("(?i)(\\s+\\((?:usa|us|world|europe|eu|japan|jp|korea|australia|canada|brazil|china|taiwan|france|germany|spain|italy|sweden|asia)(?:,\\s*(?:usa|us|world|europe|eu|japan|jp|korea|australia|canada|brazil|china|taiwan|france|germany|spain|italy|sweden|asia))*\\))$");
    private static final java.util.regex.Pattern LEADING_ARTICLE_PATTERN = java.util.regex.Pattern.compile("(?i)^(the|a|an)\\s+(.+)$");
    private static final java.util.regex.Pattern TRAILING_ARTICLE_PATTERN = java.util.regex.Pattern.compile("(?i)^(.+),\\s*(the|a|an)$");
    private static final java.util.regex.Pattern DIACRITICS_PATTERN = java.util.regex.Pattern.compile("\\p{M}+");
    private static final java.util.regex.Pattern NON_ALNUM_PATTERN = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final java.util.regex.Pattern DISC_TRACK_PATTERN = java.util.regex.Pattern.compile("(?i)\\s*(?:\\(|\\[)?\\s*(?:disc|disk|track|cd)\\s*[-#]?\\s*0*\\d+\\s*(?:\\)|\\])?\\s*$");
    private static final java.util.regex.Pattern ONLINE_SANITIZE_PATTERN = java.util.regex.Pattern.compile("[&*/:<>?\\\\|\\\"]");
    private static final java.util.regex.Pattern RELEASE_TAG_PATTERN = java.util.regex.Pattern.compile("(?:p|t|o|f|h|a|b|v)\\d+[a-z0-9]*|pr|proto|prototype|beta|demo|sample|unl|unlicensed|aftermarket|homebrew|hack|patched|translated|translation|eng|english|baddump|gooddump|verified|trainer|fixed|alt|plus|rev[a-z0-9]*|t[+-]?[a-z0-9]+|en(?:[a-z]{2})+");
    private static final java.util.regex.Pattern HARDWARE_QUAL_PATTERN = java.util.regex.Pattern.compile("jp[x]?\\d+|(?:multi|mapper)\\d+");
    private static final java.util.regex.Pattern REGION_SPLIT_PATTERN = java.util.regex.Pattern.compile("[,/&+]");
    private static final java.util.regex.Pattern VERSION_OR_HACK_PATTERN = java.util.regex.Pattern.compile("(?i)^(?:v\\s*\\d+(?:\\.\\d+)*[a-z]?|ver\\.?\\s*\\d+(?:\\.\\d+)*|rev\\s*[a-z0-9.]+|hack(?:\\s+.*)?|t[+-][a-z]+.*|translat(?:ed|ion)(?:\\s+.*)?|eng(?:lish)?(?:\\s+patch|\\s+translat(?:ed|ion)|\\s+v?\\d+.*)?|unl|unlicensed|aftermarket|homebrew|beta\\s*\\d*|proto(?:type)?\\s*\\d*|demo\\s*\\d*|sample|fixed|patched|remix|mod(?:\\s+.*)?|rom\\s*hack(?:\\s+.*)?)$");
    private static final String[] ONLINE_FALLBACK_FOLDERS = {"Named_Boxarts", "Named_Titles", "Named_Snaps"};
    private static final String[] ARTWORK_PREFIXES = {"box-art","box_art","boxart","cover","box","front","poster","artwork","thumbnail","thumb","art"};

    static String[] onlineFolders() {
        return ONLINE_FALLBACK_FOLDERS;
    }

    /** Best base title to prefill the custom cover search box for hacks/translations. */
    static String suggestedSearchTitle(String gameFilename) {
        String s = withoutReleaseTags(stem(gameFilename));
        s = withoutDiscTrack(s);
        s = withoutQualifier(s).trim();
        return s.isEmpty() ? stem(gameFilename) : s;
    }

    private static final java.util.regex.Pattern ALPHA_DIGIT_SPLIT = java.util.regex.Pattern.compile("([a-z])([0-9])|([0-9])([a-z])");
    private static final java.util.regex.Pattern PAREN_ANY = java.util.regex.Pattern.compile("\\([^)]*\\)|\\[[^\\]]*\\]");

    /**
     * Flexible keyword search across a Libretro catalog list (for user-typed "Search cover by name").
     * Handles partial words, extra subtitle words, missing spaces ("island3"), and Roman numerals ("3" <-> "III").
     */
    static List<String> searchCatalogMatches(List<String> pngPaths, String query, int maxResults) {
        List<String> out = new ArrayList<>();
        if (pngPaths == null || pngPaths.isEmpty() || query == null) return out;
        String qNorm = searchKey(query);
        if (qNorm.isEmpty()) return out;
        String qCompact = qNorm.replace(" ", "");
        String[] qTokens = qNorm.split(" ");
        List<int[]> scored = new ArrayList<>(); // {index, score}
        for (int i = 0; i < pngPaths.size(); i++) {
            String path = pngPaths.get(i);
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".png")) continue;
            String base = path.substring(0, path.length() - 4);
            String titleOnly = PAREN_ANY.matcher(base).replaceAll(" ");
            String tNorm = searchKey(titleOnly);
            if (tNorm.isEmpty()) continue;
            String tCompact = tNorm.replace(" ", "");
            int score = 0;
            if (tNorm.equals(qNorm)) {
                score = 1000;
            } else if (tCompact.equals(qCompact)) {
                score = 950;
            } else if (tNorm.startsWith(qNorm)) {
                score = 820 - Math.min(80, Math.max(0, tNorm.length() - qNorm.length()));
            } else if (tCompact.startsWith(qCompact)) {
                score = 780 - Math.min(80, Math.max(0, tCompact.length() - qCompact.length()));
            } else {
                String[] tTokens = tNorm.split(" ");
                int hits = 0;
                for (String qt : qTokens) {
                    boolean matched = false;
                    for (String tt : tTokens) {
                        if (tt.equals(qt) || (qt.length() >= 3 && tt.startsWith(qt))) {
                            matched = true;
                            break;
                        }
                    }
                    if (matched) hits++;
                }
                if (hits == qTokens.length) {
                    score = 680 - Math.min(100, Math.max(0, tNorm.length() - qNorm.length()));
                } else if (qCompact.length() >= 3 && (tNorm.contains(qNorm) || tCompact.contains(qCompact))) {
                    score = 520 - Math.min(80, Math.max(0, tCompact.length() - qCompact.length()));
                } else if (hits >= 2 || (qTokens.length > 0 && hits * 5 >= qTokens.length * 3 && hits > 0)) {
                    score = 300 + (hits * 200) / qTokens.length - Math.min(60, Math.max(0, tTokens.length - hits) * 8);
                } else {
                    continue;
                }
            }
            String lower = base.toLowerCase(Locale.ROOT);
            if (lower.contains("(usa)")) score += 45;
            else if (lower.contains("(world)")) score += 40;
            else if (lower.contains("(usa, europe)")) score += 38;
            else if (lower.contains("(europe")) score += 30;
            else if (lower.contains("(japan")) score += 12;
            if (lower.contains("(beta") || lower.contains("(proto") || lower.contains("(demo") || lower.contains("(sample")) score -= 35;
            scored.add(new int[]{i, score});
        }
        java.util.Collections.sort(scored, (a, b) -> {
            int cmp = Integer.compare(b[1], a[1]);
            if (cmp != 0) return cmp;
            return pngPaths.get(a[0]).compareToIgnoreCase(pngPaths.get(b[0]));
        });
        LinkedHashSet<String> dedup = new LinkedHashSet<>();
        for (int[] pair : scored) {
            dedup.add(pngPaths.get(pair[0]));
            if (dedup.size() >= Math.max(1, maxResults)) break;
        }
        out.addAll(dedup);
        return out;
    }

    private static String searchKey(String value) {
        if (value == null) return "";
        String norm = DIACRITICS_PATTERN.matcher(Normalizer.normalize(value.trim(), Normalizer.Form.NFD))
                .replaceAll("").toLowerCase(Locale.ROOT);
        norm = norm.replace('&', ' ');
        norm = ALPHA_DIGIT_SPLIT.matcher(norm).replaceAll("$1$3 $2$4");
        norm = NON_ALNUM_PATTERN.matcher(norm).replaceAll(" ").trim();
        if (norm.isEmpty()) return "";
        String[] parts = norm.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if ("the".equals(p) || "a".equals(p) || "an".equals(p)) continue;
            String mapped = normalizeRomanToken(p);
            if (sb.length() > 0) sb.append(' ');
            sb.append(mapped);
        }
        return sb.length() > 0 ? sb.toString() : norm;
    }

    private static String normalizeRomanToken(String token) {
        switch (token) {
            case "ii": return "2";
            case "iii": return "3";
            case "iv": return "4";
            case "vi": return "6";
            case "vii": return "7";
            case "viii": return "8";
            case "ix": return "9";
            default: return token;
        }
    }

    /** Try both common catalog title orders while preserving a trailing region qualifier. */
    private static String articleAlias(String value){
        if(value==null||value.trim().isEmpty())return null;
        String base=value.trim(),suffix="";
        java.util.regex.Matcher qualifier=REGION_SUFFIX_PATTERN.matcher(base);
        if(qualifier.find()){
            suffix=qualifier.group(1);
            base=base.substring(0,qualifier.start()).trim();
        }
        java.util.regex.Matcher leading=LEADING_ARTICLE_PATTERN.matcher(base);
        if(leading.matches())return leading.group(2)+", "+leading.group(1)+suffix;
        java.util.regex.Matcher trailing=TRAILING_ARTICLE_PATTERN.matcher(base);
        if(trailing.matches())return trailing.group(2)+" "+trailing.group(1)+suffix;
        return null;
    }

    /** Remove common PS1/Sega CD multi-file BIN track labels before trying the canonical game title. */
    static String withoutDiscTrack(String value){
        if(value==null)return "";
        String result=value.trim();
        while(true){
            String next=DISC_TRACK_PATTERN.matcher(result).replaceFirst("").trim();
            if(next.equals(result))return result;
            result=next;
        }
    }

    private static String withoutReleaseTags(String value){
        String result=value.trim();
        while(result.length()>2&&result.endsWith("]")){
            int start=result.lastIndexOf('[');if(start<0)break;
            String rawInner=result.substring(start+1,result.length()-1);
            if(!isReleaseOrHackTag(rawInner))break;
            result=result.substring(0,start).trim();
        }
        return result.trim();
    }

    static String bestCatalogMatch(List<String> pngPaths,String gameFilename,String gameTitle,String platform){
        if(pngPaths==null||pngPaths.isEmpty())return null;
        String matched=RetroCheatPolicy.bestAssetMatch(pngPaths,gameTitle,gameFilename,platform,".png");
        return matched;
    }

    private static void addOnlineName(LinkedHashSet<String> names,String value){
        String clean=value==null?"":ONLINE_SANITIZE_PATTERN.matcher(value.trim()).replaceAll("_");
        if(!clean.isEmpty()&&clean.length()<=240)names.add(clean);
    }

    /** Higher scores are more specific; zero means no safe filename match. */
    static int score(String gameFilename, String artworkFilename) {
        return score(gameKeys(gameFilename), artworkKeys(artworkFilename));
    }

    static MatchKeys gameKeys(String filename) {
        return matchKeys(stem(filename));
    }

    static MatchKeys artworkKeys(String filename) {
        return matchKeys(stripCoverSuffix(stem(filename)));
    }

    static int score(MatchKeys game, MatchKeys artwork) {
        if (game.exact.isEmpty() || artwork.exact.isEmpty()) return 0;
        if (game.exact.equals(artwork.exact)) return 120;
        if (!game.qualifier.isEmpty() && !artwork.qualifier.isEmpty()
                && !game.qualifier.equals(artwork.qualifier)) return 0;
        return !game.base.isEmpty() && game.base.equals(artwork.base) ? 80 : 0;
    }

    private static MatchKeys matchKeys(String value) {
        return new MatchKeys(key(value), key(withoutQualifier(value)), regionQualifier(value));
    }

    private static String stem(String filename) {
        if (filename == null) return "";
        int dot = filename.lastIndexOf('.');
        return dot > 0 ? filename.substring(0, dot).trim() : filename.trim();
    }

    private static String stripCoverSuffix(String value) {
        String result = value.trim();
        while (!result.isEmpty()) {
            String lower = result.toLowerCase(Locale.ROOT).trim();
            String artworkStart=artworkPrefix(lower);
            if(artworkStart!=null){result=result.substring(artworkStart.length()).trim();continue;}
            if ((lower.endsWith(")") || lower.endsWith("]")) && lower.length() > 2) {
                char close = lower.charAt(lower.length() - 1);
                char open = close == ')' ? '(' : '[';
                int at = lower.lastIndexOf(open);
                if (at >= 0 && isArtworkSuffix(lower.substring(at + 1, lower.length() - 1))) {
                    result = result.substring(0, at).trim();
                    continue;
                }
            }
            int separator = lastSeparator(result);
            if (separator < 0) break;
            String suffix = key(result.substring(separator + 1));
            if (isArtworkSuffix(suffix)) {
                result = result.substring(0, separator).trim();
                continue;
            }
            if ("art".equals(suffix)) {
                String prefix = result.substring(0, separator).trim();
                int previous = lastSeparator(prefix);
                if (previous >= 0 && "box".equals(key(prefix.substring(previous + 1)))) {
                    result = prefix.substring(0, previous).trim();
                    continue;
                }
            }
            break;
        }
        return result;
    }

    private static String artworkPrefix(String value){
        for(String prefix:ARTWORK_PREFIXES){
            if(value.startsWith(prefix)&&value.length()>prefix.length()){
                char separator=value.charAt(prefix.length());
                if(separator==' '||separator=='_'||separator=='-'||separator=='.')return value.substring(0,prefix.length()+1);
            }
        }
        return null;
    }

    private static int lastSeparator(String value) {
        return Math.max(Math.max(value.lastIndexOf(' '), value.lastIndexOf('_')),
                Math.max(value.lastIndexOf('-'), value.lastIndexOf('.')));
    }

    private static boolean isArtworkSuffix(String suffix) {
        return "cover".equals(suffix) || "box".equals(suffix) || "boxart".equals(suffix)
                || "front".equals(suffix) || "artwork".equals(suffix) || "poster".equals(suffix)
                || "thumb".equals(suffix) || "thumbnail".equals(suffix) || "cart".equals(suffix)
                || "cartridge".equals(suffix) || "label".equals(suffix) || "snapshot".equals(suffix);
    }

    private static String withoutQualifier(String value) {
        String result=value.trim();
        int end=result.length();
        while(end>2){
            char close=result.charAt(end-1);
            char open=close==')'?'(':close==']'?'[':0;
            if(open==0)break;
            int start=result.lastIndexOf(open,end-1);
            if(start<0)break;
            String rawInner=result.substring(start+1,end-1);
            String suffix=key(rawInner);
            if(!isRegionList(rawInner)&&!isLanguageList(rawInner)&&!isReleaseOrHackTag(rawInner)&&!isHardwareQualifier(suffix))break;
            result=result.substring(0,start).trim();
            end=result.length();
        }
        return result;
    }

    /** Locate a region suffix even when ROM-set tags such as [p1][!] follow it. */
    private static String regionQualifier(String value) {
        int end=value.length();
        while(end>2){
            char close=value.charAt(end-1);
            char open=close==')'?'(':close==']'?'[':0;
            if(open==0)break;
            int start=value.lastIndexOf(open,end-1);
            if(start<0)break;
            String rawInner=value.substring(start+1,end-1);
            String suffix=key(rawInner);
            if(isRegionList(rawInner))return suffix;
            if(!isReleaseTag(suffix)&&!isHardwareQualifier(suffix))break;
            end=start;
            while(end>0&&Character.isWhitespace(value.charAt(end-1)))end--;
        }
        return "";
    }

    private static boolean isRegionList(String rawInner) {
        String[] parts = REGION_SPLIT_PATTERN.split(rawInner);
        boolean any = false;
        for (String part : parts) {
            String k = key(part);
            if (k.isEmpty()) continue;
            if (!isRegion(k)) return false;
            any = true;
        }
        return any;
    }

    private static boolean isRegion(String suffix){
        switch(suffix){
            case "usa":case "us":case "u":case "world":case "europe":case "eu":case "e":
            case "japan":case "japanese":case "jp":case "j":case "korea":case "korean":case "kr":
            case "australia":case "australian":case "au":case "canada":case "canadian":case "ca":
            case "brazil":case "brazilian":case "br":case "china":case "chinese":case "cn":
            case "taiwan":case "tw":case "france":case "french":case "germany":case "german":
            case "spain":case "spanish":case "italy":case "italian":case "sweden":case "swedish":
            case "asia":return true;
            default:return false;
        }
    }

    private static boolean isReleaseTag(String suffix){
        return suffix.isEmpty()||RELEASE_TAG_PATTERN.matcher(suffix).matches();
    }

    private static boolean isReleaseOrHackTag(String rawInner){
        if(rawInner==null)return true;
        String trimmed=rawInner.trim();
        if(trimmed.isEmpty()||"!".equals(trimmed))return true;
        if(VERSION_OR_HACK_PATTERN.matcher(trimmed).matches())return true;
        return isReleaseTag(key(trimmed));
    }

    private static boolean isLanguageList(String rawInner){
        if(rawInner==null)return false;
        String[] parts=REGION_SPLIT_PATTERN.split(rawInner);
        if(parts.length==0)return false;
        boolean any=false;
        for(String part:parts){
            String k=key(part);
            if(k.isEmpty())continue;
            switch(k){
                case "en":case "ja":case "fr":case "de":case "es":case "it":
                case "ko":case "pt":case "ru":case "zh":case "nl":case "sv":
                case "no":case "da":case "fi":case "pl":case "cs":case "hu":
                case "el":case "tr":case "ar":case "eng":case "jpn":
                    any=true;break;
                default:return false;
            }
        }
        return any;
    }

    private static boolean isHardwareQualifier(String suffix){
        return HARDWARE_QUAL_PATTERN.matcher(suffix).matches();
    }

    private static String key(String value) {
        String canonical=value.trim(),suffix="";
        java.util.regex.Matcher qualifier=REGION_SUFFIX_PATTERN.matcher(canonical);
        if(qualifier.find()){
            suffix=qualifier.group(1);
            canonical=canonical.substring(0,qualifier.start()).trim();
        }
        java.util.regex.Matcher trailing=TRAILING_ARTICLE_PATTERN.matcher(canonical);
        if(trailing.matches())canonical=trailing.group(2)+" "+trailing.group(1)+suffix;
        else canonical+=suffix;
        String normalized = DIACRITICS_PATTERN.matcher(Normalizer.normalize(canonical, Normalizer.Form.NFD))
                .replaceAll("").toLowerCase(Locale.ROOT);
        return NON_ALNUM_PATTERN.matcher(normalized).replaceAll("");
    }

    private RetroArtworkPolicy() {}
}
