package com.rudra.retro;

import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.DocumentsContract;
import android.util.AtomicFile;
import org.json.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;

/** Small bounded SAF metadata index. All public methods doing I/O are called on a worker. */
final class RetroLibrary {
    static final Object LOCK=new Object();
    private static final String[] BUNDLED_NAMES={};
    private static final String[] BUNDLED_TITLES={};
    private static final String[] BUNDLED_ASSETS={};
    private static final long[] BUNDLED_BYTES={};
    private static final String[] BUNDLED_COVERS={};
    private static final String BUNDLED_URI_PREFIX="detox-rom:///";
    private static final String UPLOADED_URI_PREFIX="detox-upload://retro/";
    private static final int MAX_CACHED_GAMES=RetroGamePolicy.MAX_GAMES+BUNDLED_ASSETS.length;
    private static final java.util.regex.Pattern CUE_FILE_PATTERN=java.util.regex.Pattern.compile("(?im)^\\s*FILE\\s+(?:\"([^\"]+)\"|(\\S+))");
    private static final java.util.regex.Pattern SAFE_NAME_SANITIZE=java.util.regex.Pattern.compile("[^A-Za-z0-9._() \\-]");
    private static final ThreadLocal<MessageDigest> SHA256=new ThreadLocal<MessageDigest>(){
        @Override protected MessageDigest initialValue(){
            try{return MessageDigest.getInstance("SHA-256");}
            catch(Exception e){throw new IllegalStateException(e);}
        }
    };
    static final class Cheat {
        String code;
        String description="";
        boolean enabled=true;
        Cheat(String code,boolean enabled){this(code,"",enabled);}
        Cheat(String code,String description,boolean enabled){this.code=code;this.description=description==null?"":description;this.enabled=enabled;}
        JSONObject json()throws JSONException{return new JSONObject().put("code",code).put("description",description).put("enabled",enabled);}
        static Cheat from(JSONObject row,String platform){
            String code=RetroCheatPolicy.normalize(platform,row.optString("code"));
            return RetroCheatPolicy.isValid(platform,code)?new Cheat(code,row.optString("description"),row.optBoolean("enabled",true)):null;
        }
    }
    static final class Game {
        String id,folder,uri,name,platform,art="",sha256="";long size,played,playTimeMs;boolean favorite,available=true;
        String customTitle="";
        private String cachedTitle;
        private String cachedTitleSourceName;
        private String cachedTitleSourceCustom;
        List<Cheat> cheats=new ArrayList<>();
        String title(){
            if(cachedTitle!=null&&Objects.equals(name,cachedTitleSourceName)&&Objects.equals(customTitle,cachedTitleSourceCustom))return cachedTitle;
            cachedTitleSourceName=name;cachedTitleSourceCustom=customTitle;
            cachedTitle=(customTitle==null||customTitle.isEmpty())?RetroGamePolicy.title(name):customTitle;
            return cachedTitle;
        }
        JSONObject json()throws JSONException{
            JSONArray cheatRows=new JSONArray();
            if(cheats!=null)for(Cheat cheat:cheats)if(cheat!=null)cheatRows.put(cheat.json());
            return new JSONObject().put("id",id).put("folder",folder).put("uri",uri).put("name",name).put("platform",platform).put("size",size).put("art",art).put("sha256",sha256).put("played",played).put("playTimeMs",playTimeMs).put("favorite",favorite).put("available",available).put("customTitle",customTitle).put("cheats",cheatRows);
        }
        static Game from(JSONObject j){
            Game g=new Game();g.id=j.optString("id");g.folder=j.optString("folder");g.uri=j.optString("uri");g.name=j.optString("name");g.platform=j.optString("platform");g.art=j.optString("art");g.sha256=j.optString("sha256");g.size=j.optLong("size");g.played=j.optLong("played");g.playTimeMs=Math.max(0L,j.optLong("playTimeMs",0L));g.favorite=j.optBoolean("favorite");g.available=j.optBoolean("available",true);g.customTitle=j.optString("customTitle");
            JSONArray saved=j.optJSONArray("cheats");
            if(saved!=null&&g.platform!=null)for(int i=0;i<saved.length()&&g.cheats.size()<RetroCheatPolicy.MAX_CHEATS_PER_GAME;i++){JSONObject row=saved.optJSONObject(i);if(row!=null){Cheat cheat=Cheat.from(row,g.platform);if(cheat!=null)g.cheats.add(cheat);}}
            return g;
        }
    }
    private static final class ArtworkFile {
        final String parent, uri;
        final RetroArtworkPolicy.MatchKeys keys;
        ArtworkFile(String name,String parent,String uri){this.parent=parent;this.uri=uri;this.keys=RetroArtworkPolicy.artworkKeys(name);}
    }
    private final Context app;private final AtomicFile file;private final File lockFile;
    private volatile int lastReadVersion=-1;
    private volatile long lastReadModified=-1L;
    private volatile long lastReadSize=-1L;
    private static final char[] HEX_CHARS="0123456789abcdef".toCharArray();
    RetroLibrary(Context c){app=c.getApplicationContext();file=new AtomicFile(new File(app.getFilesDir(),"retro-library.json"));lockFile=new File(app.getFilesDir(),"retro-library.json.lock");}
    long indexStamp(){
        File base=file.getBaseFile();
        return base.exists()?(base.lastModified()^Long.rotateLeft(base.length(),21)):0L;
    }
    private interface LockedOp<T>{T run()throws Exception;}
    private <T> T withCrossProcessLock(LockedOp<T> op)throws Exception{
        synchronized(LOCK){
            File parent=lockFile.getParentFile();
            if(parent!=null&&!parent.isDirectory())parent.mkdirs();
            try(RandomAccessFile raf=new RandomAccessFile(lockFile,"rw");
                java.nio.channels.FileLock fl=raf.getChannel().lock()){
                return op.run();
            }
        }
    }
    static String hash(byte[] data){MessageDigest md=SHA256.get();md.reset();return sha256Hex(md.digest(data));}
    private static String sha256Hex(byte[] digest){
        char[] out=new char[digest.length*2];
        for(int i=0;i<digest.length;i++){int v=digest[i]&255;out[i*2]=HEX_CHARS[v>>>4];out[i*2+1]=HEX_CHARS[v&15];}
        return new String(out);
    }
    static String id(String uri){return hash(uri.getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    static boolean isBundled(Game game){return game!=null&&bundledPath(game.uri)!=null;}
    private static String bundledUri(int index){return BUNDLED_URI_PREFIX+BUNDLED_ASSETS[index];}
    private static String bundledPath(String uri){if(uri==null)return null;for(String asset:BUNDLED_ASSETS)if((BUNDLED_URI_PREFIX+asset).equals(uri))return asset;return null;}
    private static String bundledCover(Game game){if(game==null||game.uri==null)return "";for(int i=0;i<BUNDLED_ASSETS.length&&i<BUNDLED_COVERS.length;i++)if((BUNDLED_URI_PREFIX+BUNDLED_ASSETS[i]).equals(game.uri))return BUNDLED_COVERS[i]==null?"":BUNDLED_COVERS[i];return "";}
    private static String uploadedName(String uri){
        if(uri==null||!uri.startsWith(UPLOADED_URI_PREFIX))return null;
        String name=uri.substring(UPLOADED_URI_PREFIX.length());
        if(name.isEmpty()||name.contains("/")||name.contains("\\")||name.contains("..")||name.contains(":"))return null;
        return name;
    }
    File uploadedFile(String uri){
        String name=uploadedName(uri);
        return name==null?null:new File(new File(app.getFilesDir(),"retro-uploads"),name);
    }
    private Game bundledGame(int index){
        Game game=new Game();game.uri=bundledUri(index);game.id=id(game.uri);
        game.name=BUNDLED_NAMES[index];game.customTitle=BUNDLED_TITLES[index];game.platform=RetroGamePolicy.platform(game.name);
        game.folder="Built-in "+(game.platform!=null?game.platform:"Retro");
        game.size=BUNDLED_BYTES[index];game.available=true;return game;
    }
    private List<Game> withBundled(List<Game> stored){
        Set<String> ids=new HashSet<>();for(Game game:stored)ids.add(game.id);
        for(int i=0;i<BUNDLED_ASSETS.length;i++)if(ids.add(id(bundledUri(i))))stored.add(bundledGame(i));
        return stored;
    }
    private List<Game> allGames()throws Exception{return withBundled(read());}
    private static String readOptString(android.util.JsonReader r)throws IOException{
        android.util.JsonToken t=r.peek();
        if(t==android.util.JsonToken.NULL){r.nextNull();return "";}
        if(t==android.util.JsonToken.STRING)return r.nextString();
        if(t==android.util.JsonToken.NUMBER)return r.nextString();
        if(t==android.util.JsonToken.BOOLEAN)return String.valueOf(r.nextBoolean());
        r.skipValue();return "";
    }
    private static long readOptLong(android.util.JsonReader r,long fallback)throws IOException{
        android.util.JsonToken t=r.peek();
        if(t==android.util.JsonToken.NULL){r.nextNull();return fallback;}
        if(t==android.util.JsonToken.NUMBER)return r.nextLong();
        if(t==android.util.JsonToken.STRING){try{return Long.parseLong(r.nextString().trim());}catch(NumberFormatException ignored){return fallback;}}
        r.skipValue();return fallback;
    }
    private static boolean readOptBool(android.util.JsonReader r,boolean fallback)throws IOException{
        android.util.JsonToken t=r.peek();
        if(t==android.util.JsonToken.NULL){r.nextNull();return fallback;}
        if(t==android.util.JsonToken.BOOLEAN)return r.nextBoolean();
        if(t==android.util.JsonToken.STRING)return Boolean.parseBoolean(r.nextString().trim());
        r.skipValue();return fallback;
    }
    private static Cheat readCheat(android.util.JsonReader r)throws IOException{
        String code="",description="";boolean enabled=true;
        r.beginObject();
        while(r.hasNext()){
            String k=r.nextName();
            if("code".equals(k))code=readOptString(r);
            else if("description".equals(k))description=readOptString(r);
            else if("enabled".equals(k))enabled=readOptBool(r,true);
            else r.skipValue();
        }
        r.endObject();
        return new Cheat(code,description,enabled);
    }
    private static Game readGame(android.util.JsonReader r)throws IOException{
        Game g=new Game();
        g.id="";g.folder="";g.uri="";g.name="";g.platform="";g.art="";g.sha256="";g.customTitle="";g.available=true;
        List<Cheat> rawCheats=null;
        r.beginObject();
        while(r.hasNext()){
            String k=r.nextName();
            switch(k){
                case "id":g.id=readOptString(r);break;
                case "folder":g.folder=readOptString(r);break;
                case "uri":g.uri=readOptString(r);break;
                case "name":g.name=readOptString(r);break;
                case "platform":g.platform=readOptString(r);break;
                case "art":g.art=readOptString(r);break;
                case "sha256":g.sha256=readOptString(r);break;
                case "size":g.size=readOptLong(r,0L);break;
                case "played":g.played=readOptLong(r,0L);break;
                case "playTimeMs":g.playTimeMs=Math.max(0L,readOptLong(r,0L));break;
                case "favorite":g.favorite=readOptBool(r,false);break;
                case "available":g.available=readOptBool(r,true);break;
                case "customTitle":g.customTitle=readOptString(r);break;
                case "cheats":
                    if(r.peek()==android.util.JsonToken.BEGIN_ARRAY){
                        rawCheats=new ArrayList<>();
                        r.beginArray();
                        while(r.hasNext()){
                            if(r.peek()==android.util.JsonToken.BEGIN_OBJECT){
                                Cheat c=readCheat(r);
                                if(rawCheats.size()<RetroCheatPolicy.MAX_CHEATS_PER_GAME)rawCheats.add(c);
                            }else r.skipValue();
                        }
                        r.endArray();
                    }else r.skipValue();
                    break;
                default:r.skipValue();break;
            }
        }
        r.endObject();
        if(rawCheats!=null&&g.platform!=null){
            for(Cheat c:rawCheats){
                String norm=RetroCheatPolicy.normalize(g.platform,c.code);
                if(RetroCheatPolicy.isValid(g.platform,norm))g.cheats.add(new Cheat(norm,c.description,c.enabled));
            }
        }
        return g;
    }
    private List<Game> read()throws Exception{
        File base=file.getBaseFile();
        if(!base.exists()&&!new File(base+".bak").exists()){lastReadVersion=3;lastReadModified=0L;lastReadSize=0L;return new ArrayList<>();}
        List<Game> result=new ArrayList<>();
        int version=1;
        int rowCount=0;
        try(InputStream in=new BufferedInputStream(file.openRead(),32*1024);
            android.util.JsonReader r=new android.util.JsonReader(new InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8))){
            r.beginObject();
            while(r.hasNext()){
                String key=r.nextName();
                if("version".equals(key)){
                    version=(int)readOptLong(r,1L);
                }else if("games".equals(key)&&r.peek()==android.util.JsonToken.BEGIN_ARRAY){
                    r.beginArray();
                    while(r.hasNext()){
                        if(++rowCount>MAX_CACHED_GAMES)throw new IOException("Game index is too large");
                        if(r.peek()!=android.util.JsonToken.BEGIN_OBJECT){r.skipValue();continue;}
                        Game g=readGame(r);
                        if(g.uri==null||g.uri.isEmpty())continue;
                        String scheme=Uri.parse(g.uri).getScheme();
                        boolean validSource="content".equals(scheme)||bundledPath(g.uri)!=null||uploadedName(g.uri)!=null;
                        if(g.id.equals(id(g.uri))&&validSource&&RetroGamePolicy.isCompatiblePlatform(g.name,g.platform)){
                            // Auto-upgrade legacy cached PS1 entries whose folder/name clearly identifies PS2, PSP, DC, Saturn, GC, Wii, or Sega CD.
                            if("PlayStation".equals(g.platform)){
                                String hint=RetroGamePolicy.discPlatformHint(g.name,Uri.decode(g.uri));
                                if(hint!=null&&RetroEmulators.supports(app,hint))g.platform=hint;
                            }
                            result.add(g);
                        }
                    }
                    r.endArray();
                }else r.skipValue();
            }
            r.endObject();
        }
        lastReadVersion=version;
        lastReadModified=base.exists()?base.lastModified():0L;
        lastReadSize=base.exists()?base.length():0L;
        return result;
    }
    boolean needsDiscRescan(){
        File base=file.getBaseFile();
        if(lastReadVersion>=4&&base.exists()&&base.lastModified()==lastReadModified&&base.length()==lastReadSize)return false;
        try{
            return withCrossProcessLock(()->{
                if(!base.exists()&&!new File(base+".bak").exists()){lastReadVersion=4;return false;}
                int version=1;
                boolean hasDisc=false;
                try(InputStream in=new BufferedInputStream(file.openRead(),32*1024);
                    android.util.JsonReader r=new android.util.JsonReader(new InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8))){
                    r.beginObject();
                    while(r.hasNext()){
                        String key=r.nextName();
                        if("version".equals(key)){
                            version=(int)readOptLong(r,1L);
                            if(version>=4){lastReadVersion=version;lastReadModified=base.exists()?base.lastModified():0L;lastReadSize=base.exists()?base.length():0L;return false;}
                        }else if("games".equals(key)&&r.peek()==android.util.JsonToken.BEGIN_ARRAY){
                            r.beginArray();
                            while(r.hasNext()){
                                if(hasDisc){r.skipValue();continue;}
                                if(r.peek()!=android.util.JsonToken.BEGIN_OBJECT){r.skipValue();continue;}
                                r.beginObject();
                                while(r.hasNext()){
                                    String f=r.nextName();
                                    if("name".equals(f)){
                                        String e=RetroGamePolicy.extension(readOptString(r));
                                        if("iso".equals(e)||"cue".equals(e)||"bin".equals(e)||"m3u".equals(e)||"chd".equals(e))hasDisc=true;
                                    }else r.skipValue();
                                }
                                r.endObject();
                            }
                            r.endArray();
                        }else r.skipValue();
                    }
                    r.endObject();
                }
                lastReadVersion=version;
                lastReadModified=base.exists()?base.lastModified():0L;
                lastReadSize=base.exists()?base.length():0L;
                return version<4&&hasDisc;
            });
        }catch(Exception ignored){}
        return false;
    }
    private void write(List<Game> games)throws Exception{
        if(games.size()>MAX_CACHED_GAMES)throw new IOException("Game index is too large; remove a game folder before saving changes");
        JSONArray rows=new JSONArray();for(Game g:games)rows.put(g.json());byte[] data=new JSONObject().put("version",4).put("games",rows).toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(data.length>8*1024*1024)throw new IOException("Library metadata exceeds 8 MB; choose smaller folders");
        FileOutputStream out=null;try{out=file.startWrite();out.write(data);file.finishWrite(out);File base=file.getBaseFile();lastReadVersion=4;lastReadModified=base.exists()?base.lastModified():0L;lastReadSize=base.exists()?base.length():0L;}catch(Exception e){if(out!=null)file.failWrite(out);throw e;}
    }
    List<Game> games()throws Exception{return withCrossProcessLock(this::allGames);}
    Game get(String id)throws Exception{for(Game g:games())if(g.id.equals(id))return g;throw new IOException("Game is no longer in the library");}
    void rename(String id,String title)throws Exception{
        withCrossProcessLock(()->{
            List<Game> all=allGames();
            for(Game game:all)if(game.id.equals(id)){
                game.customTitle=title==null?"":title.trim();
                if(game.customTitle.length()>120)throw new IOException("Game title is too long");
                write(all);
                return null;
            }
            throw new IOException("Game is no longer in the library");
        });
    }
    void setCheats(String id,List<Cheat> cheats)throws Exception{
        if(cheats==null||cheats.size()>RetroCheatPolicy.MAX_CHEATS_PER_GAME)throw new IOException("A game can have up to "+RetroCheatPolicy.MAX_CHEATS_PER_GAME+" cheat codes");
        withCrossProcessLock(()->{
            List<Game> all=allGames();
            for(Game game:all)if(game.id.equals(id)){
                List<Cheat> clean=new ArrayList<>();Set<String> unique=new HashSet<>();
                for(Cheat cheat:cheats){
                    if(cheat==null)continue;
                    String code=RetroCheatPolicy.normalize(game.platform,cheat.code);
                    if(!RetroCheatPolicy.isValid(game.platform,code))throw new IOException("One or more cheat codes use an unsupported format");
                    if(!unique.add(code))continue;
                    String description=cheat.description==null?"":cheat.description.trim();
                    if(description.length()>100)description=description.substring(0,100);
                    clean.add(new Cheat(code,description,cheat.enabled));
                }
                game.cheats=clean;write(all);return null;
            }
            throw new IOException("Game is no longer in the library");
        });
    }
    private static AtomicFile customCover(Context context,Game game){
        return new AtomicFile(new File(context.getFilesDir(),"retro-cover-"+game.id+".png"));
    }
    static boolean hasCover(Context context,Game game){
        if(!game.art.isEmpty()||!bundledCover(game).isEmpty())return true;
        AtomicFile cover=customCover(context,game);
        return cover.getBaseFile().exists()||new File(cover.getBaseFile()+".bak").exists();
    }
    private static Bitmap decodeSampledCover(byte[] data) {
        if (data == null || data.length == 0) return null;
        android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || (long) bounds.outWidth * bounds.outHeight > 40_000_000L) return null;
        int sample = 1;
        while ((bounds.outWidth / sample) > 512 || (bounds.outHeight / sample) > 768) sample *= 2;
        android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
        opts.inSampleSize = sample;
        return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    static Bitmap loadCover(Context context,Game game){
        byte[] customBytes=null;
        AtomicFile coverFile=customCover(context,game);
        if(coverFile.getBaseFile().exists()||new File(coverFile.getBaseFile()+".bak").exists()){
            try(InputStream in=coverFile.openRead()){
                customBytes=limited(in,8*1024*1024);
            }catch(IOException ignored){}
        }
        if(customBytes!=null&&customBytes.length>0){Bitmap image=decodeSampledCover(customBytes);if(image!=null)return image;}
        if(!game.art.isEmpty())return RetroStationUI.decodeCover(context,game.art);
        String assetCover=bundledCover(game);
        if(!assetCover.isEmpty()){
            try(InputStream in=context.getAssets().open(assetCover)){
                Bitmap image=decodeSampledCover(limited(in,4*1024*1024));
                if(image!=null)return image;
            }catch(IOException ignored){}
        }
        return null;
    }
    void setCover(String id,Bitmap image)throws Exception{
        withCrossProcessLock(()->{
            Game found=null;
            for(Game g:allGames())if(g.id.equals(id)){found=g;break;}
            if(found==null)throw new IOException("Game is no longer in the library");
            AtomicFile cover=customCover(app,found);
            if(image==null){cover.delete();return null;}
            FileOutputStream out=cover.startWrite();
            try{
                Bitmap.CompressFormat format=Build.VERSION.SDK_INT>=30?Bitmap.CompressFormat.WEBP_LOSSY:Bitmap.CompressFormat.WEBP;
                if(!image.compress(format,90,out))throw new IOException("Could not save cover");
                cover.finishWrite(out);
            }catch(Exception failure){
                cover.failWrite(out);
                throw failure;
            }
            return null;
        });
    }
    void favorite(String id)throws Exception{withCrossProcessLock(()->{List<Game> all=allGames();for(Game g:all)if(g.id.equals(id))g.favorite=!g.favorite;write(all);return null;});}
    void played(String id)throws Exception{withCrossProcessLock(()->{List<Game> all=allGames();for(Game g:all)if(g.id.equals(id)){g.played=System.currentTimeMillis();g.available=true;}write(all);return null;});}
    void addPlayTime(String id,long deltaMs)throws Exception{
        if(id==null||deltaMs<1000L||deltaMs>86_400_000L)return;
        withCrossProcessLock(()->{
            List<Game> all=allGames();
            for(Game g:all)if(g.id.equals(id)){g.playTimeMs=Math.max(0L,g.playTimeMs)+deltaMs;write(all);return null;}
            return null;
        });
    }
    static String formatPlayTime(long ms){
        if(ms<60_000L)return ms<5_000L?"Unplayed":"< 1m";
        long mins=ms/60_000L;
        if(mins<60L)return mins+"m";
        long hrs=mins/60L;
        long rem=mins%60L;
        return rem==0L?(hrs+"h"):(hrs+"h "+rem+"m");
    }
    private void pruneOrphanCovers(List<Game> remaining,List<Game> removed){
        if(removed==null||removed.isEmpty())return;
        Set<String> keepIds=new HashSet<>();
        for(Game g:remaining)keepIds.add(g.id);
        for(Game g:removed)if(!keepIds.contains(g.id))customCover(app,g).delete();
    }
    int removeUnavailable()throws Exception{
        List<Game> snapshot=withCrossProcessLock(this::allGames);
        Set<String> missingIds=new HashSet<>();
        for(Game g:snapshot){
            if(isBundled(g))continue;
            File up=uploadedFile(g.uri);
            if(up!=null){if(!up.isFile())missingIds.add(g.id);continue;}
            try(android.os.ParcelFileDescriptor fd=app.getContentResolver().openFileDescriptor(Uri.parse(g.uri),"r")){
                if(fd==null)missingIds.add(g.id);
            }catch(Exception e){missingIds.add(g.id);}
        }
        if(missingIds.isEmpty())return 0;
        return withCrossProcessLock(()->{
            List<Game> all=allGames();int before=all.size();List<Game> removed=new ArrayList<>();
            Iterator<Game> it=all.iterator();
            while(it.hasNext()){
                Game g=it.next();
                if(missingIds.contains(g.id)){removed.add(g);it.remove();}
            }
            write(all);pruneOrphanCovers(all,removed);return before-all.size();
        });
    }
    void removeFolder(String folder)throws Exception{
        withCrossProcessLock(()->{
            List<Game> all=allGames();List<Game> removed=new ArrayList<>();
            for(Iterator<Game> it=all.iterator();it.hasNext();){Game g=it.next();if(!isBundled(g)&&folder.equals(g.folder)){removed.add(g);it.remove();}}
            write(all);pruneOrphanCovers(all,removed);return null;
        });
    }
    void clearMetadata()throws Exception{
        withCrossProcessLock(()->{
            List<Game> previous=allGames();
            write(new ArrayList<>());
            pruneOrphanCovers(Collections.emptyList(),previous);
            return null;
        });
    }
    String scan(List<String> folders,CancellationSignal cancel)throws Exception{
        // Commit a folder only after its complete scan. Failed/truncated scans preserve old entries.
        int scanned=0,failed=0;String issue="";
        for(String folder:folders){if(cancel!=null)cancel.throwIfCanceled();
            try{
                List<Game> found=scanFolder(folder,cancel);
                withCrossProcessLock(()->{List<Game> all=allGames();Map<String,Game> old=new HashMap<>();List<Game> removed=new ArrayList<>();for(Game g:all)old.put(g.id,g);for(Iterator<Game> it=all.iterator();it.hasNext();){Game g=it.next();if(folder.equals(g.folder)){removed.add(g);it.remove();}}
                    if(all.size()+found.size()>RetroGamePolicy.MAX_GAMES)throw new IOException("Library limit is 5,000 games; choose a smaller folder");
                    for(Game g:found){Game previous=old.get(g.id);if(previous!=null){g.favorite=previous.favorite;g.played=previous.played;g.playTimeMs=previous.playTimeMs;g.customTitle=previous.customTitle;if(previous.size==g.size)g.sha256=previous.sha256;g.cheats=new ArrayList<>();for(Cheat cheat:previous.cheats)g.cheats.add(new Cheat(cheat.code,cheat.description,cheat.enabled));}all.add(g);}write(all);pruneOrphanCovers(all,removed);return null;});
                scanned++;
            }catch(android.os.OperationCanceledException e){throw e;}catch(Exception e){failed++;issue=e.getMessage()==null?"Folder unavailable":e.getMessage();}
        }
        return "Refreshed "+scanned+" folder(s)"+(failed>0?" · "+failed+" kept unchanged: "+issue:"");
    }
    private static String normalizeRelPath(String baseDir,String ref){
        if(ref==null)return "";
        String trimmed=ref.replace('\\','/').trim();
        if(trimmed.isEmpty())return "";
        String combined=(baseDir==null||baseDir.isEmpty())?trimmed:baseDir+"/"+trimmed;
        String resolved=normalizeM3uPath(combined);
        return resolved==null?"":resolved.toLowerCase(Locale.ROOT);
    }
    private List<Game> scanFolder(String folder,CancellationSignal cancel)throws Exception{
        Uri tree=Uri.parse(folder);if(!"content".equals(tree.getScheme())||!DocumentsContract.isTreeUri(tree))throw new IOException("Choose a document folder");
        ContentResolver resolver=app.getContentResolver();ArrayDeque<String> pending=new ArrayDeque<>();Set<String> visited=new HashSet<>();
        Map<String,String> dirRelPaths=new HashMap<>();
        String rootDoc=DocumentsContract.getTreeDocumentId(tree);
        pending.add(rootDoc);dirRelPaths.put(rootDoc,"");
        List<Game> games=new ArrayList<>();List<ArtworkFile> artwork=new ArrayList<>();Map<String,String> parents=new HashMap<>();
        Map<String,String> gameRelPaths=new HashMap<>();
        Set<String> m3uOwnedPaths=new HashSet<>();
        int documents=0;
        String[] projection={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE};
        while(!pending.isEmpty()){
            cancel.throwIfCanceled();String parent=pending.removeFirst();if(!visited.add(parent))continue;
            String parentRel=dirRelPaths.containsKey(parent)?dirRelPaths.get(parent):"";
            List<Game> siblings=new ArrayList<>();
            Map<String,String> dirFiles=new HashMap<>();
            List<String[]> rawFiles=new ArrayList<>();
            try(Cursor c=resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree,parent),projection,null,null,null,cancel)){
                if(c==null)throw new IOException("Folder provider returned no listing");
                while(c.moveToNext()){
                    cancel.throwIfCanceled();if(++documents>RetroGamePolicy.MAX_DOCUMENTS)throw new IOException("Folder exceeds scan limit; select smaller folders");
                    String doc=c.getString(0),name=c.getString(1),mime=c.getString(2);if(doc==null||name==null)continue;
                    if(doc.length()>8192||name.length()>1024)throw new IOException("Provider returned an oversized document record");
                    if(DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)){
                        if(!dirRelPaths.containsKey(doc))dirRelPaths.put(doc,(parentRel.isEmpty()?"":parentRel+"/")+name.toLowerCase(Locale.ROOT));
                        pending.add(doc);continue;
                    }
                    String uri=DocumentsContract.buildDocumentUriUsingTree(tree,doc).toString();
                    if(RetroArtworkPolicy.isArtwork(name)){artwork.add(new ArtworkFile(name,parent,uri));continue;}
                    dirFiles.put(name.toLowerCase(Locale.ROOT),uri);
                    rawFiles.add(new String[]{name,uri,String.valueOf(c.isNull(3)?-1L:c.getLong(3))});
                }
            }
            Set<String> cueOwnedBins=new HashSet<>();
            Map<String,List<String>> cueRefsCache=new HashMap<>();
            for(String[] entry:rawFiles){
                String e=RetroGamePolicy.extension(entry[0]);
                if("cue".equals(e)){
                    List<String> refs=cueReferencedFiles(resolver,Uri.parse(entry[1]));
                    cueRefsCache.put(entry[1],refs);
                    for(String ref:refs){
                        String refLower=ref.toLowerCase(Locale.ROOT);
                        cueOwnedBins.add(refLower);
                        int slash=refLower.lastIndexOf('/');
                        if(slash>=0)cueOwnedBins.add(refLower.substring(slash+1));
                        String rel=normalizeRelPath(parentRel,ref);
                        if(!rel.isEmpty())cueOwnedBins.add(rel);
                    }
                }else if("m3u".equals(e)){
                    for(String rawRef:m3uRawEntries(resolver,Uri.parse(entry[1]))){
                        String rel=normalizeRelPath(parentRel,rawRef);
                        if(!rel.isEmpty())m3uOwnedPaths.add(rel);
                    }
                }
            }
            for(String[] entry:rawFiles){
                cancel.throwIfCanceled();
                String name=entry[0],uri=entry[1];
                String ext=RetroGamePolicy.extension(name);
                if("bin".equals(ext)&&(cueOwnedBins.contains(name.toLowerCase(Locale.ROOT))||cueOwnedBins.contains(normalizeRelPath(parentRel,name))))continue;
                String platform=RetroGamePolicy.platform(name);if(platform==null)continue;
                if("bin".equals(ext)){
                    String discHit=probeBinPlatform(resolver,Uri.parse(uri));
                    if("Genesis".equals(discHit)||"Sega CD".equals(discHit)||"PlayStation".equals(discHit)){
                        platform=discHit;
                    }else if(RetroGamePolicy.hasSegaCdHint(name,parentRel)){
                        platform="Sega CD";
                    }else{
                        continue;
                    }
                }
                if("zip".equals(ext)){
                    try(InputStream zipIn=resolver.openInputStream(Uri.parse(uri))){
                        String zipped=probeZipPlatformStrict(zipIn);
                        if(ZIP_INVALID.equals(zipped))continue;
                        if(zipped!=null)platform=zipped;
                    }catch(Exception unreadable){continue;}
                }else if("cue".equals(ext)){
                    List<String> cachedRefs=cueRefsCache.get(uri);
                    platform=detectCuePlatform(resolver,cachedRefs!=null?cachedRefs:cueReferencedFiles(resolver,Uri.parse(uri)),dirFiles,name,parentRel);
                }else if("chd".equals(ext)||"iso".equals(ext)){
                    // Folder/filename hints override generic ISO-9660 "PLAYSTATION" headers because PS2 & PSP discs share that volume identifier.
                    String hint=RetroGamePolicy.discPlatformHint(name,parentRel);
                    String hit=probeDiscHeader(resolver,Uri.parse(uri));
                    if(hit!=null){
                        platform=("PlayStation".equals(hit)&&hint!=null)?hint:hit;
                    }else if(hint!=null){
                        platform=hint;
                    }
                }else if("m3u".equals(ext)){
                    String hint=RetroGamePolicy.discPlatformHint(name,parentRel);
                    if(hint!=null)platform=hint;
                }
                if("PlayStation".equals(platform)&&isUnsupportedDiscFolder(parentRel))continue;
                if(!RetroEmulators.supports(app,platform))continue;
                Game g=new Game();g.folder=folder;g.uri=uri;g.id=id(uri);g.name=name;g.platform=platform;
                try{g.size=Long.parseLong(entry[2]);}catch(NumberFormatException e){g.size=-1L;}
                siblings.add(g);
                gameRelPaths.put(g.id,normalizeRelPath(parentRel,name));
                if(games.size()+siblings.size()>RetroGamePolicy.MAX_GAMES)throw new IOException("Folder exceeds 5,000 games");
            }
            for(Game g:siblings){games.add(g);parents.put(g.id,parent);}
        }
        if(!m3uOwnedPaths.isEmpty()){
            for(Iterator<Game> it=games.iterator();it.hasNext();){
                Game g=it.next();
                String ext=RetroGamePolicy.extension(g.name);
                if(("chd".equals(ext)||"cue".equals(ext)||"bin".equals(ext))&&m3uOwnedPaths.contains(gameRelPaths.get(g.id)))it.remove();
            }
        }
        Map<String,List<ArtworkFile>> artworkByBase=new HashMap<>();
        for(ArtworkFile candidate:artwork){
            String key=candidate.keys.base;if(key.isEmpty())continue;
            List<ArtworkFile> bucket=artworkByBase.get(key);
            if(bucket==null){bucket=new ArrayList<>();artworkByBase.put(key,bucket);}
            bucket.add(candidate);
        }
        for(Game g:games)g.art=findArtwork(g,parents.get(g.id),artworkByBase);
        return games;
    }
    static List<String> cueReferencedFiles(ContentResolver resolver,Uri cueUri){
        List<String> files=new ArrayList<>();
        try(InputStream in=resolver.openInputStream(cueUri)){
            if(in==null)return files;
            String text=new String(limited(in,256*1024),java.nio.charset.StandardCharsets.ISO_8859_1);
            java.util.regex.Matcher m=CUE_FILE_PATTERN.matcher(text);
            while(m.find()){
                String ref=m.group(1)!=null?m.group(1):m.group(2);
                String norm=normalizeM3uPath(ref);
                if(norm!=null&&!norm.isEmpty())files.add(norm);
            }
        }catch(Exception ignored){}
        return files;
    }
    static List<String> m3uReferencedFiles(ContentResolver resolver,Uri m3uUri){
        List<String> files=new ArrayList<>();
        for(String line:m3uRawEntries(resolver,m3uUri)){
            String rel=normalizeM3uPath(line);
            if(rel!=null&&!rel.isEmpty())files.add(rel);
        }
        return files;
    }
    private static String normalizeM3uPath(String raw){
        if(raw==null)return null;
        String[] parts=raw.replace('\\','/').trim().split("/");
        List<String> out=new ArrayList<>();
        for(String part:parts){
            String seg=part.trim();
            if(seg.isEmpty()||".".equals(seg))continue;
            if("..".equals(seg)){
                if(out.isEmpty())return null;
                out.remove(out.size()-1);
                continue;
            }
            out.add(seg);
        }
        StringBuilder sb=new StringBuilder();
        for(int i=0;i<out.size();i++){if(i>0)sb.append('/');sb.append(out.get(i));}
        return sb.toString();
    }
    private static List<String> m3uRawEntries(ContentResolver resolver,Uri m3uUri){
        List<String> files=new ArrayList<>();
        try(InputStream in=resolver.openInputStream(m3uUri)){
            if(in==null)return files;
            String text=new String(limited(in,256*1024),java.nio.charset.StandardCharsets.UTF_8);
            for(String rawLine:text.split("\\r?\\n")){
                String line=rawLine.trim();
                if(line.isEmpty()||line.startsWith("#"))continue;
                files.add(line);
            }
        }catch(Exception ignored){}
        return files;
    }
    private static String probeDiscHeader(ContentResolver resolver,Uri uri){
        byte[] buf=new byte[65536];int read=0;
        try(InputStream in=resolver.openInputStream(uri)){
            if(in==null)return null;
            int n;while(read<buf.length&&(n=in.read(buf,read,buf.length-read))>0)read+=n;
        }catch(Exception ignored){return null;}
        return probeDiscHeaderBytes(buf,read);
    }
    private static String probeDiscHeaderBytes(byte[] buf,int read){
        if(read<=0)return null;
        if(read>=0x20){
            if((buf[0x18]&0xFF)==0x5D&&(buf[0x19]&0xFF)==0x1C&&(buf[0x1A]&0xFF)==0x9E&&(buf[0x1B]&0xFF)==0xA3)return "Wii";
            if((buf[0x1C]&0xFF)==0xC2&&(buf[0x1D]&0xFF)==0x33&&(buf[0x1E]&0xFF)==0x9F&&(buf[0x1F]&0xFF)==0x3D)return "GameCube";
        }
        String text=new String(buf,0,read,java.nio.charset.StandardCharsets.ISO_8859_1);
        if(text.contains("SEGADISCSYSTEM")||text.contains("SEGABOOTDISC")||text.contains("SEGA MEGA-CD"))return "Sega CD";
        if(text.contains("SEGA SEGAKATANA"))return "Dreamcast";
        if(text.contains("SEGA SEGASATURN"))return "Saturn";
        if(text.contains("PSP GAME")||text.contains("UMD_DATA"))return "PSP";
        if(text.contains("BOOT2")&&text.contains("cdrom0"))return "PS2";
        if(text.contains("PLAYSTATION")||text.contains("BOOT = cdrom"))return "PlayStation";
        return null;
    }
    private static boolean isUnsupportedDiscFolder(String parentRel){
        if(parentRel==null||parentRel.isEmpty())return false;
        for(String seg:parentRel.toLowerCase(Locale.ROOT).split("/")){
            if(seg.equals("3do")||seg.equals("jaguar")||seg.equals("atari jaguar")
                    ||seg.equals("pc-fx")||seg.equals("pcfx"))return true;
        }
        return false;
    }
    private static final String ZIP_INVALID="\0INVALID";
    private static String probeZipPlatformStrict(InputStream in){
        if(in==null)return ZIP_INVALID;
        try{
            java.io.BufferedInputStream bis=new java.io.BufferedInputStream(in);
            bis.mark(4);
            byte[] magic=new byte[4];
            int n=bis.read(magic);
            if(n<4||magic[0]!='P'||magic[1]!='K')return ZIP_INVALID;
            bis.reset();
            return RetroGamePolicy.probeConsoleZipPlatform(bis);
        }catch(Exception ignored){return ZIP_INVALID;}
    }
    private static String detectCuePlatform(ContentResolver resolver,List<String> refs,Map<String,String> dirFiles,String cueName,String parentRel){
        String hint=RetroGamePolicy.discPlatformHint(cueName,parentRel);
        for(String ref:refs){
            String lower=ref.toLowerCase(Locale.ROOT);
            String sibling=dirFiles.get(lower);
            if(sibling==null){
                int slash=lower.lastIndexOf('/');
                if(slash>=0)sibling=dirFiles.get(lower.substring(slash+1));
            }
            if(sibling!=null){
                String hit=probeDiscHeader(resolver,Uri.parse(sibling));
                if(hit!=null)return ("PlayStation".equals(hit)&&hint!=null)?hint:hit;
            }
        }
        if(hint!=null)return hint;
        return "PlayStation";
    }
    private static String probeBinPlatform(ContentResolver resolver,Uri uri){
        int bufLen=Math.max(65536,RetroChdStaging.BIN_PROBE_BYTES);
        byte[] buf=new byte[bufLen];
        int read=0;
        try(InputStream in=resolver.openInputStream(uri)){
            if(in==null)return null;
            int n;while(read<buf.length&&(n=in.read(buf,read,buf.length-read))>0)read+=n;
            if(RetroGamePolicy.isGenesisBinBytes(buf,read))return "Genesis";
            String probe=probeDiscHeaderBytes(buf,read);
            if("Sega CD".equals(probe))return "Sega CD";
            if(read>=RetroChdStaging.BIN_PROBE_BYTES&&RetroChdStaging.binSectorSize(buf)!=0&&(probe==null||"PlayStation".equals(probe)))return "PlayStation";
            return null;
        }catch(IOException|RuntimeException unavailable){return null;}
    }
    private static String probeLocalDiscHeader(File discFile){
        int bufLen=Math.max(65536,RetroChdStaging.BIN_PROBE_BYTES);
        byte[] buf=new byte[bufLen];
        int read=0;
        try(InputStream in=new FileInputStream(discFile)){
            int n;while(read<buf.length&&(n=in.read(buf,read,buf.length-read))>0)read+=n;
            return probeDiscHeaderBytes(buf,read);
        }catch(Exception ignored){return null;}
    }
    private static String findArtwork(Game game,String parent,Map<String,List<ArtworkFile>> artworkByBase){
        RetroArtworkPolicy.MatchKeys gameKeys=RetroArtworkPolicy.gameKeys(game.name);
        List<ArtworkFile> candidates=artworkByBase.get(gameKeys.base);if(candidates==null)return "";
        int best=-1;String match="";boolean ambiguous=false;
        for(ArtworkFile candidate:candidates){
            int score=RetroArtworkPolicy.score(gameKeys,candidate.keys);if(score==0)continue;
            if(parent!=null&&parent.equals(candidate.parent))score+=1000;
            if(score>best){best=score;match=candidate.uri;ambiguous=false;}
            else if(score==best&&!match.equals(candidate.uri))ambiguous=true;
        }
        return ambiguous?"":match;
    }
    String romHash(Game game)throws Exception{
        if(game.sha256!=null&&!game.sha256.isEmpty())return game.sha256;
        String computed=hash(rom(game));
        game.sha256=computed;
        withCrossProcessLock(()->{
            List<Game> all=allGames();
            boolean changed=false;
            for(Game item:all)if(item.id.equals(game.id)&&!computed.equals(item.sha256)){item.sha256=computed;changed=true;}
            if(changed)write(all);
            return null;
        });
        return computed;
    }
    static final class RomPayload{
        final byte[] bytes;
        final String extension;
        RomPayload(byte[] bytes,String extension){
            this.bytes=bytes;
            this.extension=extension;
        }
    }
    Game importUploadedRom(String rawName,File stagedFile,long byteLength,String precomputedSha256)throws Exception{
        if(rawName==null||stagedFile==null||!stagedFile.isFile()||byteLength<16||byteLength>RetroGamePolicy.MAX_ROM_BYTES)throw new IOException("Unsupported ROM size");
        String baseName=new File(rawName.replace('\\','/')).getName();
        String safe=SAFE_NAME_SANITIZE.matcher(baseName).replaceAll("_").trim();
        while(safe.contains(".."))safe=safe.replace("..","_");
        if(!safe.equals(baseName.trim())){
            String tag=hash(baseName.getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0,8);
            int dot=safe.lastIndexOf('.');
            safe=dot>0?(safe.substring(0,dot)+"-"+tag+safe.substring(dot)):(safe+"-"+tag);
        }
        final String safeName=safe;
        String platform=RetroGamePolicy.platform(safeName);
        String ext=RetroGamePolicy.extension(safeName);
        boolean isZip="zip".equals(ext);
        if(isZip){
            try(InputStream zipIn=new FileInputStream(stagedFile)){
                String zipped=probeZipPlatformStrict(zipIn);
                if(ZIP_INVALID.equals(zipped))throw new IOException("Invalid or corrupted zip archive");
                if(zipped!=null)platform=zipped;
            }
        }else if("bin".equals(ext)||"chd".equals(ext)||"cue".equals(ext)||"m3u".equals(ext)){
            String discHit="bin".equals(ext)||"chd".equals(ext)?probeLocalDiscHeader(stagedFile):null;
            if(discHit!=null)platform=discHit;
            else if("bin".equals(ext)){
                byte[] peek=new byte[512];int read=0;
                try(InputStream in=new FileInputStream(stagedFile)){int n;while(read<peek.length&&(n=in.read(peek,read,peek.length-read))>0)read+=n;}
                if(RetroGamePolicy.isGenesisBinBytes(peek,read))platform="Genesis";
            }
            if("PlayStation".equals(platform)&&RetroGamePolicy.hasSegaCdHint(safeName,""))platform="Sega CD";
        }
        if(platform==null||"PlayStation".equals(platform)||!RetroEmulators.supports(app,platform))throw new IOException("Unsupported game format");
        if("NES".equals(platform)){
            validateNesStagedFile(stagedFile,isZip);
        }
        String computedHash=precomputedSha256;
        if(computedHash==null||computedHash.isEmpty()){
            MessageDigest md=SHA256.get();md.reset();
            byte[] buf=new byte[32*1024];
            try(InputStream in=new FileInputStream(stagedFile)){
                int n;while((n=in.read(buf))!=-1)md.update(buf,0,n);
            }
            computedHash=sha256Hex(md.digest());
        }
        File dir=new File(app.getFilesDir(),"retro-uploads");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("ROM upload storage unavailable");
        Game game=new Game();
        game.folder="Phone Uploads";
        game.uri=UPLOADED_URI_PREFIX+safeName;
        game.id=id(game.uri);
        game.name=safeName;
        game.platform=platform;
        game.size=byteLength;
        game.sha256=computedHash;
        game.available=true;
        return withCrossProcessLock(()->{
            File target=new File(dir,safeName);
            File tmp=new File(dir,"."+safeName+"."+Thread.currentThread().getId()+"."+System.currentTimeMillis()+".tmp");
            if(!stagedFile.renameTo(tmp)){
                try(InputStream in=new FileInputStream(stagedFile);FileOutputStream out=new FileOutputStream(tmp)){
                    byte[] buf=new byte[32*1024];int n;
                    while((n=in.read(buf))!=-1)out.write(buf,0,n);
                    out.getFD().sync();
                }catch(IOException copyError){tmp.delete();throw copyError;}
            }else{
                try(FileOutputStream syncOut=new FileOutputStream(tmp,true)){
                    syncOut.getFD().sync();
                }catch(IOException ignored){}
            }
            if(!tmp.renameTo(target)){
                File backup=null;
                if(target.exists()){
                    backup=new File(dir,"."+safeName+".bak."+System.currentTimeMillis());
                    if(!target.renameTo(backup)){tmp.delete();throw new IOException("Could not replace uploaded game");}
                }
                if(!tmp.renameTo(target)){
                    if(backup!=null&&backup.exists())backup.renameTo(target);
                    tmp.delete();
                    throw new IOException("Could not save uploaded game");
                }
                if(backup!=null&&backup.exists())backup.delete();
            }
            List<Game> all=allGames();
            for(Iterator<Game> it=all.iterator();it.hasNext();){
                Game previous=it.next();
                if(game.id.equals(previous.id)){
                    game.favorite=previous.favorite;
                    game.played=previous.played;
                    game.playTimeMs=previous.playTimeMs;
                    game.customTitle=previous.customTitle;
                    game.cheats=new ArrayList<>();
                    for(Cheat cheat:previous.cheats)game.cheats.add(new Cheat(cheat.code,cheat.description,cheat.enabled));
                    it.remove();
                }
            }
            all.add(game);
            write(all);
            return game;
        });
    }
    private static void validateNesStagedFile(File stagedFile,boolean isZip)throws IOException{
        if(!isZip){
            byte[] header=new byte[16];int read=0;
            try(InputStream in=new FileInputStream(stagedFile)){int n;while(read<16&&(n=in.read(header,read,16-read))>0)read+=n;}
            if(read<16)throw new IOException("Not a valid iNES, NES 2.0, UNIF, or FDS game");
            RetroGamePolicy.validateNesImage(header);
            return;
        }
        byte[] bestHeader=null;
        int bestScore=Integer.MIN_VALUE;
        int entryCount=0;
        try(java.util.zip.ZipInputStream zis=new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(new FileInputStream(stagedFile)))){
            java.util.zip.ZipEntry entry;
            while((entry=zis.getNextEntry())!=null){
                if(++entryCount>256)throw new IOException("Zip archive contains too many entries");
                if(entry.isDirectory())continue;
                String entryName=entry.getName();
                String entryExt=entryName==null?"":RetroGamePolicy.extension(entryName);
                if(!"zip".equals(entryExt)&&RetroGamePolicy.isCompatiblePlatform(entryName,"NES")){
                    int score=zipEntryScore(entryName);
                    if(bestHeader==null||score>bestScore){
                        byte[] header=new byte[16];int read=0,n;
                        while(read<16&&(n=zis.read(header,read,16-read))>0)read+=n;
                        if(read>=16){bestHeader=header;bestScore=score;}
                    }
                }
            }
        }
        if(bestHeader!=null){RetroGamePolicy.validateNesImage(bestHeader);return;}
        throw new IOException("No supported NES ROM found inside zip");
    }
    byte[] rom(Game game)throws Exception{
        return loadRom(game).bytes;
    }
    RomPayload loadRom(Game game)throws Exception{
        String bundled=bundledPath(game.uri);
        File uploaded=uploadedFile(game.uri);
        String ext=RetroGamePolicy.extension(game.name);
        boolean unzipConsole="zip".equals(ext)&&!RetroEmulators.isArcadePlatform(game.platform);
        byte[] data;
        try(InputStream in=bundled!=null?app.getAssets().open(bundled):uploaded!=null?new FileInputStream(uploaded):app.getContentResolver().openInputStream(Uri.parse(game.uri))){
            if(in==null)throw new IOException("Game file unavailable");
            if(unzipConsole){
                RomPayload inner=extractZippedConsoleRomPayload(in,game.platform);
                data=inner.bytes;
                if(!inner.extension.isEmpty())ext=inner.extension;
            }else{
                data=limited(in,RetroGamePolicy.MAX_ROM_BYTES);
            }
        }
        if("NES".equals(game.platform))data=RetroGamePolicy.validateNesImage(data);
        return new RomPayload(data,ext);
    }
    private static int zipEntryScore(String entryName){
        String lower=entryName==null?"":entryName.toLowerCase(Locale.ROOT);
        int score=0;
        if(lower.contains("(usa)")||lower.contains("(u)"))score+=30;
        else if(lower.contains("(world)")||lower.contains("(w)"))score+=25;
        else if(lower.contains("(europe)")||lower.contains("(e)"))score+=18;
        if(lower.contains("[!]"))score+=20;
        if(lower.contains("[b")||lower.contains("[h")||lower.contains("[t")||lower.contains("[o"))score-=40;
        if(lower.contains("(beta)")||lower.contains("(proto)")||lower.contains("(demo)"))score-=25;
        return score;
    }
    private static RomPayload extractZippedConsoleRomPayload(InputStream source,String platform)throws IOException{
        byte[] extracted=null;
        String extractedExt="";
        int bestScore=Integer.MIN_VALUE;
        int entryCount=0;
        try(java.util.zip.ZipInputStream zis=new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(source,16384))){
            java.util.zip.ZipEntry entry;
            while((entry=zis.getNextEntry())!=null){
                if(++entryCount>256)throw new IOException("Zip archive contains too many entries");
                if(entry.isDirectory())continue;
                String entryName=entry.getName();
                String entryExt=entryName==null?"":RetroGamePolicy.extension(entryName);
                if(!"zip".equals(entryExt)&&RetroGamePolicy.isCompatiblePlatform(entryName,platform)){
                    int score=zipEntryScore(entryName);
                    if(extracted==null||score>bestScore){
                        byte[] candidate=limited(zis,RetroGamePolicy.MAX_ROM_BYTES);
                        if(candidate.length>0){
                            extracted=candidate;
                            extractedExt=entryExt;
                            bestScore=score;
                        }
                    }
                }
            }
        }
        if(extracted==null||extracted.length==0)throw new IOException("No supported "+platform+" ROM found inside zip");
        return new RomPayload(extracted,extractedExt);
    }
    static byte[] limited(InputStream in,int max)throws IOException{ByteArrayOutputStream out=new ByteArrayOutputStream(Math.min(Math.max(max,32),16384));byte[] b=new byte[16384];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("File exceeds the supported size");out.write(b,0,n);}return out.toByteArray();}
}
