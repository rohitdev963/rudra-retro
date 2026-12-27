package com.rudra.retro;

/** Routes Retro Station titles to the corresponding locally packaged core. */
final class RetroEmulators {
    static final String EXTRA_SAVE_SLOT = "retro.saveSlot";
    static boolean isArcadePlatform(String platform){
        return "CPS1".equals(platform)||"CPS2".equals(platform)||"CPS3".equals(platform)
                ||"Neo Geo".equals(platform)||"Arcade".equals(platform);
    }
    static boolean isSegaPlatform(String platform){
        return "Genesis".equals(platform)||"Master System".equals(platform)
                ||"Game Gear".equals(platform)||"Sega CD".equals(platform)||"SG-1000".equals(platform);
    }
    static String coreLibrary(String platform){
        if("NES".equals(platform))return "libretro.so";
        if("PlayStation".equals(platform))return "libpcsx_rearmed.so";
        if("SNES".equals(platform))return "libsnes9x2010.so";
        if("GBA".equals(platform)||"GB".equals(platform)||"GBC".equals(platform))return "libmgba.so";
        if(isSegaPlatform(platform))return "libgenesis_plus_gx.so";
        if(isArcadePlatform(platform))return "libfbneo_libretro.so";
        return null;
    }
    private static final java.util.concurrent.ConcurrentHashMap<String,Boolean> SUPPORT_CACHE=new java.util.concurrent.ConcurrentHashMap<>();
    static boolean supports(android.content.Context context,String platform){
        String lib=coreLibrary(platform);
        if(lib==null)return false;
        String nativeDir=context.getApplicationInfo().nativeLibraryDir;
        String key=nativeDir+"/"+lib;
        Boolean cached=SUPPORT_CACHE.get(key);
        if(cached!=null)return cached;
        boolean exists=new java.io.File(nativeDir,lib).isFile();
        SUPPORT_CACHE.put(key,exists);
        return exists;
    }
    static java.io.File fallbackArcadeCore(android.content.Context context){
        java.io.File f=new java.io.File(context.getApplicationInfo().nativeLibraryDir,"libfbalpha2012_libretro.so");
        return f.isFile()?f:null;
    }
    private RetroEmulators(){}
}
