package com.rudra.retro;

import java.util.Locale;

/** File classification is discovery, not a claim of emulator compatibility. */
final class RetroGamePolicy {
    static final int MAX_GAMES=5000, MAX_DOCUMENTS=25000, MAX_ROM_BYTES=128*1024*1024;
    static String extension(String name){if(name==null)return "";int at=name.lastIndexOf('.');return at<0?"":name.substring(at+1).toLowerCase(Locale.ROOT);}
    static String platform(String name){
        String type=extension(name);
        switch(type){
            case "nes":case "unf":case "unif":case "fds":return "NES";
            case "chd":case "bin":case "cue":case "m3u":case "iso":return "PlayStation";
            case "sfc":case "smc":case "fig":case "swc":return "SNES";
            case "gba":return "GBA";
            case "gb":return "GB";
            case "gbc":return "GBC";
            case "n64":case "z64":case "v64":return "N64";
            case "nds":case "dsi":return "NDS";
            case "cso":case "pbp":return "PSP";
            case "cdi":case "gdi":return "Dreamcast";
            case "rvz":case "gcz":case "gcm":return "GameCube";
            case "wbfs":return "Wii";
            case "md":case "gen":case "smd":return "Genesis";
            case "sms":return "Master System";
            case "sg":return "SG-1000";
            case "gg":return "Game Gear";
            case "zip":return classifyZipPlatform(name);
            default:return null;
        }
    }
    private static final String[] CPS3_ROMS = {"sfiii3","sfiii2","sfiii","jojoba","jojo","redearth","warzard"};
    private static final String[] NEOGEO_ROMS = {
            "mslugx","mslug5","mslug4","mslug3","mslug2","mslug1","mslug",
            "kof2003","kof2002","kof2001","kof2000","kof99","kof98","kof97","kof96","kof95","kof94",
            "samsh5sp","samsho5","samsho4","samsho3","samsho2","samsho",
            "garou","rbffspec","rbff2","rbff1","fatfury3","fatfury2","fatfursp","fatfury1",
            "lastbld2","lastblad","lastbld","aof3","aof2","aof","sengoku3","sengoku2","sengoku",
            "blazstar","pulstar","shocktro","shocktr2","wjammers","nam1975","maglord",
            "svc","matrim","rotd","nitd","neobombe","turfmast","viewpoin","cyberlip",
            "lresort","kotm2","kotm","spinmast","tophuntr","pbobblen","pbobbl2n",
            "breakers","breakrev","wakuwak7","twinspri","kabukikl","bstars2","bstars",
            "kizuna","savagere","mutnat","ncombat","magdrop2","magdrop3","sonicwi2","sonicwi3",
            "zedblade","preisle2","sdodgeb","goalx3","ssideki","strhoop","ganryu","s1945p",
            "alpham2","androdun","artoffig"
    };
    private static final String[] CPS2_ROMS = {
            "mvsc","sfa","sfa2","sfa3","sfz3","xmvsf","msh","mshvsf","avsp","ddsom","ddtod","19xx","1944","progear",
            "ssf2","ssf2t","gigawing","vsav","vsav2","vhunt2","dstlk","nwarr","cybots","armwar","batcir","csclub",
            "dimahoo","ecofghtr","ffightaec2","hsf2","megaman2","mmancp2","mpang","pgear","pzloop2","ringdest",
            "sftm","spf2t","vampj","xmcota","choko","jyangoku","qndream"
    };
    private static final String[] CPS1_ROMS = {
            "1941","3wonders","area88","captcomm","cawing","chikij","daimakai","dino","dynwar","ffight","forgottn",
            "ghouls","knights","kod","lostwrld","megaman","mercs","msword","mtwins","nemo","pang3","pnickj","punisher",
            "qad","sf2","sf2ce","sf2hf","slammast","strider","unsquad","varth","willow","wof"
    };
    private static final String[] ARCADE_TITLE_SUFFIXES = {"ur1","jr1","er1","ar1","r1","r2","u1","u2","j1","j2","u","j","e","a","w","h"};
    private static final java.util.regex.Pattern ROM_PREFIX_REST_PATTERN = java.util.regex.Pattern.compile("(?:u|j|a|e|w|r|h)(?:[0-9]{0,2}|r[0-9]+|a|b|e|u|j|o|s|t)?");
    private static final java.util.regex.Pattern ROM_SEP_SUFFIX_PATTERN = java.util.regex.Pattern.compile("^[_ \\-](?:usa|us|u|jpn|jp|j|eur|eu|e|world|w|asia|a|rev[a-z0-9]*|r[0-9]+|v[0-9]+|b[0-9]*|h[0-9]*|set[0-9]*|[0-9]{1,2}[a-z]?)(?:$|[_ \\-(])");

    private static String classifyZipPlatform(String name){
        String lower=name==null?"":name.toLowerCase(Locale.ROOT);
        if(lower.contains("neogeo")||lower.contains("neo-geo")||lower.contains("neo geo"))return "Neo Geo";
        if(lower.contains("cps3"))return "CPS3";
        if(lower.contains("cps2"))return "CPS2";
        if(lower.contains("cps1"))return "CPS1";
        int at=lower.lastIndexOf('.');
        String stem=(at>0?lower.substring(0,at):lower).replaceFirst("_[0-9]+$","");
        for(String cps3:CPS3_ROMS)if(matchesRomPrefix(stem,cps3))return "CPS3";
        for(String ng:NEOGEO_ROMS)if(matchesRomPrefix(stem,ng))return "Neo Geo";
        for(String cps2:CPS2_ROMS)if(matchesRomPrefix(stem,cps2))return "CPS2";
        for(String cps1:CPS1_ROMS)if(matchesRomPrefix(stem,cps1))return "CPS1";
        return "Arcade";
    }
    private static boolean matchesRomPrefix(String stem,String base){
        if(stem.equals(base))return true;
        if(!stem.startsWith(base)||stem.length()<=base.length())return false;
        String rest=stem.substring(base.length());
        char first=rest.charAt(0);
        if(first=='('||first=='[')return true;
        if(first=='_'||first==' '||first=='-')return ROM_SEP_SUFFIX_PATTERN.matcher(rest).find();
        return ROM_PREFIX_REST_PATTERN.matcher(rest).matches();
    }
    static boolean isCompatiblePlatform(String name,String platform){
        if(platform==null)return false;
        String ext=extension(name);
        if("zip".equals(ext))return RetroEmulators.isArcadePlatform(platform)
                ||"SNES".equals(platform)||"NES".equals(platform)||"GBA".equals(platform)
                ||"GB".equals(platform)||"GBC".equals(platform)||"Genesis".equals(platform)
                ||"Master System".equals(platform)||"Game Gear".equals(platform)||"SG-1000".equals(platform)
                ||"N64".equals(platform)||"NDS".equals(platform);
        if("bin".equals(ext))return "PlayStation".equals(platform)||"Sega CD".equals(platform)||"Genesis".equals(platform)||"Saturn".equals(platform);
        if("cue".equals(ext)||"chd".equals(ext)||"m3u".equals(ext))return RetroEmulators.isDiscPlatform(platform);
        if("iso".equals(ext))return RetroEmulators.isDiscPlatform(platform);
        if("cso".equals(ext)||"pbp".equals(ext))return "PSP".equals(platform)||"PlayStation".equals(platform);
        if("cdi".equals(ext)||"gdi".equals(ext))return "Dreamcast".equals(platform);
        if("rvz".equals(ext)||"gcz".equals(ext)||"gcm".equals(ext))return "GameCube".equals(platform)||"Wii".equals(platform);
        if("wbfs".equals(ext))return "Wii".equals(platform)||"GameCube".equals(platform);
        return platform.equals(platform(name));
    }
    static String title(String name){
        if(name==null)return "";
        int at=name.lastIndexOf('.');
        String result=at>0?name.substring(0,at):name;
        if("zip".equals(extension(name))){
            String arcade=arcadeTitle(result);
            if(arcade!=null)return arcade;
        }
        return result.replace('_',' ').trim();
    }

    private static String arcadeTitle(String rawStem){
        if(rawStem==null)return null;
        String key=rawStem.trim().toLowerCase(Locale.ROOT).replaceFirst("_[0-9]+$","");
        String exact=ARCADE_TITLES.get(key);
        if(exact!=null)return exact;
        if(key.length()>3){
            for(String suffix:ARCADE_TITLE_SUFFIXES){
                if(key.endsWith(suffix)){
                    String base=key.substring(0,key.length()-suffix.length());
                    String hit=ARCADE_TITLES.get(base);
                    if(hit!=null)return hit;
                }
            }
        }
        return null;
    }

    private static final java.util.Map<String,String> ARCADE_TITLES=buildArcadeTitles();
    private static java.util.Map<String,String> buildArcadeTitles(){
        java.util.HashMap<String,String> m=new java.util.HashMap<>();
        // CPS1
        m.put("1941","1941: Counter Attack");
        m.put("3wonders","Three Wonders");
        m.put("area88","Area 88");
        m.put("captcomm","Captain Commando");
        m.put("cawing","Carrier Air Wing");
        m.put("chikij","Chiki Chiki Boys");
        m.put("daimakai","Daimakaimura");
        m.put("dino","Cadillacs and Dinosaurs");
        m.put("dynwar","Dynasty Wars");
        m.put("ffight","Final Fight");
        m.put("forgottn","Forgotten Worlds");
        m.put("ghouls","Ghouls'n Ghosts");
        m.put("knights","Knights of the Round");
        m.put("kod","The King of Dragons");
        m.put("lostwrld","Lost Worlds");
        m.put("megaman","Mega Man: The Power Battle");
        m.put("mercs","Mercs");
        m.put("msword","Magic Sword: Heroic Fantasy");
        m.put("mtwins","Mega Twins");
        m.put("nemo","Nemo");
        m.put("pang3","Pang! 3");
        m.put("pnickj","Pnickies");
        m.put("punisher","The Punisher");
        m.put("qad","Quiz & Dragons: Capcom Quiz Game");
        m.put("sf2","Street Fighter II: The World Warrior");
        m.put("sf2ce","Street Fighter II': Champion Edition");
        m.put("sf2hf","Street Fighter II': Hyper Fighting");
        m.put("slammast","Saturday Night Slam Masters");
        m.put("strider","Strider");
        m.put("unsquad","U.N. Squadron");
        m.put("varth","Varth: Operation Thunderstorm");
        m.put("willow","Willow");
        m.put("wof","Warriors of Fate");
        // CPS2
        m.put("1944","1944: The Loop Master");
        m.put("19xx","19XX: The War Against Destiny");
        m.put("armwar","Armored Warriors");
        m.put("avsp","Alien vs. Predator");
        m.put("batcir","Battle Circuit");
        m.put("choko","Janpai Puzzle Choukou");
        m.put("csclub","Capcom Sports Club");
        m.put("cybots","Cyberbots: Fullmetal Madness");
        m.put("ddsom","Dungeons & Dragons: Shadow over Mystara");
        m.put("ddtod","Dungeons & Dragons: Tower of Doom");
        m.put("dimahoo","Dimahoo");
        m.put("dstlk","Darkstalkers: The Night Warriors");
        m.put("ecofghtr","Eco Fighters");
        m.put("ffightaec2","Final Fight (CPS2 AE)");
        m.put("gigawing","Giga Wing");
        m.put("hsf2","Hyper Street Fighter II: The Anniversary Edition");
        m.put("jyangoku","Jyangokushi: Haoh no Saihai");
        m.put("megaman2","Mega Man 2: The Power Fighters");
        m.put("mmancp2","Mega Man: The Power Battle (CPS2)");
        m.put("mpang","Mighty! Pang");
        m.put("msh","Marvel Super Heroes");
        m.put("mshvsf","Marvel Super Heroes vs. Street Fighter");
        m.put("mvsc","Marvel vs. Capcom: Clash of Super Heroes");
        m.put("nwarr","Night Warriors: Darkstalkers' Revenge");
        m.put("progear","Progear");
        m.put("pzloop2","Puzz Loop 2");
        m.put("qndream","Quiz Nanairo Dreams: Nijiirochou no Kiseki");
        m.put("ringdest","Ring of Destruction: Slammasters II");
        m.put("sfa","Street Fighter Alpha: Warriors' Dreams");
        m.put("sfa2","Street Fighter Alpha 2");
        m.put("sfa3","Street Fighter Alpha 3");
        m.put("sfz3","Street Fighter Zero 3");
        m.put("sftm","Street Fighter: The Movie");
        m.put("spf2t","Super Puzzle Fighter II Turbo");
        m.put("ssf2","Super Street Fighter II: The New Challengers");
        m.put("ssf2t","Super Street Fighter II Turbo");
        m.put("vampj","Vampire: The Night Warriors");
        m.put("vhunt2","Vampire Hunter 2: Darkstalkers' Revenge");
        m.put("vsav","Vampire Savior: The Lord of Vampire");
        m.put("vsav2","Vampire Savior 2: The Lord of Vampire");
        m.put("xmcota","X-Men: Children of the Atom");
        m.put("xmvsf","X-Men vs. Street Fighter");
        // CPS3
        m.put("sfiii","Street Fighter III: New Generation");
        m.put("sfiii2","Street Fighter III 2nd Impact: Giant Attack");
        m.put("sfiii3","Street Fighter III 3rd Strike: Fight for the Future");
        m.put("jojo","JoJo's Venture");
        m.put("jojoba","JoJo's Bizarre Adventure");
        m.put("redearth","Red Earth");
        m.put("warzard","Warzard");
        // Neo Geo
        m.put("mslug","Metal Slug: Super Vehicle-001");
        m.put("mslug2","Metal Slug 2");
        m.put("mslugx","Metal Slug X");
        m.put("mslug3","Metal Slug 3");
        m.put("mslug4","Metal Slug 4");
        m.put("mslug5","Metal Slug 5");
        m.put("kof94","The King of Fighters '94");
        m.put("kof95","The King of Fighters '95");
        m.put("kof96","The King of Fighters '96");
        m.put("kof97","The King of Fighters '97");
        m.put("kof98","The King of Fighters '98");
        m.put("kof99","The King of Fighters '99");
        m.put("kof2000","The King of Fighters 2000");
        m.put("kof2001","The King of Fighters 2001");
        m.put("kof2002","The King of Fighters 2002");
        m.put("kof2003","The King of Fighters 2003");
        m.put("samsho","Samurai Shodown");
        m.put("samsho2","Samurai Shodown II");
        m.put("samsho3","Samurai Shodown III");
        m.put("samsho4","Samurai Shodown IV");
        m.put("samsho5","Samurai Shodown V");
        m.put("samsh5sp","Samurai Shodown V Special");
        m.put("garou","Garou: Mark of the Wolves");
        m.put("lastblad","The Last Blade");
        m.put("lastbld2","The Last Blade 2");
        m.put("blazstar","Blazing Star");
        m.put("pulstar","Pulstar");
        m.put("shocktro","Shock Troopers");
        m.put("shocktr2","Shock Troopers: 2nd Squad");
        m.put("wjammers","Windjammers");
        m.put("turfmast","Neo Turf Masters");
        m.put("neobombe","Neo Bomberman");
        m.put("svc","SNK vs. Capcom: SVC Chaos");
        m.put("rotd","Rage of the Dragons");
        m.put("wakuwak7","Waku Waku 7");
        return m;
    }

    /** Validate NES container (iNES/NES 2.0, UNIF, or FDS) without stripping header metadata. */
    static byte[] validateNesImage(byte[] data){
        if(data.length<16||data.length>MAX_ROM_BYTES)
            throw new IllegalArgumentException("Not a valid iNES, NES 2.0, UNIF, or FDS game");
        boolean ines=(data[0]==78&&data[1]==69&&data[2]==83&&data[3]==26);
        boolean unif=(data[0]==85&&data[1]==78&&data[2]==73&&data[3]==70);
        boolean fds=(data[0]==70&&data[1]==68&&data[2]==83&&data[3]==26);
        if(!ines&&!unif&&!fds)
            throw new IllegalArgumentException("Not a valid iNES, NES 2.0, UNIF, or FDS game");
        // FCEUmm handles mapper, console, timing, expansion hardware and extended sizes.
        // Keep the input byte-for-byte intact and let the core make the compatibility decision.
        return data;
    }

    /** Detects standard Sega Genesis / Mega Drive ROM headers at offset 0x100. */
    static boolean isGenesisBinBytes(byte[] buf,int read){
        if(buf==null||read<0x110)return false;
        String sig=new String(buf,0x100,Math.min(16,read-0x100),java.nio.charset.StandardCharsets.ISO_8859_1);
        return sig.contains("SEGA GENESIS")||sig.contains("SEGA MEGA DRIVE")
                ||sig.contains("SEGA 32X")||sig.contains("SEGA SSF");
    }

    /** Detects Sega CD / Mega-CD filename or folder hints (useful for compressed CHD v5 or .cue/.m3u without readable track 1). */
    static boolean hasSegaCdHint(String name,String parentRel){
        String combined=((name==null?"":name)+" "+(parentRel==null?"":parentRel)).toLowerCase(Locale.ROOT);
        return combined.contains("sega cd")||combined.contains("segacd")
                ||combined.contains("mega-cd")||combined.contains("megacd")
                ||combined.contains("mega cd");
    }

    /** Detects disc-based console hints from folder or file names for ambiguous .iso/.chd/.cue/.m3u images. */
    static String discPlatformHint(String name,String parentRel){
        if(hasSegaCdHint(name,parentRel))return "Sega CD";
        String raw=((name==null?"":name)+" "+(parentRel==null?"":parentRel)).toLowerCase(Locale.ROOT);
        // Normalize separators into single spaces so tokens match "/PS2/", "_ps2", "-ps2", "(ps2)", "[ps2]", and exact folder "ps2".
        String padded=" "+raw.replaceAll("[/\\\\_\\-()\\[\\].:,]+"," ").replaceAll("\\s+"," ")+" ";
        if(padded.contains(" ps2 ")||padded.contains(" playstation 2 ")||padded.contains(" playstation2 "))return "PS2";
        if(padded.contains(" psp ")||padded.contains(" playstation portable "))return "PSP";
        if(padded.contains(" dreamcast ")||padded.contains(" dc "))return "Dreamcast";
        if(padded.contains(" saturn "))return "Saturn";
        if(padded.contains(" gamecube ")||padded.contains(" gc ")||padded.contains(" ngc "))return "GameCube";
        if(padded.contains(" wii "))return "Wii";
        return null;
    }

    private static boolean isIgnoredZipSidecar(String ext){
        return "txt".equals(ext)||"nfo".equals(ext)||"diz".equals(ext)||"png".equals(ext)
                ||"jpg".equals(ext)||"jpeg".equals(ext)||"srm".equals(ext)||"sav".equals(ext)
                ||"ips".equals(ext)||"bps".equals(ext)||"ups".equals(ext)||"xml".equals(ext)||"dat".equals(ext);
    }

    /** Inspects zip entry names (and small Genesis headers) to distinguish zipped console ROMs from arcade romsets. */
    static String probeConsoleZipPlatform(java.io.InputStream in){
        if(in==null)return null;
        String detected=null;
        int romEntries=0;
        int totalEntries=0;
        int binEntries=0;
        boolean genesisBinHit=false;
        try(java.util.zip.ZipInputStream zis=new java.util.zip.ZipInputStream(in)){
            java.util.zip.ZipEntry entry;
            int contentEntries=0;
            while((entry=zis.getNextEntry())!=null&&totalEntries<128&&contentEntries<24){
                if(entry.isDirectory())continue;
                totalEntries++;
                String name=entry.getName();
                String ext=name==null?"":extension(name);
                if(isIgnoredZipSidecar(ext))continue;
                contentEntries++;
                if("key".equals(ext)||"rom".equals(ext)||"nv".equals(ext))return null;
                if("bin".equals(ext)){
                    binEntries++;
                    if(binEntries>1)return null;
                    byte[] peek=new byte[512];
                    int read=0,n;
                    while(read<peek.length&&(n=zis.read(peek,read,peek.length-read))>0)read+=n;
                    if(isGenesisBinBytes(peek,read)){
                        genesisBinHit=true;
                        romEntries++;
                        if(detected==null)detected="Genesis";
                        else if(!"Genesis".equals(detected))return null;
                    }else{
                        return null;
                    }
                    continue;
                }
                if(!"zip".equals(ext)){
                    String hit=platform(name);
                    if(hit!=null&&!"PlayStation".equals(hit)){
                        romEntries++;
                        if(detected==null)detected=hit;
                        else if(!detected.equals(hit))return null;
                    }
                }
            }
        }catch(Exception ignored){return null;}
        if(binEntries>0&&!genesisBinHit)return null;
        return detected!=null&&romEntries>0&&romEntries<=16?detected:null;
    }
    private RetroGamePolicy(){}
}
