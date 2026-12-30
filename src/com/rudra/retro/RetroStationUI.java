package com.rudra.retro;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Optional Gaming library with a virtualized cover shelf and bounded asynchronous artwork loading. */
final class RetroStationUI {
    static final int FOLDER_REQUEST=18420;
    private static final int COVER_REQUEST=18421;
    private static final int CHT_REQUEST=18422;
    private static final int BIOS_REQUEST=18423;
    private static volatile RetroStationUI foreground;
    static boolean phonePickerReady(){return foreground!=null;}
    private final Activity host;private final Runnable changed;private final RetroLibrary library;
    private final android.content.SharedPreferences prefs;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();private final Handler ui=new Handler(Looper.getMainLooper());
    private static final class CoverTask implements Runnable {
        final String id;private final Runnable body;
        CoverTask(String id,Runnable body){this.id=id;this.body=body;}
        @Override public void run(){body.run();}
    }
    private static final long CATALOG_POSITIVE_TTL_MS=30L*60_000L;
    private static final long CATALOG_NEGATIVE_TTL_MS=60_000L;
    private static final class CatalogEntry{
        final List<String> files;
        final long expiresAtMs;
        CatalogEntry(List<String> files,long expiresAtMs){this.files=files;this.expiresAtMs=expiresAtMs;}
    }
    private static final Map<String,CatalogEntry> BOXART_CATALOG_CACHE=new ConcurrentHashMap<>();
    private static final Map<String,CatalogEntry> CHEAT_CATALOG_CACHE=new ConcurrentHashMap<>();
    private static volatile List<RetroLibrary.Game> cachedLibraryGames;
    static int cachedGameCount(){List<RetroLibrary.Game> list=cachedLibraryGames;return list==null?0:list.size();}
    private static volatile long cachedLibraryStamp=-1L;
    private static void invalidateLibraryCache(){cachedLibraryGames=null;cachedLibraryStamp=-1L;}
    private void cacheLibrarySnapshot(List<RetroLibrary.Game> list){
        cachedLibraryGames=list==null?null:Collections.unmodifiableList(new ArrayList<>(list));
        cachedLibraryStamp=library.indexStamp();
    }
    private boolean runWorker(Runnable task){
        if(closed)return false;
        try{worker.execute(task);return true;}
        catch(RejectedExecutionException ignored){return false;}
    }
    // Parallel bounded pool so shelf box art loads 3x faster without blocking UI or ROM launch.
    private final ThreadPoolExecutor artworkWorker=createArtworkWorker();
    private static ThreadPoolExecutor createArtworkWorker(){
        ThreadPoolExecutor exec=new ThreadPoolExecutor(3,3,20L,TimeUnit.SECONDS,
                new ArrayBlockingQueue<Runnable>(24),r->{
                    Thread t=new Thread(r,"DetoxRetroArt");
                    t.setDaemon(true);
                    return t;
                });
        exec.allowCoreThreadTimeOut(true);
        return exec;
    }
    // Covers are decoded at up to 360x540; cap at 8 MB so a 2 GB TV never retains bloated cover bitmaps.
    private final android.util.LruCache<String,Bitmap> art=new android.util.LruCache<String,Bitmap>(8*1024){
        @Override protected int sizeOf(String key,Bitmap value){return Math.max(1,value.getByteCount()/1024);}
    };
    private final android.util.LruCache<String,Integer> artAccents=new android.util.LruCache<>(64);
    private int artRevision;
    private final Set<String> artPending=new HashSet<>();private CancellationSignal cancel=new CancellationSignal();
    private final Set<String> missingCovers=new HashSet<>();
    private static volatile boolean autoArtScraping;
    private TextView autoArtPill;
    private View topAmbientGlow;
    private Bitmap cachedBrandMark;
    private int lastTopGlowAccent;
    private final java.util.Random quickPickRandom=new java.util.Random();
    private List<RetroLibrary.Game> lastShownGames;
    private int lastConfigOrientation=-1;
    private AlertDialog dialog,libraryDialog;private PopupWindow optionsPopup,activeDropdown;private View optionsSurface;private float optionsPivotX,optionsPivotY;private boolean optionsRestoreFocus,optionsDismissing;
    private boolean closed,resumed,returnToLibrary,busy;private int generation,sortMode;private String filter="All",focusId="",query="";
    private RetroShelfView gameList;
    private android.widget.GridView activeGridView;
    private GameShelfAdapter activeGridAdapter;
    private ImageView selectedCover,ambientBackdrop;
    private TextView selectedCoverBack;
    private final java.util.List<android.graphics.Bitmap> activeSnaps=new java.util.ArrayList<>();
    private int activeSnapIdx;
    private boolean snapBitmapShown;
    private String activeSnapGameId;
    private Runnable snapStartRunnable,snapTickRunnable;
    private Runnable rouletteRunnable;
    private boolean rouletteSpinning;
    private boolean coverFlipped;
    private FrameLayout selectedCoverFrame;
    private CoverFoilDrawable selectedCoverFoil;
    private FrameLayout selectedDetailSurface;
    private RetroStationTerrainView terrainView;
    private XmbSilkWaveView silkWaveView;
    private TextView themeQuickPill,activeSystemButton,activePlayButton;
    private VoltageButtonDrawable playVoltageDrawable;
    private final List<TextView> themedButtons=new ArrayList<>();
    private TextView selectedPlayAction,selectedSystemBadge,selectedFavBadge;
    private RetroLibrary.Game selectedGame;
    private int selectedResumeSlot=-1,lastAppliedAccent=0,lastSyncedTheme=-1;
    private Runnable selectedSaveCheck,lastSaveCheck,ambientBackdropPending,artworkTonePending;private int selectedSaveCheckRevision,lastSaveCheckRevision;
    private boolean launchPending, focusControllerOnReturn, searchExpanded, focusSearchOnShow, foldersOpenedFromLibrary;
    private String coverGameId;
    private Runnable coverResult;
    private RetroLibrary.Game pendingCheatGame;
    private String pendingBiosPlatform;
    private boolean pendingBiosReturnToOverview;
    private Runnable cheatImportResult;
    private PhoneCompanionServer ownedPairingServer;
    private volatile String cachedLastPlayedTitle;
    private volatile RetroLibrary.Game cachedLastPlayedGame;
    private RetroSettingsPanel settingsPanel;
    RetroStationUI(Activity host,Runnable changed){this.host=host;this.changed=changed;library=new RetroLibrary(host);prefs=host.getSharedPreferences("detox_retro",0);refreshLastPlayedAsync();}
    private void refreshLastPlayedAsync(){
        runWorker(()->{
            try{
                List<RetroLibrary.Game> loaded=library.games();
                cacheLibrarySnapshot(loaded);
                updateLastPlayedCache(loaded);
                if(changed!=null)ui.post(changed);
            }catch(Exception ignored){}
        });
    }
    private void updateLastPlayedCache(List<RetroLibrary.Game> all){
        RetroLibrary.Game best=null;
        if(all!=null)for(RetroLibrary.Game g:all)if(g.available&&g.played>0&&(best==null||g.played>best.played))best=g;
        cachedLastPlayedGame=best;
        cachedLastPlayedTitle=best==null?null:best.title();
        if(cachedLastPlayedTitle!=null)prefs.edit().putString("lastPlayedTitle",cachedLastPlayedTitle).apply();
    }
    boolean enabled(){return prefs.getBoolean("enabled",false);}
    private int dp(int n){return Math.round(n*host.getResources().getDisplayMetrics().density);}
    private boolean isTouchMobile(){
        android.app.UiModeManager um=(android.app.UiModeManager)host.getSystemService(Context.UI_MODE_SERVICE);
        boolean tv=um!=null&&um.getCurrentModeType()==android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        return !tv&&host.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN);
    }
    private int[] safeDisplayInsets(){
        int[] out=new int[4];
        if(Build.VERSION.SDK_INT>=28&&host.getWindow()!=null&&host.getWindow().getDecorView()!=null){
            WindowInsets wi=host.getWindow().getDecorView().getRootWindowInsets();
            android.view.DisplayCutout cutout=wi!=null?wi.getDisplayCutout():null;
            if(cutout!=null){
                out[0]=cutout.getSafeInsetLeft();
                out[1]=cutout.getSafeInsetTop();
                out[2]=cutout.getSafeInsetRight();
                out[3]=cutout.getSafeInsetBottom();
            }
        }
        return out;
    }
    void resume(){
        resumed=true;
        foreground=this;
        try{
            File dirtyCover=new File(host.getFilesDir(),"retro_cover_dirty");
            if(dirtyCover.exists()){
                dirtyCover.delete();
                invalidateCovers();
            }
        }catch(Exception ignored){}
        handleCoverResult();
        handleCheatImportResult();
        if(cachedLibraryGames==null)refreshLastPlayedAsync();
        if(returnToLibrary&&enabled()){returnToLibrary=false;show();}
    }
    static void notifyLibraryChanged(String coverGameId){
        RetroStationUI station=foreground;
        if(station==null)return;
        station.ui.post(()->{
            if(station.closed)return;
            if(coverGameId!=null&&!coverGameId.isEmpty()){
                station.artRevision++;
                station.art.remove(coverGameId);
                station.artAccents.remove(coverGameId);
                station.artPending.clear();
                station.missingCovers.remove(coverGameId);
            }else{
                invalidateLibraryCache();
                station.refreshLastPlayedAsync();
            }
            if(station.resumed&&station.dialog!=null&&station.dialog==station.libraryDialog&&station.dialog.isShowing()&&!station.busy&&station.enabled()){
                station.show();
            }
        });
    }
    private void handleCoverResult(){
        if(!resumed||closed||coverResult==null)return;
        Runnable result=coverResult;
        coverResult=null;
        result.run();
    }
    private void handleCheatImportResult(){
        if(!resumed||closed||cheatImportResult==null)return;
        Runnable result=cheatImportResult;
        cheatImportResult=null;
        result.run();
    }
    static File snapDir(android.content.Context context,String gameId){
        String safe=gameId==null?"unknown":gameId.replaceAll("[^A-Za-z0-9._-]","_");
        if(safe.length()>64)safe=safe.substring(0,64);
        return new File(new File(context.getFilesDir(),"retro-snaps"),safe);
    }

    private void stopLiveSnapPreview(){
        if(snapStartRunnable!=null){ui.removeCallbacks(snapStartRunnable);snapStartRunnable=null;}
        if(snapTickRunnable!=null){ui.removeCallbacks(snapTickRunnable);snapTickRunnable=null;}
        String prevId=activeSnapGameId;
        activeSnapGameId=null;
        activeSnapIdx=0;
        if(!activeSnaps.isEmpty()){
            if(snapBitmapShown&&selectedCover!=null){
                selectedCover.setImageDrawable(null);
                if(prevId!=null){
                    Bitmap cached=art.get(prevId);
                    if(cached!=null&&!cached.isRecycled())setRoundedCover(selectedCover,cached,dp(8));
                    else if(selectedGame!=null&&prevId.equals(selectedGame.id))selectedCover.setImageDrawable(new CartridgeCover(selectedGame.platform,selectedGame.title()));
                }
            }
            snapBitmapShown=false;
            // Drop references without synchronous recycle() so HWUI never renders a recycled frame mid-swap.
            activeSnaps.clear();
        }else{
            snapBitmapShown=false;
        }
    }

    private void scheduleLiveSnapPreview(final RetroLibrary.Game game){
        stopLiveSnapPreview();
        if(game==null||selectedCover==null||coverFlipped||isTouchMobile()||DetoxSmartEngine.isLowRamDevice(host))return;
        final String targetId=game.id;
        activeSnapGameId=targetId;
        snapStartRunnable=()->{
            if(closed||!resumed||!targetId.equals(activeSnapGameId)||selectedCover==null||coverFlipped)return;
            try{
                artworkWorker.execute(()->{
                    File dir=snapDir(host,targetId);
                    if(!dir.isDirectory())return;
                    java.util.List<android.graphics.Bitmap> loaded=new java.util.ArrayList<>();
                    for(int i=0;i<6;i++){
                        File f=new File(dir,"frame_"+i+".jpg");
                        if(!f.isFile())continue;
                        try{
                            String path=f.getAbsolutePath();
                            BitmapFactory.Options bounds=new BitmapFactory.Options();
                            bounds.inJustDecodeBounds=true;
                            BitmapFactory.decodeFile(path,bounds);
                            if(bounds.outWidth<=0||bounds.outHeight<=0||(long)bounds.outWidth*bounds.outHeight>40000000L)continue;
                            int sample=1;
                            while(bounds.outWidth/sample>360||bounds.outHeight/sample>540)sample*=2;
                            BitmapFactory.Options opts=new BitmapFactory.Options();
                            opts.inSampleSize=sample;
                            opts.inPreferredConfig=Bitmap.Config.ARGB_8888;
                            android.graphics.Bitmap bmp=BitmapFactory.decodeFile(path,opts);
                            if(bmp!=null)loaded.add(bmp);
                        }catch(Exception ignored){}
                    }
                    if(loaded.size()<2){
                        for(android.graphics.Bitmap b:loaded)if(!b.isRecycled())b.recycle();
                        return;
                    }
                    ui.post(()->{
                        if(closed||!resumed||!targetId.equals(activeSnapGameId)||selectedCover==null||coverFlipped){
                            for(android.graphics.Bitmap b:loaded)if(!b.isRecycled())b.recycle();
                            return;
                        }
                        activeSnaps.clear();
                        activeSnaps.addAll(loaded);
                        activeSnapIdx=0;
                        snapTickRunnable=new Runnable(){
                            @Override public void run(){
                                if(closed||!resumed||!targetId.equals(activeSnapGameId)||selectedCover==null||coverFlipped||activeSnaps.isEmpty())return;
                                setRoundedCover(selectedCover,activeSnaps.get(activeSnapIdx%activeSnaps.size()),dp(8));
                                snapBitmapShown=true;
                                activeSnapIdx++;
                                ui.postDelayed(this,900L);
                            }
                        };
                        ui.post(snapTickRunnable);
                    });
                });
            }catch(RejectedExecutionException ignored){}
        };
        ui.postDelayed(snapStartRunnable,1200L);
    }

    private void runArcadeRoulette(final List<RetroLibrary.Game> pool,final TextView playBtn){
        if(rouletteSpinning||pool==null||pool.isEmpty()||gameList==null)return;
        rouletteSpinning=true;
        final java.util.Random rng=new java.util.Random();
        java.util.List<Integer> unplayedIdx=new java.util.ArrayList<>();
        for(int i=0;i<pool.size();i++)if(pool.get(i).playTimeMs<5_000L)unplayedIdx.add(i);
        final int winnerIdx=!unplayedIdx.isEmpty()
                ?unplayedIdx.get(rng.nextInt(unplayedIdx.size()))
                :rng.nextInt(pool.size());
        final RetroLibrary.Game winner=pool.get(winnerIdx);
        final int[] delays={70,80,95,115,140,175,220,280};
        final int[] step={0};
        rouletteRunnable=new Runnable(){
            @Override public void run(){
                if(closed||!resumed||gameList==null){rouletteSpinning=false;rouletteRunnable=null;return;}
                boolean done=step[0]>=delays.length;
                int pickIdx=done?winnerIdx:rng.nextInt(pool.size());
                gameList.setSelection(pickIdx,true);
                if(done){
                    rouletteSpinning=false;
                    rouletteRunnable=null;
                    android.widget.Toast.makeText(host,"Roulette pick: "+winner.title(),android.widget.Toast.LENGTH_SHORT).show();
                    if(playBtn!=null)playBtn.post(playBtn::requestFocus);
                    return;
                }
                ui.postDelayed(this,delays[step[0]++]);
            }
        };
        ui.post(rouletteRunnable);
    }

    void pause(){if(rouletteRunnable!=null){ui.removeCallbacks(rouletteRunnable);rouletteRunnable=null;}rouletteSpinning=false;searchExpanded=false;stopLiveSnapPreview();if(foreground==this)foreground=null;resumed=false;launchPending=false;generation++;cancel.cancel();cancel=new CancellationSignal();dismiss();gameList=null;selectedCover=null;selectedCoverBack=null;coverFlipped=false;ambientBackdrop=null;selectedCoverFrame=null;selectedDetailSurface=null;autoArtPill=null;topAmbientGlow=null;lastTopGlowAccent=0;terrainView=null;if(silkWaveView!=null){silkWaveView.setPaused(true);silkWaveView=null;}if(playVoltageDrawable!=null){playVoltageDrawable.stop();playVoltageDrawable=null;}themeQuickPill=null;activeSystemButton=null;activePlayButton=null;themedButtons.clear();selectedPlayAction=null;selectedSystemBadge=null;selectedFavBadge=null;selectedGame=null;selectedResumeSlot=-1;lastAppliedAccent=0;lastSyncedTheme=-1;}
    static void trimStaticCaches(){BOXART_CATALOG_CACHE.clear();CHEAT_CATALOG_CACHE.clear();invalidateLibraryCache();}
    void trimMemory(){art.evictAll();artAccents.evictAll();missingCovers.clear();RetroStationWatchdog.recordLowRamTrim(host,"Trimmed artwork cache");}
    void close(){closed=true;pause();invalidateLibraryCache();missingCovers.clear();if(ownedPairingServer!=null){final PhoneCompanionServer stopTarget=ownedPairingServer;ownedPairingServer=null;Thread stopper=new Thread(stopTarget::stop,"Detox-RetroPairingStop");stopper.setDaemon(true);stopper.start();}worker.shutdownNow();artworkWorker.shutdownNow();ui.removeCallbacksAndMessages(null);art.evictAll();artAccents.evictAll();}
    private void notifyRetroOverlay(boolean active){}
    private void dismiss(){dismissInternal(true);}
    private void dismissInternal(boolean notifyClose){generation++;cancelPendingSaveChecks();dismissGameOptionsPopup(false);if(activeDropdown!=null){PopupWindow dd=activeDropdown;activeDropdown=null;if(dd.isShowing())dd.dismiss();}if(settingsPanel!=null)settingsPanel.dismiss();if(dialog!=null){AlertDialog d=dialog;dialog=null;if(libraryDialog==d)libraryDialog=null;CompanionInput.clearDialog(d);d.dismiss();}if(notifyClose&&!launchPending)notifyRetroOverlay(false);}
    private void showDialog(AlertDialog value,Runnable parent){
        dismissInternal(false);if(closed||!resumed||host.isFinishing()){notifyRetroOverlay(false);return;}dialog=value;notifyRetroOverlay(true);
        value.setOnDismissListener(d->{CompanionInput.clearDialog(value);if(dialog==value){dialog=null;if(!launchPending)notifyRetroOverlay(false);}if(libraryDialog==value)libraryDialog=null;});
        SettingsNavigationPolicy.BackGate gate=new SettingsNavigationPolicy.BackGate();
        value.setOnKeyListener((d,key,event)->{if(key!=KeyEvent.KEYCODE_BACK&&key!=KeyEvent.KEYCODE_BUTTON_B)return false;if(gate.accept(KeyEvent.KEYCODE_BACK,event.getAction(),event.getRepeatCount())){dismiss();if(parent!=null)parent.run();}return true;});
        value.show();CompanionInput.dialog(value);
    }
    private void showActionToast(String text){
        if(closed||!resumed||host.isFinishing()||text==null||text.isEmpty())return;
        Toast.makeText(host,text,text.length()>64?Toast.LENGTH_LONG:Toast.LENGTH_SHORT).show();
    }
    private void message(String title,String text,Runnable back){showDialog(DetoxDialogStyle.builder(host).setTitle(title).setMessage(text).setPositiveButton("Back",(d,w)->{if(back!=null)back.run();}).create(),back);}
    void open(){if(enabled())show();else settings();}
    String lastPlayedTitle(){return cachedLastPlayedTitle!=null?cachedLastPlayedTitle:prefs.getString("lastPlayedTitle",null);}
    RetroLibrary.Game lastPlayedGame(){return cachedLastPlayedGame;}
    int cachedConsoleCount(){
        List<RetroLibrary.Game> list=cachedLibraryGames;
        if(list==null||list.isEmpty())return 0;
        Set<String> set=new HashSet<>();
        for(RetroLibrary.Game g:list)if(g.available&&g.platform!=null)set.add(g.platform);
        return set.size();
    }
    List<RetroLibrary.Game> homeRecentGames(int max){
        List<RetroLibrary.Game> list=cachedLibraryGames;
        List<RetroLibrary.Game> out=new ArrayList<>();
        if(list==null||list.isEmpty())return out;
        for(RetroLibrary.Game g:list)if(g.available&&g.played>0)out.add(g);
        Collections.sort(out,(a,b)->Long.compare(b.played,a.played));
        if(out.size()<max){
            for(RetroLibrary.Game g:list){
                if(g.available&&g.played<=0&&!out.contains(g)){
                    out.add(g);
                    if(out.size()>=max)break;
                }
            }
        }
        return out.size()>max?new ArrayList<>(out.subList(0,max)):out;
    }
    void launchFromHome(RetroLibrary.Game game){if(game!=null)play(game);}
    void cycleThemeFromHome(){cycleQuickTheme();changed.run();}
    String homeThemeLabel(){
        if(autoTheme())return "Auto";
        String n=THEME_NAMES[retroTheme()];
        if("Game Boy Matrix".equals(n))return "Game Boy";
        if("PlayStation Midnight".equals(n))return "Midnight";
        if("CRT Phosphor Mint".equals(n))return "CRT Mint";
        if("Analogue Obsidian".equals(n))return "Obsidian";
        if("Arcade Tangerine".equals(n))return "Arcade";
        if("Synthwave Sunset".equals(n))return "Sunset";
        if("NES Crimson".equals(n))return "Crimson";
        if("Cyber Cyan".equals(n))return "Cyan";
        return n;
    }
    boolean isDaylightBackdrop(){return prefs.getBoolean("retroDaylightBackdrop",false);}
    boolean isBackdropEnabled(){return prefs.getBoolean("terrainBackdropEnabled",true);}
    int activeThemeAccent(){return THEME_ACCENTS[retroTheme()];}
    void resumeLast(){
        RetroLibrary.Game best=cachedLastPlayedGame;
        if(best!=null){playSelected(best);return;}
        runWorker(()->{
            RetroLibrary.Game found=null;
            try{
                List<RetroLibrary.Game> all=library.games();
                cacheLibrarySnapshot(all);
                updateLastPlayedCache(all);
                if(changed!=null)ui.post(changed);
                found=cachedLastPlayedGame;
            }catch(Exception ignored){}
            final RetroLibrary.Game target=found;
            ui.post(()->{
                if(closed||!resumed)return;
                if(target!=null)playSelected(target);else open();
            });
        });
    }
    void settings(){
        openSettingsTab(0, null);
    }
    private void openSettingsTab(int tab, String core){
        dismiss();
        if(closed||!resumed||host.isFinishing())return;
        if(settingsPanel==null){
            settingsPanel=new RetroSettingsPanel(host, prefs, new RetroSettingsPanel.Host(){
                @Override public boolean enabled(){ return RetroStationUI.this.enabled(); }
                @Override public void toggleEnabled(){ prefs.edit().putBoolean("enabled",!enabled()).apply(); changed.run(); }
                @Override public int themeIndex(){ return manualTheme(); }
                @Override public boolean autoTheme(){ return RetroStationUI.this.autoTheme(); }
                @Override public void toggleAutoTheme(){
                    prefs.edit().putBoolean("retroAutoTheme",!RetroStationUI.this.autoTheme()).apply();
                    syncLiveThemeSurface(true);
                }
                @Override public String[] themeNames(){ return THEME_NAMES; }
                @Override public int[] themeAccents(){ return THEME_ACCENTS; }
                @Override public void onThemeChanged(int index){
                    prefs.edit().putInt("retroTheme",index).putBoolean("retroAutoTheme",false).apply();
                    syncLiveThemeSurface(true);
                }
                @Override public void onBackdropMoodChanged(boolean daylight){
                    if(silkWaveView!=null)silkWaveView.setDaylightMode(daylight);
                    changed.run();
                }
                @Override public void onBackdropEnabledChanged(boolean enabled){
                    if(silkWaveView!=null)silkWaveView.setPaused(!enabled);
                    changed.run();
                }
                @Override public void openLibrary(){ if(enabled())show(); }
                @Override public void openFolders(){ if(settingsPanel!=null)settingsPanel.dismiss(); foldersOpenedFromLibrary=false; folders(); }
                @Override public void refreshLibrary(){ if(settingsPanel!=null)settingsPanel.dismiss(); refresh(); }
                @Override public void fetchAllArtwork(){ if(settingsPanel!=null)settingsPanel.dismiss(); updateAllGameArtwork(); }
                @Override public void downloadAllCheats(){ if(settingsPanel!=null)settingsPanel.dismiss(); updateAllGameCheats(); }
                @Override public void removeUnavailable(){
                    if(settingsPanel!=null)settingsPanel.dismiss();
                    job(()->{int n=library.removeUnavailable();invalidateLibraryCache();return "Removed "+n+" unavailable game(s)";},()->openSettingsTab(3,null));
                }
                @Override public void clearMetadata(){
                    if(settingsPanel!=null)settingsPanel.dismiss();
                    showDialog(DetoxDialogStyle.builder(host).setTitle("Clear Retro metadata?")
                            .setMessage("Removes the cached game list, favorites, recent history, title edits and per-game cheats. Game files, folder grants, custom cover images, emulator settings and save slots stay intact. Rescan to rebuild the list.")
                            .setPositiveButton("Clear",(x,w)->job(()->{library.clearMetadata();invalidateLibraryCache();return "Metadata cleared";},()->{invalidateCovers();openSettingsTab(3,null);}))
                            .setNegativeButton("Cancel",(x,w)->openSettingsTab(3,null)).create(),()->openSettingsTab(3,null));
                }
                @Override public void openRetroAchievements(){ if(settingsPanel!=null)settingsPanel.dismiss(); openRetroAchievementsDialog(); }
                @Override public void openTroubleshooting(){ if(settingsPanel!=null)settingsPanel.dismiss(); troubleshooting(); }
                @Override public void pickBiosFile(String platform){
                    boolean fromOverview=settingsPanel!=null&&settingsPanel.consumeBiosPickFromOverview();
                    if(settingsPanel!=null)settingsPanel.dismiss();
                    pendingBiosPlatform=platform;
                    pendingBiosReturnToOverview=fromOverview;
                    Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try{
                        host.startActivityForResult(picker,BIOS_REQUEST);
                    }catch(Exception e){
                        pendingBiosPlatform=null;
                        pendingBiosReturnToOverview=false;
                        message("File picker unavailable","This device has no supported file picker to import BIOS files.",()->openSettingsTab(2,fromOverview?null:platform));
                    }
                }
            });
        }
        settingsPanel.open(tab, core);
    }
    private void librarySettings(){
        openSettingsTab(3, null);
    }
    private static final String[] THEME_NAMES={
            "Cyber Cyan","NES Crimson","PlayStation Midnight","CRT Phosphor Mint",
            "Synthwave Sunset","Analogue Obsidian","Arcade Tangerine","Game Boy Matrix"
    };
    private static final int[] THEME_FOCUS_FILLS={
            0x663B9FBE,0x66B83A5E,0x663A64BE,0x66279672,
            0x66B83A8E,0x66586475,0x66C45A28,0x664F7A28
    };
    private static final int[] THEME_SELECTED_FILLS={
            0x4D54448F,0x4D7A2F4B,0x4D363F8F,0x4D1E5E4F,
            0x4D6D286B,0x4D2F3A47,0x4D2B4278,0x4D2A4F38
    };
    private static final int[] THEME_FOCUS_STROKES={
            0xDD63E2FF,0xDDFF7E9D,0xDD6EB6FF,0xDD58FFBE,
            0xDDFF7AD0,0xDDF4C97A,0xDDFF9666,0xDDBCF070
    };
    private static final int[] THEME_SELECTED_STROKES={
            0xB68F8AFF,0xB6FFB87A,0xB69E8AFF,0xB63BE8B0,
            0xB6FFB86C,0xB694A3B8,0xB675C6FF,0xB66EE7B7
    };
    private static final int[] THEME_PANEL_TINTS={
            0xCC0D1C2E,0xCC260F1A,0xCC111634,0xCC0B231C,
            0xCC23112D,0xCC161B22,0xCC161E32,0xCC122217
    };
    private static final int[] THEME_ACCENTS={
            0xFF4FD6E7,0xFFFF6E8D,0xFF6EB6FF,0xFF4DFFB8,
            0xFFFF6EC7,0xFFF4C97A,0xFFFF8B55,0xFFB6D96C
    };
    private boolean autoTheme(){return prefs.getBoolean("retroAutoTheme",false);}
    private int manualTheme(){return Math.max(0,Math.min(THEME_NAMES.length-1,prefs.getInt("retroTheme",0)));}
    static int retroAccentColor(android.content.Context context){
        android.content.SharedPreferences p=context.getSharedPreferences("detox_retro",0);
        int idx=Math.max(0,Math.min(THEME_ACCENTS.length-1,p.getInt("retroTheme",0)));
        return THEME_ACCENTS[idx];
    }
    private static int consoleThemeIndex(String platform){
        if("PlayStation".equals(platform)||"PS2".equals(platform)||"PSP".equals(platform))return 2;
        if("NES".equals(platform)||"CPS3".equals(platform))return 1;
        if("SNES".equals(platform)||"GameCube".equals(platform)||"Wii".equals(platform))return 4;
        if("GBA".equals(platform)||"GB".equals(platform)||"GBC".equals(platform)||"NDS".equals(platform))return 7;
        if("Genesis".equals(platform)||"Master System".equals(platform)||"Game Gear".equals(platform)||"Sega CD".equals(platform)||"SG-1000".equals(platform)||"Dreamcast".equals(platform)||"Saturn".equals(platform))return 5;
        if("N64".equals(platform))return 3;
        if("CPS1".equals(platform)||"Neo Geo".equals(platform)||"Arcade".equals(platform))return 6;
        if("CPS2".equals(platform))return 3;
        return 0;
    }
    private int retroTheme(){
        if(autoTheme()){
            if(selectedGame!=null)return consoleThemeIndex(selectedGame.platform);
            if(!"All".equals(filter)&&!"Favorites".equals(filter))return consoleThemeIndex(filter);
        }
        return manualTheme();
    }
    private boolean motionAllowed(){
        android.content.SharedPreferences motionPrefs=host.getSharedPreferences("config",0);
        return TvMotionPolicy.motionAllowed(motionPrefs.getBoolean("gamingMotion",true),
                motionPrefs.contains("launcherMotionPreset"),motionPrefs.getInt("launcherMotionPreset",0),
                motionPrefs.getInt("launcherAnimationMode",0),Build.VERSION.SDK_INT<26
                        ||android.animation.ValueAnimator.areAnimatorsEnabled());
    }
    private boolean uiMotionAllowed(){
        return !DetoxSmartEngine.isLowRamDevice(host)&&motionAllowed();
    }
    private interface Work{String run()throws Exception;}
    private void job(Work work,Runnable done){
        if(busy){Toast.makeText(host,"Library operation in progress",Toast.LENGTH_SHORT).show();return;}busy=true;dismiss();final CancellationSignal signal=cancel;
        Toast.makeText(host,"Updating Retro library…",Toast.LENGTH_SHORT).show();worker.execute(()->{String result;boolean ok=false;try{result=work.run();ok=true;}catch(Exception e){result=e instanceof OperationCanceledException?"Scan cancelled":safe(e);}final String text=result;final boolean succeeded=ok;ui.post(()->{busy=false;if(!closed&&resumed&&signal==cancel){showActionToast(text);if(succeeded&&done!=null)done.run();}});});
    }
    private static final String COVER_DOWNLOAD_SUCCESS="Cover art downloaded and saved on this device";
    private static final long BULK_ARTWORK_FREE_SPACE_RESERVE=128L*1024L*1024L;
    private static final class ArtworkBatchResult{
        int total,visited,downloaded,alreadyCovered,noMatch,failed;
        boolean cancelled;
        Exception stopReason;
        int remaining(){return Math.max(0,total-visited);}
        String summary(){
            if(total==0&&stopReason!=null)return "Could not read the game list: "+safe(stopReason);
            if(total==0&&cancelled)return "Artwork update cancelled before any games were checked.";
            if(total==0)return "No games were found in Retro Station.";
            StringBuilder text=new StringBuilder(cancelled?"Cancelled":"Finished");
            text.append(" · ").append(downloaded).append(" covers downloaded, ")
                    .append(alreadyCovered).append(" already had artwork, ")
                    .append(noMatch).append(" had no catalog match");
            if(failed>0)text.append(", ").append(failed).append(" failed");
            if(remaining()>0)text.append(" · ").append(remaining()).append(" not checked");
            if(stopReason!=null)text.append("\nStopped early: ").append(safe(stopReason));
            else if(!cancelled&&remaining()==0)text.append("\nAll games were checked.");
            return text.toString();
        }
    }
    private void updateAllGameArtwork(){
        if(busy){Toast.makeText(host,"A Retro Station operation is already running",Toast.LENGTH_SHORT).show();return;}
        busy=true;final CancellationSignal signal=cancel;
        LinearLayout progressContent=new LinearLayout(host);progressContent.setOrientation(LinearLayout.VERTICAL);
        progressContent.setPadding(dp(20),dp(8),dp(20),dp(12));
        CircuitBoardLoaderDrawable artLoader=new CircuitBoardLoaderDrawable("Loading");
        artLoader.setMotionAllowed(motionAllowed());
        ImageView artLoaderView=new ImageView(host);
        artLoaderView.setImageDrawable(artLoader);
        artLoaderView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams artLoaderLp=new LinearLayout.LayoutParams(dp(208),dp(130));
        artLoaderLp.gravity=Gravity.CENTER_HORIZONTAL;artLoaderLp.bottomMargin=dp(6);
        progressContent.addView(artLoaderView,artLoaderLp);
        artLoader.start();
        TextView progressLabel=arcadeText("Reading games. Missing covers are looked up by game name only; ROM files are never uploaded. Existing local/custom covers stay unchanged. Online art may be copyrighted.",13,0xFFD8EAF4);
        progressLabel.setLineSpacing(dp(2),1f);progressContent.addView(progressLabel,new LinearLayout.LayoutParams(-1,-2));
        ProgressBar artworkProgress=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        artworkProgress.setIndeterminate(false);artworkProgress.setMax(1);artworkProgress.setProgress(0);
        artworkProgress.setContentDescription("Game artwork update progress");
        artworkProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF75E6F2));
        artworkProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x665C7080));
        LinearLayout.LayoutParams progressLp=new LinearLayout.LayoutParams(-1,dp(8));progressLp.topMargin=dp(14);
        progressContent.addView(artworkProgress,progressLp);
        AlertDialog progress=DetoxDialogStyle.builder(host).setTitle("Updating game box art").setView(progressContent)
                .setNegativeButton("Cancel",(d,w)->signal.cancel()).create();
        progress.setCancelable(false);progress.setCanceledOnTouchOutside(false);
        showDialog(progress,signal::cancel);
        progress.setOnDismissListener(d->{artLoader.stop();if(dialog==progress&&busy)signal.cancel();CompanionInput.clearDialog(progress);if(dialog==progress){dialog=null;if(!launchPending)notifyRetroOverlay(false);}if(libraryDialog==progress)libraryDialog=null;});
        if(dialog!=progress){artLoader.stop();busy=false;return;}
        try{
            worker.execute(()->{
                ArtworkBatchResult result=updateMissingArtwork(signal,progress,artworkProgress,progressLabel);
                ui.post(()->{
                    busy=false;
                    // Covers may have been saved before Cancel or a lifecycle stop; never reuse stale placeholders.
                    invalidateCovers();
                    if(closed||!resumed||signal!=cancel)return;
                    if(dialog==progress){
                        dismiss();
                        message("Box art update",result.summary(),enabled()?(Runnable)this::show:this::librarySettings);
                    }else{
                        showActionToast(result.summary());
                    }
                });
            });
        }catch(RejectedExecutionException unavailable){
            artLoader.stop();busy=false;dismiss();message("Box art update unavailable","The Retro Station worker is shutting down. Reopen Retro Station and try again.",this::settings);
        }
    }
    private ArtworkBatchResult updateMissingArtwork(CancellationSignal signal,AlertDialog progress,ProgressBar artworkProgress,TextView progressLabel){
        ArtworkBatchResult result=new ArtworkBatchResult();
        try{
            signal.throwIfCanceled();
            List<RetroLibrary.Game> games=library.games();result.total=games.size();
            for(int i=0;i<games.size();i++){
                if(signal.isCanceled()){result.cancelled=true;break;}
                RetroLibrary.Game game=games.get(i);
                if(RetroLibrary.hasCover(host,game))result.alreadyCovered++;
                else try{
                    String outcome=downloadOnlineCover(game,signal,true,BOXART_CATALOG_CACHE);
                    if(COVER_DOWNLOAD_SUCCESS.equals(outcome))result.downloaded++;else result.noMatch++;
                }catch(OperationCanceledException cancelled){result.cancelled=true;break;}
                catch(IOException unavailable){
                    result.failed++;
                    if(result.failed>=3&&result.downloaded==0){result.stopReason=unavailable;result.visited++;break;}
                }
                catch(Exception invalidGame){result.failed++;}
                result.visited++;
                if(i==0||(i+1)%10==0||i+1==games.size())
                    updateArtworkProgress(progress,signal,artworkProgress,progressLabel,i+1,games.size(),"Checked "+(i+1)+" / "+games.size()+" games · "+result.downloaded+" covers downloaded");
            }
        }catch(OperationCanceledException cancelled){result.cancelled=true;}
        catch(Exception failure){result.stopReason=failure;}
        return result;
    }
    private void updateArtworkProgress(AlertDialog progress,CancellationSignal signal,ProgressBar artworkProgress,TextView progressLabel,int completed,int total,String text){
        int max=Math.max(1,total);int safeCompleted=Math.max(0,Math.min(total,completed));
        ui.post(()->{if(!closed&&resumed&&signal==cancel&&dialog==progress&&progress.isShowing()&&!signal.isCanceled()){
            artworkProgress.setMax(max);artworkProgress.setProgress(safeCompleted);progressLabel.setText(text);
        }});
    }
    private static final class CheatBatchResult{
        int total,visited,downloaded,alreadyHad,noMatch,failed;
        boolean cancelled;
        Exception stopReason;
        int remaining(){return Math.max(0,total-visited);}
        String summary(){
            if(total==0&&stopReason!=null)return "Could not read the game list: "+safe(stopReason);
            if(total==0&&cancelled)return "Cheat update cancelled before any games were checked.";
            if(total==0)return "No games were found in Retro Station.";
            StringBuilder text=new StringBuilder(cancelled?"Cancelled":"Finished");
            text.append(" · ").append(downloaded).append(" games updated with cheats, ")
                    .append(alreadyHad).append(" already had cheats, ")
                    .append(noMatch).append(" had no catalog match");
            if(failed>0)text.append(", ").append(failed).append(" failed");
            if(remaining()>0)text.append(" · ").append(remaining()).append(" not checked");
            if(stopReason!=null)text.append("\nStopped early: ").append(safe(stopReason));
            else if(!cancelled&&remaining()==0)text.append("\nImported cheats start Off until you turn them on per game.");
            return text.toString();
        }
    }
    private void updateAllGameCheats(){
        if(busy){Toast.makeText(host,"A Retro Station operation is already running",Toast.LENGTH_SHORT).show();return;}
        busy=true;final CancellationSignal signal=cancel;
        LinearLayout progressContent=new LinearLayout(host);progressContent.setOrientation(LinearLayout.VERTICAL);
        progressContent.setPadding(dp(20),dp(8),dp(20),dp(12));
        CircuitBoardLoaderDrawable cheatLoader=new CircuitBoardLoaderDrawable("Loading");
        cheatLoader.setMotionAllowed(motionAllowed());
        ImageView cheatLoaderView=new ImageView(host);
        cheatLoaderView.setImageDrawable(cheatLoader);
        cheatLoaderView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams cheatLoaderLp=new LinearLayout.LayoutParams(dp(208),dp(130));
        cheatLoaderLp.gravity=Gravity.CENTER_HORIZONTAL;cheatLoaderLp.bottomMargin=dp(6);
        progressContent.addView(cheatLoaderView,cheatLoaderLp);
        cheatLoader.start();
        TextView progressLabel=arcadeText("Indexing Libretro cheat catalog and matching games by title. Existing saved cheats stay unchanged; new cheats start Off.",13,0xFFD8EAF4);
        progressLabel.setLineSpacing(dp(2),1f);progressContent.addView(progressLabel,new LinearLayout.LayoutParams(-1,-2));
        ProgressBar cheatProgress=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        cheatProgress.setIndeterminate(false);cheatProgress.setMax(1);cheatProgress.setProgress(0);
        cheatProgress.setContentDescription("Game cheats download progress");
        cheatProgress.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFF75E6F2));
        cheatProgress.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x665C7080));
        LinearLayout.LayoutParams progressLp=new LinearLayout.LayoutParams(-1,dp(8));progressLp.topMargin=dp(14);
        progressContent.addView(cheatProgress,progressLp);
        AlertDialog progress=DetoxDialogStyle.builder(host).setTitle("Auto-downloading game cheats").setView(progressContent)
                .setNegativeButton("Cancel",(d,w)->signal.cancel()).create();
        progress.setCancelable(false);progress.setCanceledOnTouchOutside(false);
        showDialog(progress,signal::cancel);
        progress.setOnDismissListener(d->{cheatLoader.stop();if(dialog==progress&&busy)signal.cancel();CompanionInput.clearDialog(progress);if(dialog==progress){dialog=null;if(!launchPending)notifyRetroOverlay(false);}if(libraryDialog==progress)libraryDialog=null;});
        if(dialog!=progress){cheatLoader.stop();busy=false;return;}
        try{
            worker.execute(()->{
                CheatBatchResult result=downloadMissingCheats(signal,progress,cheatProgress,progressLabel);
                ui.post(()->{
                    busy=false;
                    if(closed||!resumed||signal!=cancel)return;
                    if(dialog==progress){
                        dismiss();
                        message("Cheats download",result.summary(),this::librarySettings);
                    }else{
                        showActionToast(result.summary());
                    }
                });
            });
        }catch(RejectedExecutionException unavailable){
            cheatLoader.stop();busy=false;dismiss();message("Cheats download unavailable","The Retro Station worker is shutting down. Reopen Retro Station and try again.",this::librarySettings);
        }
    }
    private CheatBatchResult downloadMissingCheats(CancellationSignal signal,AlertDialog progress,ProgressBar cheatProgress,TextView progressLabel){
        CheatBatchResult result=new CheatBatchResult();
        try{
            signal.throwIfCanceled();
            List<RetroLibrary.Game> games=library.games();result.total=games.size();
            for(int i=0;i<games.size();i++){
                if(signal.isCanceled()){result.cancelled=true;break;}
                RetroLibrary.Game game=games.get(i);
                if(game.cheats!=null&&!game.cheats.isEmpty()){
                    result.alreadyHad++;
                }else if(RetroCheatPolicy.onlineCheatSystem(game.platform)==null){
                    result.noMatch++;
                }else{
                    try{
                        if(downloadOnlineCheatsInternal(game,signal,CHEAT_CATALOG_CACHE)!=null)result.downloaded++;
                        else result.noMatch++;
                    }catch(OperationCanceledException cancelled){result.cancelled=true;break;}
                    catch(IOException networkError){
                        result.failed++;
                        if(result.failed>=3&&result.downloaded==0){result.stopReason=networkError;result.visited++;break;}
                    }catch(Exception ignored){result.failed++;}
                }
                result.visited++;
                updateArtworkProgress(progress,signal,cheatProgress,progressLabel,i+1,games.size(),"Checked "+(i+1)+" / "+games.size()+" games · "+result.downloaded+" updated");
            }
        }catch(OperationCanceledException cancelled){result.cancelled=true;}
        catch(Exception failure){result.stopReason=failure;}
        finally{if(result.downloaded>0)invalidateLibraryCache();}
        return result;
    }
    private static String safe(Exception e){return e.getMessage()==null?"Operation unavailable":e.getMessage();}
    private List<String> folderList(){List<String> out=new ArrayList<>(prefs.getStringSet("folders",Collections.emptySet()));Collections.sort(out);return out;}
    private void folders(){
        List<String> paths=folderList();String[] labels=new String[paths.size()+1];labels[0]="Add game folder";for(int i=0;i<paths.size();i++){Uri uri=Uri.parse(paths.get(i));String label;try{label=DocumentsContract.getTreeDocumentId(uri);}catch(IllegalArgumentException bad){label=uri.getLastPathSegment();}labels[i+1]="Remove folder · "+(label==null?"Folder":label);}
        showDialog(DetoxDialogStyle.builder(host).setTitle("Game folders").setItems(labels,(d,n)->{
            if(n==0){dismiss();try{returnToLibrary=enabled();host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION|Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),FOLDER_REQUEST);}catch(Exception e){returnToLibrary=false;message("Folder picker unavailable","This device has no supported folder picker. No unrestricted storage access was requested.",foldersOpenedFromLibrary?this::show:this::librarySettings);}return;}
            String folder=paths.get(n-1);showDialog(DetoxDialogStyle.builder(host).setTitle("Remove folder?").setMessage("Only Rudra Retro's folder entry and game metadata will be removed. Your game files and save slots remain intact.").setPositiveButton("Remove",(x,w)->job(()->{library.removeFolder(folder);invalidateLibraryCache();Set<String> next=new HashSet<>(folderList());next.remove(folder);prefs.edit().putStringSet("folders",next).apply();try{host.getContentResolver().releasePersistableUriPermission(Uri.parse(folder),Intent.FLAG_GRANT_READ_URI_PERMISSION);}catch(RuntimeException ignored){}return "Folder removed";},this::folders)).setNegativeButton("Cancel",(x,w)->folders()).create(),this::folders);
        }).setNegativeButton("Back",(d,w)->{if(foldersOpenedFromLibrary)show();else librarySettings();}).create(),foldersOpenedFromLibrary?this::show:this::librarySettings);
    }
    boolean result(int request,int result,Intent data){
        if(request==COVER_REQUEST){
            String id=coverGameId;
            coverGameId=null;
            if(id==null)return true;
            Uri image=result==Activity.RESULT_OK&&data!=null?data.getData():null;
            coverResult=image==null?this::show:()->job(()->{
                if(!"content".equals(image.getScheme()))throw new IOException("Choose an image from the file picker");
                Bitmap bitmap=decodeCover(host,image.toString());
                if(bitmap==null)throw new IOException("Could not read this image. Try a smaller PNG, JPEG or WebP.");
                try{library.setCover(id,bitmap);}finally{bitmap.recycle();}
                return "Cover saved";
            },this::showAfterCoverChange);
            handleCoverResult();
            return true;
        }
        if(request==CHT_REQUEST){
            RetroLibrary.Game game=pendingCheatGame;
            pendingCheatGame=null;
            if(game==null)return true;
            Uri file=result==Activity.RESULT_OK&&data!=null?data.getData():null;
            cheatImportResult=file==null?()->cheats(game):()->job(()->{
                String msg=importCheats(game,file);
                try{game.cheats=library.get(game.id).cheats;}catch(Exception ignored){}
                return msg;
            },()->cheats(game));
            handleCheatImportResult();
            return true;
        }
        if(request==BIOS_REQUEST){
            final String targetPlatform=pendingBiosPlatform;
            final boolean returnToOverview=pendingBiosReturnToOverview;
            pendingBiosPlatform=null;
            pendingBiosReturnToOverview=false;
            final String returnCore=returnToOverview?null:targetPlatform;
            final Uri file=result==Activity.RESULT_OK&&data!=null?data.getData():null;
            if(file==null||targetPlatform==null){
                ui.post(()->openSettingsTab(2,returnCore));
                return true;
            }
            job(()->RetroEmulatorSettings.importBiosFile(host,targetPlatform,file),()->{
                if(settingsPanel!=null)settingsPanel.invalidateBiosCache();
                openSettingsTab(2,returnCore);
            });
            return true;
        }
        if(request!=FOLDER_REQUEST)return false;boolean cameFromLibrary=returnToLibrary||foldersOpenedFromLibrary;returnToLibrary=false;
        if(result!=Activity.RESULT_OK||data==null||data.getData()==null){ui.post(cameFromLibrary?this::show:this::librarySettings);return true;}
        Uri uri=data.getData();try{
            if(!"content".equals(uri.getScheme())||!DocumentsContract.isTreeUri(uri))throw new IllegalArgumentException("Select a document folder");
            if(folderList().size()>=16)throw new IllegalArgumentException("At most 16 folders can be added");
            int grant=data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION;if(grant==0)throw new IllegalArgumentException("The provider did not grant read access");
            boolean persisted=true;try{host.getContentResolver().takePersistableUriPermission(uri,grant);}catch(SecurityException e){persisted=false;}
            Set<String> folders=new HashSet<>(folderList());folders.add(uri.toString());prefs.edit().putStringSet("folders",folders).putBoolean("enabled",true).apply();changed.run();
            if(!persisted)Toast.makeText(host,"Folder access may expire after restart; reselect it if needed",Toast.LENGTH_LONG).show();
            ui.post(this::refresh);
        }catch(Exception e){ui.post(()->message("Could not add folder",safe(e),this::settings));}return true;
    }
    private void refresh(){if(folderList().isEmpty()){folders();return;}final List<String> folders=folderList();final CancellationSignal signal=cancel;job(()->{String msg=library.scan(folders,signal);invalidateLibraryCache();return msg;},()->{invalidateCovers();show();});}
    void show(){
        if(closed||!resumed||!enabled())return;if(busy){Toast.makeText(host,"Scan in progress",Toast.LENGTH_SHORT).show();return;}
        if(launchPending)return;
        final CancellationSignal signal=cancel;
        List<RetroLibrary.Game> instant=cachedLibraryGames;
        if(instant!=null&&!instant.isEmpty()&&cachedLibraryStamp==library.indexStamp()){
            showGames(instant);
            final int ticket=generation;
            if(!folderList().isEmpty()){
                final List<String> folders=folderList();
                runWorker(()->{
                    try{
                        if(!library.needsDiscRescan())return;
                        long t0=android.os.SystemClock.elapsedRealtime();
                        library.scan(folders,signal);
                        List<RetroLibrary.Game> updated=library.games();
                        RetroStationWatchdog.recordScan(host,android.os.SystemClock.elapsedRealtime()-t0,updated.size());
                        cacheLibrarySnapshot(updated);
                        ui.post(()->{if(ticket==generation&&!closed&&resumed&&!launchPending&&dialog==libraryDialog&&optionsPopup==null&&activeDropdown==null&&!searchExpanded)showGames(updated);});
                    }catch(Exception ignored){}
                });
            }
            return;
        }
        final int ticket=++generation;
        runWorker(()->{
            try{
                List<RetroLibrary.Game> games=library.games();
                cacheLibrarySnapshot(games);
                final boolean rescanNeeded=!folderList().isEmpty()&&library.needsDiscRescan();
                ui.post(()->{
                    if(ticket!=generation||closed||!resumed||launchPending)return;
                    showGames(games);
                    if(rescanNeeded){
                        final int rescanTicket=generation;
                        final List<String> folders=folderList();
                        runWorker(()->{
                            try{
                                long t0=android.os.SystemClock.elapsedRealtime();
                                library.scan(folders,signal);
                                List<RetroLibrary.Game> updated=library.games();
                                RetroStationWatchdog.recordScan(host,android.os.SystemClock.elapsedRealtime()-t0,updated.size());
                                cacheLibrarySnapshot(updated);
                                ui.post(()->{if(rescanTicket==generation&&!closed&&resumed&&!launchPending&&dialog==libraryDialog&&optionsPopup==null&&activeDropdown==null&&!searchExpanded)showGames(updated);});
                            }catch(Exception ignored){}
                        });
                    }
                });
            }catch(Exception e){
                ui.post(()->{if(ticket==generation&&!closed&&resumed)message("Library unavailable",safe(e),this::settings);});
            }
        });
    }
    private void showGames(List<RetroLibrary.Game> all) { showGames(all,false); }

    void onConfigurationChanged(android.content.res.Configuration newConfig){
        if(closed||newConfig==null)return;
        int nextOri=newConfig.orientation;
        if(nextOri==lastConfigOrientation)return;
        lastConfigOrientation=nextOri;
        if(activeDropdown!=null){PopupWindow old=activeDropdown;activeDropdown=null;if(old.isShowing())old.dismiss();}
        if(dialog!=null&&dialog==libraryDialog&&dialog.isShowing()&&lastShownGames!=null&&!searchExpanded){
            final List<RetroLibrary.Game> snap=lastShownGames;
            final int ticket=generation;
            ui.postDelayed(()->{
                if(ticket==generation&&!closed&&resumed&&dialog!=null&&dialog==libraryDialog&&dialog.isShowing()){
                    showGames(snap,false);
                }
            },80L);
        }
    }

    private void showGames(List<RetroLibrary.Game> all,boolean focusTab) {
        lastShownGames=all;
        lastConfigOrientation=host.getResources().getConfiguration().orientation;
        updateLastPlayedCache(all);
        final boolean restoreSearchFocus=focusSearchOnShow;focusSearchOnShow=false;
        cancelPendingSaveChecks();dismissGameOptionsPopup(false);if(rouletteRunnable!=null){ui.removeCallbacks(rouletteRunnable);rouletteRunnable=null;}rouletteSpinning=false;stopLiveSnapPreview();gameList=null;selectedCover=null;selectedCoverBack=null;coverFlipped=false;ambientBackdrop=null;selectedCoverFrame=null;selectedDetailSurface=null;autoArtPill=null;topAmbientGlow=null;lastTopGlowAccent=0;themeQuickPill=null;activeSystemButton=null;activePlayButton=null;themedButtons.clear();selectedPlayAction=null;selectedSystemBadge=null;selectedFavBadge=null;selectedGame=null;selectedResumeSlot=-1;lastAppliedAccent=0;lastSyncedTheme=-1;if(silkWaveView!=null){silkWaveView.setPaused(true);silkWaveView=null;}if(playVoltageDrawable!=null){playVoltageDrawable.stop();playVoltageDrawable=null;}
        List<RetroLibrary.Game> games=new ArrayList<>();
        List<RetroLibrary.Game> collection=new ArrayList<>();
        RetroLibrary.Game latest=null;
        if(!"All".equals(filter)&&!"Favorites".equals(filter)&&RetroEmulators.coreLibrary(filter)==null)filter="All";
        String searchText=query.toLowerCase(Locale.ROOT);
        boolean hasSearch=!searchText.isEmpty();
        java.util.LinkedHashMap<String,Integer> platformCounts=new java.util.LinkedHashMap<>();
        platformCounts.put("NES",0);
        int favCount=0;
        for(RetroLibrary.Game game:all) {
            if(!RetroEmulators.supports(host,game.platform))continue;
            collection.add(game);
            Integer prevCount=platformCounts.get(game.platform);
            platformCounts.put(game.platform,prevCount==null?1:prevCount+1);
            if(game.favorite)favCount++;
            if(game.available&&game.played>0&&(latest==null||game.played>latest.played))latest=game;
            boolean matchesTab="All".equals(filter)||("Favorites".equals(filter)?game.favorite:filter.equals(game.platform));
            if(matchesTab&&(!hasSearch||game.title().toLowerCase(Locale.ROOT).contains(searchText)
                    ||game.name.toLowerCase(Locale.ROOT).contains(searchText)))games.add(game);
        }
        // Sort consoles by game count descending, tie-break alphabetically so picker order stays predictable.
        List<java.util.Map.Entry<String,Integer>> sortedPlatformEntries=new ArrayList<>(platformCounts.entrySet());
        sortedPlatformEntries.sort((a,b)->{
            int byCount=Integer.compare(b.getValue(),a.getValue());
            if(byCount!=0)return byCount;
            return a.getKey().compareToIgnoreCase(b.getKey());
        });
        platformCounts.clear();
        for(java.util.Map.Entry<String,Integer> entry:sortedPlatformEntries){
            platformCounts.put(entry.getKey(),entry.getValue());
        }
        final RetroLibrary.Game lastPlayed=latest;
        Collections.sort(games,(a,b)->{
            if(sortMode==1){int cmp=Long.compare(b.played,a.played);if(cmp!=0)return cmp;}
            else if(sortMode==2){int cmp=Boolean.compare(b.favorite,a.favorite);if(cmp!=0)return cmp;}
            return a.title().compareToIgnoreCase(b.title());
        });

        final boolean touchMobile=isTouchMobile();
        final int[] safeInsets=safeDisplayInsets();
        final int rawScreenW=host.getResources().getDisplayMetrics().widthPixels;
        final int rawScreenH=host.getResources().getDisplayMetrics().heightPixels;
        final int availW=Math.max(dp(320),rawScreenW-safeInsets[0]-safeInsets[2]);
        final int availH=Math.max(dp(260),rawScreenH-safeInsets[1]-safeInsets[3]);
        final float uiDensity=host.getResources().getDisplayMetrics().density;
        final boolean compact=rawScreenH/uiDensity<700f;
        final int cfgOrientation=host.getResources().getConfiguration().orientation;
        final boolean isPortraitOrient=(cfgOrientation==android.content.res.Configuration.ORIENTATION_PORTRAIT)
                ||(cfgOrientation==android.content.res.Configuration.ORIENTATION_UNDEFINED&&rawScreenH>rawScreenW);
        final boolean portraitMobile=touchMobile&&isPortraitOrient;
        final boolean shortPhone=touchMobile&&!portraitMobile&&(availH/uiDensity<380f);
        final int heroHeight=portraitMobile?ViewGroup.LayoutParams.WRAP_CONTENT:dp(touchMobile?(shortPhone?86:98):(compact?106:126));
        final int shelfHeight=dp(touchMobile?(portraitMobile?220:(shortPhone?162:192)):(compact?148:172));
        FrameLayout dialogRoot=new FrameLayout(host);
        int themeIdx=retroTheme();
        if(touchMobile){
            boolean daylight=prefs.getBoolean("retroDaylightBackdrop",false);
            dialogRoot.setBackgroundColor(daylight?0xFF213E5E:0xFF0D0D0F);
            XmbSilkWaveView silk=new XmbSilkWaveView(host,uiMotionAllowed());
            silk.setDaylightMode(daylight);
            silk.setAccentColor(THEME_ACCENTS[themeIdx]);
            silk.setPaused(!isBackdropEnabled());
            silkWaveView=silk;
            dialogRoot.addView(silk,new FrameLayout.LayoutParams(-1,-1));
            View headerGlow=new View(host);
            headerGlow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            topAmbientGlow=headerGlow;
            lastTopGlowAccent=0;
            dialogRoot.addView(headerGlow,new FrameLayout.LayoutParams(-1,dp(portraitMobile?320:210),Gravity.TOP));
            updateTopAmbientGlow(THEME_ACCENTS[themeIdx]);
        }else{
            android.graphics.drawable.GradientDrawable consoleBg=new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xF2080A0E,0xF70A0C10});
            consoleBg.setCornerRadius(dp(18));
            consoleBg.setStroke(Math.max(1,dp(1)),0x70FFFFFF);
            dialogRoot.setBackground(consoleBg);
            RetroStationTerrainView terrain=new RetroStationTerrainView(host,
                    prefs.getBoolean("terrainBackdropEnabled",true),uiMotionAllowed());
            terrain.setTheme(retroTheme());
            terrainView=terrain;
            terrain.setBackgroundColor(Color.TRANSPARENT);
            dialogRoot.addView(terrain,new FrameLayout.LayoutParams(-1,-1));
            ImageView backdrop=new ImageView(host);
            backdrop.setScaleType(ImageView.ScaleType.FIT_XY);
            backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            ambientBackdrop=backdrop;
            dialogRoot.addView(backdrop,new FrameLayout.LayoutParams(-1,-1));
        }
        LinearLayout arcade=new LinearLayout(host);
        arcade.setOrientation(LinearLayout.VERTICAL);
        if(touchMobile){
            int sidePad=dp(portraitMobile?14:18);
            arcade.setPadding(safeInsets[0]+sidePad,safeInsets[1]+dp(10),safeInsets[2]+sidePad,safeInsets[3]+dp(10));
            dialogRoot.addView(arcade,new FrameLayout.LayoutParams(-1,-1));
        }else{
            arcade.setPadding(dp(compact?16:22),dp(compact?8:11),dp(compact?16:22),dp(compact?8:11));
            dialogRoot.addView(arcade,new FrameLayout.LayoutParams(-1,-2));
        }

        List<String> filterValues=new ArrayList<>();
        filterValues.add("All");
        for(java.util.Map.Entry<String,Integer> entry:platformCounts.entrySet()){
            if("NES".equals(entry.getKey())||entry.getValue()>0||entry.getKey().equals(filter))filterValues.add(entry.getKey());
        }
        filterValues.add("Favorites");
        List<String> dropdownLabels=new ArrayList<>(filterValues.size());
        int activeFilterIdx=0;
        for(int i=0;i<filterValues.size();i++){
            String target=filterValues.get(i);
            int count="All".equals(target)?collection.size():"Favorites".equals(target)?favCount:(platformCounts.containsKey(target)?platformCounts.get(target):0);
            String label="All".equals(target)?"All Consoles · "+count:"Favorites".equals(target)?"Favorites · "+count:target+" · "+count;
            dropdownLabels.add(label);
            if(target.equals(filter))activeFilterIdx=i;
        }
        String activeShort="All".equals(filter)?"All · "+collection.size():"Favorites".equals(filter)?"★ · "+favCount:platformBadge(filter)+" · "+(platformCounts.containsKey(filter)?platformCounts.get(filter):0);

        LinearLayout top=new LinearLayout(host);top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(0,0,0,dp(compact?4:6));
        LinearLayout topRow2=portraitMobile?new LinearLayout(host):null;
        if(topRow2!=null){topRow2.setGravity(Gravity.CENTER_VERTICAL);topRow2.setPadding(0,0,0,dp(4));}
        LinearLayout filterHost=topRow2!=null?topRow2:top;

        final int selectedFilterIdx=activeFilterIdx;
        final int pillMinH=dp(touchMobile?44:(compact?32:34));
        final int pillPadH=dp(portraitMobile?11:(touchMobile?13:12));
        final int activeThemeAccent=THEME_ACCENTS[themeIdx];
        if(touchMobile){
            // Unified Analogue Pocket app icon + title-case Rudra Retro lockup matching Home
            LinearLayout brandLockup=new LinearLayout(host);
            brandLockup.setOrientation(LinearLayout.HORIZONTAL);
            brandLockup.setGravity(Gravity.CENTER_VERTICAL);
            int markRes=host.getResources().getIdentifier("detox_app_icon","drawable",host.getPackageName());
            if(markRes==0)markRes=host.getResources().getIdentifier("detox_brand_mark","drawable",host.getPackageName());
            if(markRes!=0){
                if(cachedBrandMark==null||cachedBrandMark.isRecycled()){
                    BitmapFactory.Options mo=new BitmapFactory.Options();
                    mo.inScaled=false;
                    cachedBrandMark=BitmapFactory.decodeResource(host.getResources(),markRes,mo);
                }
                if(cachedBrandMark!=null){
                    ImageView logoIv=new ImageView(host);
                    logoIv.setImageBitmap(cachedBrandMark);
                    logoIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    logoIv.setClipToOutline(true);
                    final float markRadius=dp(9);
                    logoIv.setOutlineProvider(new ViewOutlineProvider(){
                        @Override public void getOutline(View view,Outline outline){
                            outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),markRadius);
                        }
                    });
                    logoIv.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                    LinearLayout.LayoutParams lLp=new LinearLayout.LayoutParams(dp(portraitMobile?34:30),dp(portraitMobile?34:30));
                    lLp.rightMargin=dp(9);
                    brandLockup.addView(logoIv,lLp);
                }
            }
            LinearLayout brandTextCol=new LinearLayout(host);
            brandTextCol.setOrientation(LinearLayout.VERTICAL);
            android.text.SpannableString brandSp=new android.text.SpannableString("Rudra Retro");
            brandSp.setSpan(new android.text.style.ForegroundColorSpan(activeThemeAccent),6,brandSp.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            TextView brandTitle=arcadeText("",portraitMobile?16:14,0xFFF5F5F7);
            brandTitle.setText(brandSp);
            brandTitle.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            brandTitle.setLetterSpacing(-0.02f);
            brandTitle.setSingleLine(true);
            brandTitle.setIncludeFontPadding(false);
            brandTitle.setPadding(0,0,dp(4),0);
            MenuTypography.skip(brandTitle);
            brandTextCol.addView(brandTitle,new LinearLayout.LayoutParams(portraitMobile?-1:-2,-2));
            int nonZeroConsoles=0;
            for(Integer cv:platformCounts.values())if(cv!=null&&cv>0)nonZeroConsoles++;
            String liveSub;
            if("All".equals(filter)){
                liveSub=collection.size()+" games · "+nonZeroConsoles+(nonZeroConsoles==1?" console":" consoles");
            }else if("Favorites".equals(filter)){
                liveSub="Favorites · "+games.size()+(games.size()==1?" game":" games");
            }else{
                liveSub=platformBadge(filter)+" · "+games.size()+(games.size()==1?" game":" games");
            }
            TextView subStats=arcadeText(liveSub,11,0xA8B8C6D8);
            subStats.setFontFeatureSettings("tnum");
            subStats.setSingleLine(true);
            subStats.setEllipsize(android.text.TextUtils.TruncateAt.END);
            subStats.setIncludeFontPadding(false);
            MenuTypography.skip(subStats);
            LinearLayout.LayoutParams ssLp=new LinearLayout.LayoutParams(-2,-2);
            ssLp.topMargin=dp(1);
            brandTextCol.addView(subStats,ssLp);
            brandLockup.addView(brandTextCol,portraitMobile?new LinearLayout.LayoutParams(0,-2,1f):new LinearLayout.LayoutParams(-2,-2));
            LinearLayout.LayoutParams btLp=portraitMobile
                    ?new LinearLayout.LayoutParams(0,-2,1f)
                    :new LinearLayout.LayoutParams(-2,-2);
            btLp.rightMargin=dp(portraitMobile?8:14);
            top.addView(brandLockup,btLp);
        }
        TextView systemDropdown=libraryButton(activeShort+"  ▾",null);
        systemDropdown.setSingleLine(true);systemDropdown.setSelected(true);
        if(touchMobile){
            themedButtons.remove(systemDropdown);
            MenuTypography.skip(systemDropdown);
            systemDropdown.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            systemDropdown.setShadowLayer(0f,0f,0f,Color.TRANSPARENT);
            systemDropdown.setBackground(mobileTintedPillBackground(activeThemeAccent));
            systemDropdown.setTextColor(0xFFF8FAFC);
            android.graphics.Bitmap pillHw="All".equals(filter)||"Favorites".equals(filter)?null:ConsoleGlyphDrawable.hardwareBitmap(host,filter);
            int badgePx=dp(22);
            if(pillHw!=null){
                android.graphics.drawable.BitmapDrawable bd=new android.graphics.drawable.BitmapDrawable(host.getResources(),pillHw);
                bd.setBounds(0,0,badgePx,badgePx);
                systemDropdown.setCompoundDrawables(bd,null,null,null);
            }else{
                ConsoleGlyphDrawable activeBadge=new ConsoleGlyphDrawable("All".equals(filter)?"All Consoles":filter,uiDensity,true);
                activeBadge.setBounds(0,0,badgePx,badgePx);
                systemDropdown.setCompoundDrawables(activeBadge,null,null,null);
            }
            systemDropdown.setCompoundDrawablePadding(dp(7));
        }else{
            systemDropdown.setBackground(retroNeonSelectionBackground());
            applyRetroNeonText(systemDropdown);
        }
        systemDropdown.setMinHeight(pillMinH);systemDropdown.setTextSize(11.5f);systemDropdown.setPadding(touchMobile?dp(8):pillPadH,dp(4),pillPadH,dp(4));
        systemDropdown.setContentDescription("Filter console. Current: "+dropdownLabels.get(selectedFilterIdx));
        systemDropdown.setOnClickListener(v->showRetroDropdown(systemDropdown,dropdownLabels,selectedFilterIdx,pick->{
            filter=filterValues.get(pick);
            showGames(all,true);
        }));
        LinearLayout.LayoutParams sysLp=new LinearLayout.LayoutParams(-2,touchMobile?pillMinH:-2);sysLp.rightMargin=dp(portraitMobile?6:(touchMobile?8:6));
        filterHost.addView(systemDropdown,sysLp);
        final TextView activeSystem=systemDropdown;
        activeSystemButton=systemDropdown;
        TextView clearFilterChip=null;
        if(!"All".equals(filter)&&!touchMobile){
            clearFilterChip=libraryButton("×",v->{filter="All";showGames(all,true);});
            clearFilterChip.setSingleLine(true);clearFilterChip.setGravity(Gravity.CENTER);
            clearFilterChip.setMinHeight(pillMinH);clearFilterChip.setMinWidth(pillMinH);
            clearFilterChip.setTextSize(13f);clearFilterChip.setPadding(dp(8),dp(2),dp(8),dp(2));
            clearFilterChip.setContentDescription("Reset console filter to All Consoles");
            LinearLayout.LayoutParams cfLp=new LinearLayout.LayoutParams(-2,-2);cfLp.rightMargin=dp(6);
            filterHost.addView(clearFilterChip,cfLp);
        }

        String[] sortShort={"A–Z","Recent","Favorites"};
        List<String> sortMenu=Arrays.asList("Sort: A–Z (Alphabetical)","Sort: Recently Played","Sort: Favorites First");
        TextView sortAction=libraryButton(sortShort[Math.max(0,Math.min(2,sortMode))]+"  ▾",null);
        if(touchMobile){
            themedButtons.remove(sortAction);
            MenuTypography.skip(sortAction);
            sortAction.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            sortAction.setShadowLayer(0f,0f,0f,Color.TRANSPARENT);
            sortAction.setBackground(mobileMattePillBackground(false));
            sortAction.setTextColor(0xFFE4E4E7);
        }
        sortAction.setMinHeight(pillMinH);sortAction.setTextSize(11.5f);sortAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));sortAction.setSingleLine(true);
        sortAction.setContentDescription("Change sort order. Current: "+sortShort[Math.max(0,Math.min(2,sortMode))]);
        sortAction.setOnClickListener(v->showRetroDropdown(sortAction,sortMenu,sortMode,pick->{
            sortMode=pick;
            showGames(all,false);
        }));
        LinearLayout.LayoutParams sortLp=new LinearLayout.LayoutParams(-2,touchMobile?pillMinH:-2);sortLp.rightMargin=dp(portraitMobile?6:(touchMobile?8:6));
        filterHost.addView(sortAction,sortLp);
        final boolean gridMode=touchMobile&&portraitMobile;
        final String gameCountLabel=games.size()==1?"1 game":games.size()+" games";
        if(touchMobile){
            // 1-tap Favorites toggle pill
            final boolean favOn="Favorites".equals(filter);
            ImageView favPill=new ImageView(host);
            favPill.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_STAR,favOn?0xFFFCD34D:0xFFD4D4DC,favOn,uiDensity));
            favPill.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            android.graphics.drawable.GradientDrawable favBg=new android.graphics.drawable.GradientDrawable();
            favBg.setCornerRadius(dp(999));
            favBg.setColor(favOn?0x33F59E0B:0xBF181B24);
            favBg.setStroke(Math.max(1,dp(1)),favOn?0xCCFBBF24:0x28FFFFFF);
            favPill.setBackground(favBg);
            favPill.setClickable(true);favPill.setFocusable(true);
            favPill.setContentDescription(favOn?"Show all consoles":"Filter favorites");
            favPill.setOnClickListener(v->{filter=favOn?"All":"Favorites";showGames(all,false);});
            LinearLayout.LayoutParams fLp=new LinearLayout.LayoutParams(pillMinH,pillMinH);
            fLp.rightMargin=dp(portraitMobile?6:8);
            filterHost.addView(favPill,fLp);

            // 1-tap Random Game quick-pick button
            ImageView dicePill=new ImageView(host);
            dicePill.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_DICE,activeThemeAccent,false,uiDensity));
            dicePill.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            android.graphics.drawable.GradientDrawable diceBg=new android.graphics.drawable.GradientDrawable();
            diceBg.setCornerRadius(dp(999));
            diceBg.setColor(0xBF181B24);
            diceBg.setStroke(Math.max(1,dp(1)),0x28FFFFFF);
            dicePill.setBackground(diceBg);
            dicePill.setClickable(true);dicePill.setFocusable(true);
            dicePill.setContentDescription("Pick a random game");
            dicePill.setOnClickListener(v->{
                if(games.isEmpty())return;
                int pick=quickPickRandom.nextInt(games.size());
                RetroLibrary.Game picked=games.get(pick);
                focusId=picked.id;
                if(gridMode&&activeGridView!=null){
                    activeGridView.smoothScrollToPosition(pick);
                }else if(gameList!=null){
                    gameList.setSelection(pick,true);
                }
                Toast.makeText(host,"Picked: "+cleanDisplayTitle(picked.title()),Toast.LENGTH_SHORT).show();
            });
            LinearLayout.LayoutParams dLp=new LinearLayout.LayoutParams(pillMinH,pillMinH);
            dLp.rightMargin=dp(portraitMobile?6:8);
            filterHost.addView(dicePill,dLp);

            if(portraitMobile)topRow2.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));
            TextView artPill=arcadeText("",10,0xFFD0D8E4);
            artPill.setFontFeatureSettings("tnum");
            artPill.setSingleLine(true);
            artPill.setIncludeFontPadding(false);
            artPill.setPadding(dp(9),dp(5),dp(9),dp(5));
            android.graphics.drawable.GradientDrawable apBg=new android.graphics.drawable.GradientDrawable();
            apBg.setCornerRadius(dp(999));apBg.setColor(0xBF181B24);apBg.setStroke(Math.max(1,dp(1)),(activeThemeAccent&0x00FFFFFF)|0x44000000);
            artPill.setBackground(apBg);
            artPill.setVisibility(View.GONE);
            MenuTypography.skip(artPill);
            LinearLayout.LayoutParams apLp=new LinearLayout.LayoutParams(-2,-2);
            apLp.rightMargin=portraitMobile?0:dp(8);
            filterHost.addView(artPill,apLp);
            autoArtPill=artPill;
        }

        if(!portraitMobile)top.addView(new View(host),new LinearLayout.LayoutParams(0,1,1));

        LinearLayout searchRow=new LinearLayout(host);searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPadding(dp(touchMobile?4:0),dp(touchMobile?5:3),dp(touchMobile?2:0),dp(touchMobile?8:6));
        searchRow.setClipChildren(false);searchRow.setClipToPadding(false);
        searchRow.setVisibility(searchExpanded?View.VISIBLE:View.GONE);
        LinearLayout searchWell=new LinearLayout(host);searchWell.setGravity(Gravity.CENTER_VERTICAL);
        final int searchRowH=dp(touchMobile?48:(compact?40:44));
        searchWell.setPadding(dp(touchMobile?14:11),0,dp(touchMobile?5:10),0);searchWell.setMinimumHeight(searchRowH);
        final CurvySearchWellDrawable curvyWell=touchMobile?new CurvySearchWellDrawable(uiDensity,10f,uiMotionAllowed()):null;
        final CurvySearchWellDrawable.FilterChipDrawable curvyFilterBg=touchMobile?new CurvySearchWellDrawable.FilterChipDrawable(uiDensity,8f,uiMotionAllowed()):null;
        if(touchMobile){
            searchWell.setBackground(curvyWell);
            curvyWell.attachTo(searchWell);
            curvyWell.setActive(searchExpanded);
        }else{
            searchWell.setBackground(latticeSearchWellDrawable(dp(10),uiDensity,false));
        }
        ImageView searchIcon=new ImageView(host);
        searchIcon.setImageDrawable(touchMobile?CurvySearchWellDrawable.searchIconDrawable(uiDensity):latticeMagnifierDrawable(uiDensity,0xFF8FB0C6));
        searchIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(dp(touchMobile?19:16),dp(touchMobile?19:16));
        iconLp.rightMargin=dp(touchMobile?10:8);
        searchWell.addView(searchIcon,iconLp);
        EditText searchInput=new EditText(host);searchInput.setId(View.generateViewId());searchInput.setSingleLine(true);
        searchInput.setText(query);searchInput.setTextColor(touchMobile?Color.WHITE:0xFFF5FAFF);
        searchInput.setHintTextColor(touchMobile?0xFFC0B9C0:0xFF8EAAC0);
        searchInput.setTextSize(touchMobile?14.5f:14f);searchInput.setHint(touchMobile?"Search...":"Find a game by title");
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
        searchInput.setPadding(0,0,dp(6),0);searchInput.setMinHeight(searchRowH);
        searchInput.setBackground(null);
        searchWell.addView(searchInput,new LinearLayout.LayoutParams(0,searchRowH,1));
        TextView searchHintChip=arcadeText("OK",9,activeThemeAccent);
        searchHintChip.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        searchHintChip.setIncludeFontPadding(false);
        searchHintChip.setPadding(dp(6),dp(3),dp(6),dp(3));
        searchHintChip.setBackground(surface(0xD80E1826,0xD80A121E,(activeThemeAccent&0x00FFFFFF)|0x66000000,5));
        searchHintChip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if(!touchMobile)searchWell.addView(searchHintChip,new LinearLayout.LayoutParams(-2,-2));
        if(touchMobile){
            View filterBtn=new View(host);
            filterBtn.setBackground(curvyFilterBg);
            filterBtn.setClickable(true);
            filterBtn.setFocusable(true);
            filterBtn.setContentDescription("Filter console. Current: "+dropdownLabels.get(selectedFilterIdx));
            filterBtn.setOnClickListener(v->showRetroDropdown(filterBtn,dropdownLabels,selectedFilterIdx,pick->{
                filter=filterValues.get(pick);
                showGames(all,true);
            }));
            curvyFilterBg.attachTo(filterBtn);
            curvyFilterBg.setActive(searchExpanded);
            LinearLayout.LayoutParams fbLp=new LinearLayout.LayoutParams(dp(36),dp(38));
            fbLp.leftMargin=dp(6);
            searchWell.addView(filterBtn,fbLp);
        }
        final android.graphics.drawable.Drawable wellNormal=searchWell.getBackground();
        final android.graphics.drawable.Drawable wellFocused=latticeSearchWellDrawable(dp(10),uiDensity,true);
        final android.graphics.drawable.Drawable iconNormal=searchIcon.getDrawable();
        final android.graphics.drawable.Drawable iconFocused=latticeMagnifierDrawable(uiDensity,activeThemeAccent);
        searchInput.setOnFocusChangeListener((v,focused)->{
            if(touchMobile){
                if(curvyWell!=null)curvyWell.setFocused(focused);
            }else{
                searchWell.setBackground(focused?wellFocused:wellNormal);
                searchIcon.setImageDrawable(focused?iconFocused:iconNormal);
                searchHintChip.setTextColor(focused?activeThemeAccent:0xFF9AC5DC);
            }
        });
        searchRow.addView(searchWell,new LinearLayout.LayoutParams(0,searchRowH,1));
        TextView clearSearch=libraryButton("×",view->{query="";searchInput.setText("");focusSearchOnShow=true;showGames(all,true);});
        if(touchMobile){
            clearSearch.setBackground(mobileMattePillBackground(false));
            themedButtons.remove(clearSearch);
            clearSearch.setTextColor(0xFFE8E8EE);
        }
        clearSearch.setMinWidth(searchRowH);clearSearch.setMinHeight(searchRowH);clearSearch.setContentDescription("Clear game search");
        LinearLayout.LayoutParams clearLp=new LinearLayout.LayoutParams(searchRowH,searchRowH);clearLp.leftMargin=dp(6);searchRow.addView(clearSearch,clearLp);
        TextView searchAction=libraryButton(searchExpanded?"Done":query.isEmpty()?"Search":"Search · "+query,null);
        searchAction.setMinHeight(pillMinH);searchAction.setTextSize(11.5f);searchAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));searchAction.setSingleLine(true);searchAction.setEllipsize(android.text.TextUtils.TruncateAt.END);
        searchAction.setMaxWidth(dp(160));searchAction.setContentDescription(searchExpanded?"Apply search and close search field":query.isEmpty()?"Search games":"Search games. Current query: "+query);
        searchInput.setOnEditorActionListener((view,id,event)->{
            if(id!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;
            query=searchInput.getText().toString().trim();focusSearchOnShow=true;showGames(all,true);return true;
        });

        LinearLayout topActions=new LinearLayout(host);topActions.setGravity(Gravity.CENTER_VERTICAL);
        if(touchMobile){
            // Compact grouped smoked-glass command dock with crisp top specular rim
            android.graphics.drawable.GradientDrawable dockBg=new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xE01C1E26,0xE4121318});
            dockBg.setCornerRadius(dp(999));
            dockBg.setStroke(Math.max(1,dp(1)),0x2CFFFFFF);
            topActions.setBackground(dockBg);
            topActions.setElevation(dp(4));
            topActions.setPadding(dp(3),dp(3),dp(3),dp(3));
            final int dockBtn=dp(40);
            if(searchExpanded){
                themedButtons.remove(searchAction);
                MenuTypography.skip(searchAction);
                searchAction.setText("Done");
                searchAction.setTextSize(11.5f);
                searchAction.setTextColor(0xFF0A0D12);
                android.graphics.drawable.GradientDrawable doneBg=new android.graphics.drawable.GradientDrawable();
                doneBg.setCornerRadius(dp(999));
                doneBg.setColor(activeThemeAccent);
                searchAction.setBackground(doneBg);
                searchAction.setPadding(dp(12),0,dp(12),0);
                searchAction.setMinHeight(dockBtn);
                searchAction.setMinimumHeight(dockBtn);
                searchAction.setGravity(Gravity.CENTER);
                topActions.addView(searchAction,new LinearLayout.LayoutParams(-2,dockBtn));
            }else{
                searchAction.setVisibility(View.GONE);
                ImageView searchDock=new ImageView(host);
                searchDock.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_SEARCH,query.isEmpty()?0xFFE2E8F0:activeThemeAccent,false,uiDensity));
                searchDock.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                searchDock.setClickable(true);searchDock.setFocusable(true);
                searchDock.setContentDescription(query.isEmpty()?"Search games":"Search games. Current query: "+query);
                searchDock.setOnClickListener(v->{searchExpanded=true;focusSearchOnShow=true;showGames(all,true);});
                topActions.addView(searchDock,new LinearLayout.LayoutParams(dockBtn,dockBtn));
            }
            topActions.addView(makeDockDivider());
            ImageView pairDock=new ImageView(host);
            pairDock.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_PAIR,0xFFD6DEE8,false,uiDensity));
            pairDock.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            pairDock.setClickable(true);pairDock.setFocusable(true);
            pairDock.setContentDescription("Connect or manage the phone gamepad");
            pairDock.setOnClickListener(v->pairPhones());
            topActions.addView(pairDock,new LinearLayout.LayoutParams(dockBtn,dockBtn));
            topActions.addView(makeDockDivider());
            ImageView settingsDock=new ImageView(host);
            settingsDock.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_SETTINGS,0xFFD6DEE8,false,uiDensity));
            settingsDock.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            settingsDock.setClickable(true);settingsDock.setFocusable(true);
            settingsDock.setContentDescription("Open Retro settings");
            settingsDock.setOnClickListener(v->settings());
            topActions.addView(settingsDock,new LinearLayout.LayoutParams(dockBtn,dockBtn));
            topActions.addView(makeDockDivider());
            ImageView closeDock=new ImageView(host);
            closeDock.setImageDrawable(new HeaderIconDrawable(HeaderIconDrawable.ICON_CLOSE,0xFFE2E8F0,false,uiDensity));
            closeDock.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            closeDock.setClickable(true);closeDock.setFocusable(true);
            closeDock.setContentDescription("Close library");
            closeDock.setOnClickListener(v->dismiss());
            topActions.addView(closeDock,new LinearLayout.LayoutParams(dockBtn,dockBtn));
        }
        LinearLayout.LayoutParams searchLp=new LinearLayout.LayoutParams(-2,-2);
        searchLp.rightMargin=dp(6);
        if(!touchMobile)topActions.addView(searchAction,searchLp);
        TextView themeAction=libraryButton(quickThemeLabel(),view->cycleQuickTheme());
        themeQuickPill=themeAction;
        themeAction.setSingleLine(true);themeAction.setEllipsize(android.text.TextUtils.TruncateAt.END);
        themeAction.setTextSize(11.5f);themeAction.setMinHeight(pillMinH);themeAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));
        themeAction.setMaxWidth(dp(170));
        themeAction.setTextColor(THEME_ACCENTS[themeIdx]);
        themeAction.setContentDescription("Switch Retro Station theme or Auto mode");
        LinearLayout.LayoutParams themeLp=new LinearLayout.LayoutParams(-2,-2);themeLp.rightMargin=dp(6);
        if(!touchMobile)topActions.addView(themeAction,themeLp);
        TextView rouletteAction=libraryButton("Roulette",null);
        rouletteAction.setSingleLine(true);rouletteAction.setTextSize(11.5f);rouletteAction.setMinHeight(pillMinH);rouletteAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));
        rouletteAction.setContentDescription("Spin roulette to pick a random game");
        rouletteAction.setOnClickListener(v->runArcadeRoulette(games,selectedPlayAction));
        LinearLayout.LayoutParams rouletteLp=new LinearLayout.LayoutParams(-2,-2);rouletteLp.rightMargin=dp(6);
        if(!touchMobile)topActions.addView(rouletteAction,rouletteLp);
        TextView controller=libraryButton("Controller",view->pairPhones());
        controller.setSingleLine(true);controller.setEllipsize(android.text.TextUtils.TruncateAt.END);
        controller.setTextSize(11.5f);controller.setMinHeight(pillMinH);controller.setPadding(pillPadH,dp(4),pillPadH,dp(4));
        controller.setMaxWidth(dp(130));controller.setContentDescription("Connect or manage the phone gamepad");
        if(!touchMobile)topActions.addView(controller);
        final int[] resumeSlot={-1};
        TextView lastAction=null;
        if(lastPlayed!=null&&!touchMobile){
            lastAction=libraryButton("● Resume",view->{focusId=lastPlayed.id;play(lastPlayed,resumeSlot[0]);});
            lastAction.setSingleLine(true);lastAction.setTextSize(11.5f);lastAction.setMinHeight(pillMinH);lastAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));
            lastAction.setTextColor(THEME_ACCENTS[themeIdx]);
            lastAction.setContentDescription("Play last game: "+lastPlayed.title());
            LinearLayout.LayoutParams lastLp=new LinearLayout.LayoutParams(-2,-2);lastLp.leftMargin=dp(6);
            topActions.addView(lastAction,lastLp);
        }
        top.addView(topActions);
        if(portraitMobile){
            arcade.addView(top,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout.LayoutParams r2WrapLp=new LinearLayout.LayoutParams(-1,-2);
            r2WrapLp.topMargin=dp(4);
            r2WrapLp.bottomMargin=dp(4);
            arcade.addView(topRow2,r2WrapLp);
        }else if(touchMobile){
            HorizontalScrollView topScroller=new HorizontalScrollView(host);
            topScroller.setHorizontalScrollBarEnabled(false);
            topScroller.setFillViewport(true);
            topScroller.addView(top,new HorizontalScrollView.LayoutParams(-1,-2));
            arcade.addView(topScroller,new LinearLayout.LayoutParams(-1,-2));
        }else{
            arcade.addView(top);
        }
        arcade.addView(searchRow,new LinearLayout.LayoutParams(-1,-2));
        if(touchMobile&&!all.isEmpty()){
            startSilentCoverScraper(all);
        }
        systemDropdown.setNextFocusLeftId(lastAction!=null?lastAction.getId():controller.getId());
        if(clearFilterChip!=null){
            systemDropdown.setNextFocusRightId(clearFilterChip.getId());
            clearFilterChip.setNextFocusLeftId(systemDropdown.getId());
            clearFilterChip.setNextFocusRightId(sortAction.getId());
            sortAction.setNextFocusLeftId(clearFilterChip.getId());
        }else{
            systemDropdown.setNextFocusRightId(sortAction.getId());
            sortAction.setNextFocusLeftId(systemDropdown.getId());
        }
        sortAction.setNextFocusRightId(searchAction.getId());
        searchAction.setNextFocusLeftId(sortAction.getId());
        searchAction.setNextFocusRightId(themeAction.getId());
        themeAction.setNextFocusLeftId(searchAction.getId());
        themeAction.setNextFocusRightId(rouletteAction.getId());
        rouletteAction.setNextFocusLeftId(themeAction.getId());
        rouletteAction.setNextFocusRightId(controller.getId());
        searchInput.setNextFocusRightId(clearSearch.getId());searchInput.setNextFocusLeftId(searchAction.getId());searchInput.setNextFocusUpId(searchAction.getId());
        clearSearch.setNextFocusLeftId(searchInput.getId());clearSearch.setNextFocusRightId(searchAction.getId());
        clearSearch.setNextFocusUpId(searchAction.getId());
        controller.setNextFocusLeftId(rouletteAction.getId());
        if(lastAction!=null){controller.setNextFocusRightId(lastAction.getId());lastAction.setNextFocusLeftId(controller.getId());lastAction.setNextFocusRightId(systemDropdown.getId());}
        else controller.setNextFocusRightId(systemDropdown.getId());

        LinearLayout body=new LinearLayout(host);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bodyLp=touchMobile?new LinearLayout.LayoutParams(-1,0,1f):new LinearLayout.LayoutParams(-1,-2);
        bodyLp.topMargin=dp(touchMobile?6:4);

        TextView emptyAddFolder=null;
        TextView[] detailActionsRef=null;
        if(games.isEmpty()){
            LinearLayout emptyState=new LinearLayout(host);emptyState.setOrientation(LinearLayout.VERTICAL);
            emptyState.setGravity(Gravity.CENTER_VERTICAL);emptyState.setPadding(dp(24),dp(18),dp(24),dp(18));
            emptyState.setBackground(topLitObsidianCardDrawable(dp(16),uiDensity,0xFF48F0C8));
            FrameLayout emptyAnchor=new FrameLayout(host);
            android.graphics.drawable.GradientDrawable anchorBg=new android.graphics.drawable.GradientDrawable();
            anchorBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            anchorBg.setColor(0x1C48F0C8);
            anchorBg.setStroke(Math.max(1,dp(1)),0x7A48F0C8);
            emptyAnchor.setBackground(anchorBg);
            ImageView anchorGlyph=new ImageView(host);
            anchorGlyph.setImageDrawable(all.isEmpty()
                    ?new DetoxCheckBadgeDrawable(0xFF48F0C8,uiDensity)
                    :latticeMagnifierDrawable(uiDensity,0xFF48F0C8));
            anchorGlyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            int gSize=all.isEmpty()?dp(24):dp(18);
            emptyAnchor.addView(anchorGlyph,new FrameLayout.LayoutParams(gSize,gSize,Gravity.CENTER));
            LinearLayout.LayoutParams anchorLp=new LinearLayout.LayoutParams(dp(40),dp(40));
            anchorLp.bottomMargin=dp(12);
            emptyState.addView(emptyAnchor,anchorLp);
            TextView empty=arcadeText(all.isEmpty()?"Your game shelf is ready.":"No games in this view.",18,0xFFF5FAFF);
            empty.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));emptyState.addView(empty);
            TextView guidance=arcadeText(all.isEmpty()?"Add a game folder to begin (NES, SNES, GBA, GB/GBC, Sega, Arcade, or PlayStation).":"Try All or change your search.",13,0xFFC9EAF5);
            guidance.setPadding(0,dp(5),0,dp(12));emptyState.addView(guidance);
            if(all.isEmpty()){
                TextView addFolder=libraryButton("Add game folder",view->{foldersOpenedFromLibrary=true;folders();});
                emptyAddFolder=addFolder;
                emptyState.addView(addFolder,new LinearLayout.LayoutParams(-2,-2));
            }
            body.addView(emptyState,new LinearLayout.LayoutParams(-1,dp(shortPhone?186:(compact?230:284))));
        }else{
            int chosen=0;for(int i=0;i<games.size();i++)if(games.get(i).id.equals(focusId)){chosen=i;break;}
            FrameLayout detailSurface=new FrameLayout(host);
            selectedDetailSurface=detailSurface;
            if(touchMobile){
                detailSurface.setClipChildren(false);
                detailSurface.setClipToPadding(false);
                detailSurface.setElevation(dp(12));
                int initTone=games.isEmpty()?THEME_ACCENTS[themeIdx]:fallbackArtworkAccent(games.get(chosen).platform);
                Integer cachedInit=games.isEmpty()?null:artAccents.get(games.get(chosen).id);
                if(cachedInit!=null)initTone=cachedInit;
                lastAppliedAccent=initTone;
                detailSurface.setBackground(buildMobileDockBackground(initTone));
                // Crisp 1px top specular glass rim highlight (matches Rudra Radio Option A)
                View dockRim=new View(host);
                android.graphics.drawable.GradientDrawable rimGrad=new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{0x00FFFFFF,0x52FFFFFF,0x00FFFFFF});
                dockRim.setBackground(rimGrad);
                FrameLayout.LayoutParams rimLp=new FrameLayout.LayoutParams(-1,Math.max(1,dp(1)),Gravity.TOP);
                rimLp.leftMargin=dp(22);rimLp.rightMargin=dp(22);
                detailSurface.addView(dockRim,rimLp);
            }else{
                detailSurface.setBackground(retroDetailSurface());
            }
            LinearLayout detail=new LinearLayout(host);
            detail.setClipChildren(false);
            detail.setClipToPadding(false);
            detail.setOrientation(portraitMobile?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
            detail.setGravity(portraitMobile?Gravity.NO_GRAVITY:Gravity.CENTER_VERTICAL);
            detail.setPadding(dp(portraitMobile?13:(touchMobile?14:12)),dp(portraitMobile?12:(compact?8:10)),dp(portraitMobile?13:(touchMobile?14:12)),dp(portraitMobile?12:(compact?8:10)));
            detailSurface.addView(detail,new FrameLayout.LayoutParams(-1,portraitMobile?-2:-1));

            LinearLayout heroTop=portraitMobile?new LinearLayout(host):detail;
            if(portraitMobile){heroTop.setOrientation(LinearLayout.HORIZONTAL);heroTop.setGravity(Gravity.CENTER_VERTICAL);}

            FrameLayout coverFrame=new FrameLayout(host);
            selectedCoverFrame=coverFrame;
            if(touchMobile){
                android.graphics.drawable.GradientDrawable cleanRim=new android.graphics.drawable.GradientDrawable();
                cleanRim.setColor(0xFF1B1B20);
                cleanRim.setCornerRadius(dp(10));
                cleanRim.setStroke(Math.max(1,dp(1)),0x38FFFFFF);
                coverFrame.setBackground(cleanRim);
                coverFrame.setElevation(dp(8));
                coverFrame.setPadding(dp(1),dp(1),dp(1),dp(1));
            }else{
                final int initialBeamAccent=host.getSharedPreferences("config",0).getBoolean("detoxGlobalThemeActive",false)
                        ?DetoxThemeEngine.accent(host):fallbackArtworkAccent(games.get(chosen).platform);
                final boolean coverBeamAllowed=motionAllowed()&&!DetoxSmartEngine.isLowRamDevice(host);
                final DetoxFlipBeamDrawable coverBeam=new DetoxFlipBeamDrawable(dp(12),host.getResources().getDisplayMetrics().density,false,coverBeamAllowed);
                coverBeam.setAccent(initialBeamAccent);
                coverFrame.setBackground(coverBeam);
                coverFrame.setPadding(dp(3),dp(3),dp(3),dp(3));
                coverFrame.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                    @Override public void onViewAttachedToWindow(View v){if(coverBeamAllowed)coverBeam.start();}
                    @Override public void onViewDetachedFromWindow(View v){coverBeam.stop();}
                });
            }
            LinearLayout.LayoutParams coverLp=new LinearLayout.LayoutParams(
                    dp(portraitMobile?60:(touchMobile?(shortPhone?50:57):(compact?66:78))),
                    dp(portraitMobile?80:(touchMobile?(shortPhone?66:76):(compact?90:106))));
            coverLp.rightMargin=dp(portraitMobile?13:14);
            selectedCover=new ImageView(host);
            selectedCover.setScaleType(touchMobile?ImageView.ScaleType.CENTER_CROP:ImageView.ScaleType.FIT_CENTER);
            if(!touchMobile)selectedCover.setBackground(surface(0xFF0E1624,0xFF0A101B,0x28FFFFFF,9));
            selectedCover.setContentDescription("Selected game cover art");
            coverFrame.addView(selectedCover,new FrameLayout.LayoutParams(-1,-1));
            selectedCoverFoil=new CoverFoilDrawable(dp(8));
            coverFrame.setForeground(selectedCoverFoil);
            selectedCoverBack=arcadeText("",11,0xFFE6F4FF);
            selectedCoverBack.setGravity(Gravity.CENTER);
            selectedCoverBack.setPadding(dp(6),dp(6),dp(6),dp(6));
            selectedCoverBack.setBackground(surface(0xE8101827,0xF00B111C,0x2EFFFFFF,9));
            selectedCoverBack.setVisibility(View.GONE);
            coverFrame.addView(selectedCoverBack,new FrameLayout.LayoutParams(-1,-1));
            coverFrame.setClickable(true);
            coverFrame.setFocusable(false);
            coverFrame.setOnClickListener(v->flipSelectedCover());
            heroTop.addView(coverFrame,coverLp);

            LinearLayout copy=new LinearLayout(host);copy.setOrientation(LinearLayout.VERTICAL);
            copy.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams copyLp=new LinearLayout.LayoutParams(0,-2,1);
            copyLp.rightMargin=portraitMobile?0:dp(14);
            heroTop.addView(copy,copyLp);
            LinearLayout badgeRow=new LinearLayout(host);badgeRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView systemBadge=arcadeText("",11,THEME_ACCENTS[themeIdx]);
            systemBadge.setTypeface(CartridgeCover.TITLE_TYPEFACE);systemBadge.setIncludeFontPadding(false);
            systemBadge.setSingleLine(true);systemBadge.setGravity(Gravity.CENTER);
            if(touchMobile){
                systemBadge.setPadding(dp(8),dp(3),dp(8),dp(3));
                android.graphics.drawable.GradientDrawable mb=new android.graphics.drawable.GradientDrawable();
                mb.setColor((THEME_ACCENTS[themeIdx]&0x00FFFFFF)|0x24000000);
                mb.setStroke(Math.max(1,dp(1)),(THEME_ACCENTS[themeIdx]&0x00FFFFFF)|0x66000000);
                mb.setCornerRadius(dp(6));
                systemBadge.setBackground(mb);
            }else{
                systemBadge.setPadding(dp(18),dp(3),dp(12),dp(3));
                GlassStatusChipDrawable sysChip=new GlassStatusChipDrawable(THEME_ACCENTS[themeIdx],THEME_ACCENTS[themeIdx],uiDensity);
                sysChip.setDotVisible(true);
                systemBadge.setBackground(sysChip);
            }
            selectedSystemBadge=systemBadge;
            badgeRow.addView(systemBadge,new LinearLayout.LayoutParams(-2,-2));
            TextView favBadge=arcadeText("Favorite",11,0xFFFFDFA8);
            favBadge.setTypeface(CartridgeCover.TITLE_TYPEFACE);favBadge.setIncludeFontPadding(false);
            favBadge.setPadding(dp(touchMobile?8:18),dp(3),dp(touchMobile?8:10),dp(3));
            if(touchMobile){
                android.graphics.drawable.GradientDrawable fb=new android.graphics.drawable.GradientDrawable();
                fb.setColor(0x28FFD08A);fb.setCornerRadius(dp(6));fb.setStroke(Math.max(1,dp(1)),0x55FFD08A);
                favBadge.setBackground(fb);
            }else{
                GlassStatusChipDrawable favChip=new GlassStatusChipDrawable(0xFFFFD08A,0xFFFFD08A,uiDensity);
                favChip.setDotVisible(true);
                favBadge.setBackground(favChip);
            }
            favBadge.setVisibility(View.GONE);
            selectedFavBadge=favBadge;
            LinearLayout.LayoutParams favLp=new LinearLayout.LayoutParams(-2,-2);favLp.leftMargin=dp(6);
            badgeRow.addView(favBadge,favLp);
            TextView detailMeta=arcadeText("",compact?10:11,touchMobile?0xFF8E8E98:0xFFC9EAF5);detailMeta.setFontFeatureSettings("tnum");detailMeta.setSingleLine(true);
            detailMeta.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams metaLp=new LinearLayout.LayoutParams(0,-2,1);metaLp.leftMargin=dp(8);
            badgeRow.addView(detailMeta,metaLp);
            LinearLayout.LayoutParams badgeRowLp=new LinearLayout.LayoutParams(-1,-2);badgeRowLp.bottomMargin=dp(4);
            copy.addView(badgeRow,badgeRowLp);
            TextView detailTitle=arcadeText("",portraitMobile?16:(touchMobile?17:(compact?15:18)),touchMobile?0xFFF5F5F7:0xFFF7FBFF);
            detailTitle.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            if(touchMobile)detailTitle.setLetterSpacing(-0.02f);
            else applyRetroNeonText(detailTitle);
            if(portraitMobile){detailTitle.setSingleLine(false);detailTitle.setMaxLines(2);}
            else detailTitle.setSingleLine(true);
            detailTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            copy.addView(detailTitle,new LinearLayout.LayoutParams(-1,-2));
            if(portraitMobile)detail.addView(heroTop,new LinearLayout.LayoutParams(-1,-2));

            LinearLayout actions=new LinearLayout(host);actions.setGravity(Gravity.CENTER_VERTICAL);
            if(touchMobile){actions.setClipChildren(false);actions.setClipToPadding(false);}
            TextView playAction=libraryButton("Play",view->{RetroLibrary.Game selected=selectedGame;if(selected!=null)play(selected,selectedResumeSlot);});
            themedButtons.remove(playAction);
            activePlayButton=playAction;
            if(touchMobile){
                MenuTypography.skip(playAction);
                if(playVoltageDrawable!=null)playVoltageDrawable.stop();
                VoltageButtonDrawable vBtn=new VoltageButtonDrawable(uiDensity);
                vBtn.setMotionAllowed(uiMotionAllowed());
                playVoltageDrawable=vBtn;
                playAction.setBackground(vBtn);
                vBtn.start();
                playAction.setTextColor(Color.WHITE);
                playAction.setShadowLayer(0f,0f,0f,Color.TRANSPARENT);
                playAction.setIncludeFontPadding(false);
                HeaderIconDrawable playIco=new HeaderIconDrawable(HeaderIconDrawable.ICON_PLAY,Color.WHITE,true,uiDensity);
                playIco.setBounds(0,0,dp(13),dp(13));
                playAction.setCompoundDrawables(playIco,null,null,null);
                playAction.setCompoundDrawablePadding(dp(5));
            }else{
                playAction.setMinWidth(dp(116));
                playAction.setMinHeight(dp(42));
                playAction.setPadding(dp(18),dp(4),dp(18),dp(8));
                playAction.setBackground(retroPrimaryPlayBackground());
                playAction.setTextColor(new android.content.res.ColorStateList(
                        new int[][]{new int[]{android.R.attr.state_focused},new int[]{android.R.attr.state_pressed},new int[0]},
                        new int[]{0xFF04151C,0xFF04151C,0xFFEBF8FF}));
            }
            playAction.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            selectedPlayAction=playAction;
            TextView cheatsAction=libraryButton("Cheats",view->{RetroLibrary.Game selected=selectedGame;if(selected!=null)cheats(selected);});
            TextView coverAction=libraryButton(portraitMobile?"Art":"Box art",view->{RetroLibrary.Game selected=selectedGame;if(selected!=null)artworkOptions(selected,this::show);});
            TextView moreAction=libraryButton("More",view->{RetroLibrary.Game selected=selectedGame;if(selected!=null){focusId=selected.id;showGameOptionsPopup(selected,view);}});
            moreAction.setContentDescription("More options for selected game");
            if(touchMobile){
                int[] icoKinds={HeaderIconDrawable.ICON_CHEATS,HeaderIconDrawable.ICON_ART,HeaderIconDrawable.ICON_MORE};
                TextView[] secBtns={cheatsAction,coverAction,moreAction};
                for(int si=0;si<secBtns.length;si++){
                    HeaderIconDrawable siIco=new HeaderIconDrawable(icoKinds[si],0xFFD8DEE8,false,uiDensity);
                    siIco.setBounds(0,0,dp(14),dp(14));
                    secBtns[si].setCompoundDrawables(siIco,null,null,null);
                    secBtns[si].setCompoundDrawablePadding(dp(5));
                }
            }
            TextView[] detailButtons=new TextView[]{playAction,cheatsAction,coverAction,moreAction};
            detailActionsRef=detailButtons;
            for(int i=0;i<detailButtons.length;i++){
                TextView button=detailButtons[i];button.setMaxLines(1);
                button.setEllipsize(android.text.TextUtils.TruncateAt.END);
                if(portraitMobile){
                    button.setMinimumWidth(0);button.setMinWidth(0);
                    if(i==0){
                        button.setTextSize(12.5f);
                        button.setMinHeight(dp(42));
                        button.setPadding(dp(12),dp(0),dp(12),dp(2));
                    }else{
                        themedButtons.remove(button);
                        button.setBackground(buildMobileDockChipBackground());
                        button.setTextColor(0xFFE8ECF2);
                        button.setTextSize(11.5f);
                        button.setMinHeight(dp(40));
                        button.setPadding(dp(8),dp(4),dp(8),dp(4));
                    }
                    LinearLayout.LayoutParams actionLp=new LinearLayout.LayoutParams(0,-2,i==0?1.35f:0.96f);
                    if(i>0)actionLp.leftMargin=dp(6);
                    actions.addView(button,actionLp);
                }else{
                    if(i==0){
                        button.setTextSize(touchMobile?13.5f:12.5f);
                        button.setMinHeight(dp(touchMobile?44:42));
                        button.setMinWidth(dp(touchMobile?102:116));
                        button.setPadding(dp(touchMobile?22:18),dp(touchMobile?0:4),dp(touchMobile?22:18),dp(touchMobile?3:8));
                    }else{
                        if(touchMobile){
                            themedButtons.remove(button);
                            button.setBackground(buildMobileDockChipBackground());
                            button.setTextColor(0xFFE8ECF2);
                        }
                        button.setTextSize(touchMobile?12f:11.5f);
                        button.setMinHeight(dp(touchMobile?40:pillMinH));
                        button.setPadding(dp(touchMobile?15:pillPadH),dp(4),dp(touchMobile?15:pillPadH),dp(4));
                    }
                    LinearLayout.LayoutParams actionLp=new LinearLayout.LayoutParams(-2,-2);
                    if(i>0)actionLp.leftMargin=dp(touchMobile?10:6);
                    actions.addView(button,actionLp);
                }
            }
            LinearLayout.LayoutParams actionsLp=portraitMobile
                    ?new LinearLayout.LayoutParams(-1,-2)
                    :new LinearLayout.LayoutParams(-2,-2);
            if(portraitMobile)actionsLp.topMargin=dp(15);
            detail.addView(actions,actionsLp);

            int cardW=dp(touchMobile?(shortPhone?110:128):(compact?104:124));
            int cardH=dp(touchMobile?(shortPhone?158:188):(compact?128:146));
            int cardSpacing=dp(touchMobile?14:(compact?10:12));
            RetroShelfView shelf=new RetroShelfView(host,cardW,cardH,cardSpacing,new GameShelfAdapter(games,compact,touchMobile,shortPhone));
            shelf.setId(View.generateViewId());
            body.setClipChildren(gridMode||!touchMobile);
            gameList=shelf;

            LinearLayout.LayoutParams shelfLp=touchMobile&&(gridMode||!portraitMobile)
                    ?new LinearLayout.LayoutParams(-1,0,1f)
                    :new LinearLayout.LayoutParams(-1,shelfHeight);
            shelfLp.topMargin=dp(touchMobile?4:(compact?6:10));
            if(gridMode){
                android.widget.GridView grid=new android.widget.GridView(host);
                grid.setNumColumns(isPortraitOrient?3:(shortPhone?4:5));
                grid.setHorizontalSpacing(isPortraitOrient?dp(10):cardSpacing);
                grid.setVerticalSpacing(dp(12));
                grid.setStretchMode(android.widget.GridView.STRETCH_COLUMN_WIDTH);
                grid.setColumnWidth(dp(isPortraitOrient?92:(shortPhone?104:116)));
                grid.setVerticalScrollBarEnabled(false);
                grid.setClipChildren(true);
                grid.setClipToPadding(true);
                grid.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
                final GameShelfAdapter gridAdapter=new GameShelfAdapter(games,compact,touchMobile,shortPhone);
                activeGridView=grid;
                activeGridAdapter=gridAdapter;
                grid.setAdapter(gridAdapter);
                grid.setOnItemClickListener((parent,view,position,id)->{
                    if(position>=0&&position<games.size()){
                        RetroLibrary.Game picked=games.get(position);
                        if(selectedGame!=null&&selectedGame.id.equals(picked.id))playSelected(picked);
                        else{
                            updateSelectedGame(picked,detailTitle,detailMeta,playAction,cheatsAction,coverAction,dialog!=null&&dialog.isShowing()?dialog:null);
                            gridAdapter.notifyDataSetChanged();
                        }
                    }
                });
                grid.setOnItemLongClickListener((parent,view,position,id)->{
                    if(position>=0&&position<games.size()){focusId=games.get(position).id;details(games.get(position));}
                    return true;
                });
                shelf.setVisibility(View.GONE);
                body.addView(grid,shelfLp);
            }else{
                activeGridView=null;
                activeGridAdapter=null;
                body.addView(shelf,shelfLp);
            }
            LinearLayout.LayoutParams detailLp=new LinearLayout.LayoutParams(-1,heroHeight);
            detailLp.topMargin=dp(touchMobile?10:(compact?6:10));
            body.addView(detailSurface,detailLp);

            gameList.setSelection(chosen,false);
            gameList.setSelectionListener(index->{
                if(index>=0&&index<games.size()){
                    if(terrainView!=null){
                        terrainView.pauseDuringScroll(650L);
                        if(games.size()>1)terrainView.setParallaxFraction((index/(float)(games.size()-1))*2f-1f);
                    }
                    if(silkWaveView!=null&&games.size()>1){
                        silkWaveView.setParallaxFraction((index/(float)(games.size()-1))*2f-1f);
                    }
                    updateSelectedGame(games.get(index),detailTitle,detailMeta,playAction,cheatsAction,coverAction,dialog!=null&&dialog.isShowing()?dialog:null);
                }
            });
            gameList.setActivateListener(index->{if(index>=0&&index<games.size())playSelected(games.get(index));});
            gameList.setLongActivateListener(index->{
                if(index>=0&&index<games.size()){focusId=games.get(index).id;details(games.get(index));}
            });
            gameList.setOnKeyListener((view,key,event)->{
                if(key!=KeyEvent.KEYCODE_BUTTON_A&&key!=KeyEvent.KEYCODE_BUTTON_X&&key!=KeyEvent.KEYCODE_BUTTON_Y&&key!=KeyEvent.KEYCODE_MENU)return false;
                if(event.getAction()==KeyEvent.ACTION_UP&&!event.isCanceled()&&view==gameList){
                    int index=gameList.getSelectedItemPosition();
                    if(index>=0&&index<games.size()){
                        RetroLibrary.Game game=games.get(index);
                        if(key==KeyEvent.KEYCODE_BUTTON_A)playSelected(game);
                        else if(key==KeyEvent.KEYCODE_BUTTON_Y){focusId=game.id;final boolean wasFav=game.favorite;job(()->{library.favorite(game.id);invalidateLibraryCache();return wasFav?"Removed from favorites":"Added to favorites";},this::show);}
                        else{focusId=game.id;details(game);}
                    }
                }
                return true;
            });

            systemDropdown.setNextFocusDownId(gameList.getId());
            if(clearFilterChip!=null)clearFilterChip.setNextFocusDownId(gameList.getId());
            sortAction.setNextFocusDownId(gameList.getId());
            searchAction.setNextFocusDownId(searchExpanded?searchInput.getId():gameList.getId());
            searchInput.setNextFocusDownId(gameList.getId());clearSearch.setNextFocusDownId(gameList.getId());
            themeAction.setNextFocusDownId(gameList.getId());
            rouletteAction.setNextFocusDownId(gameList.getId());
            controller.setNextFocusDownId(gameList.getId());
            if(lastAction!=null)lastAction.setNextFocusDownId(gameList.getId());
            gameList.setNextFocusUpId(activeSystem.getId());
            gameList.setNextFocusDownId(playAction.getId());

            for(int i=0;i<detailButtons.length;i++){
                TextView button=detailButtons[i];
                button.setNextFocusUpId(gameList.getId());
                button.setNextFocusLeftId(i>0?detailButtons[i-1].getId():detailButtons[detailButtons.length-1].getId());
                button.setNextFocusRightId(i+1<detailButtons.length?detailButtons[i+1].getId():detailButtons[0].getId());
            }
            updateSelectedGame(games.get(chosen),detailTitle,detailMeta,playAction,cheatsAction,coverAction,null);
        }
        arcade.addView(body,bodyLp);

        LinearLayout footer=new LinearLayout(host);footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0,dp(compact?4:6),0,0);
        LinearLayout footerHints=new LinearLayout(host);footerHints.setOrientation(LinearLayout.HORIZONTAL);footerHints.setGravity(Gravity.CENTER_VERTICAL);
        TextView okChip=arcadeText("OK",9,THEME_ACCENTS[themeIdx]);
        okChip.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);okChip.setIncludeFontPadding(false);
        okChip.setPadding(dp(6),dp(2),dp(6),dp(2));
        okChip.setBackground(surface(0xB80E1826,0xB809101B,(THEME_ACCENTS[themeIdx]&0x00FFFFFF)|0x66000000,5));
        footerHints.addView(okChip,new LinearLayout.LayoutParams(-2,-2));
        TextView okLbl=arcadeText(" Hold: Options",11,0xB8CFE3F5);okLbl.setSingleLine(true);okLbl.setIncludeFontPadding(false);
        LinearLayout.LayoutParams okLblLp=new LinearLayout.LayoutParams(-2,-2);okLblLp.rightMargin=dp(12);
        footerHints.addView(okLbl,okLblLp);
        TextView yChip=arcadeText("Y",9,0xFFFFD08A);
        yChip.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);yChip.setIncludeFontPadding(false);
        yChip.setPadding(dp(6),dp(2),dp(6),dp(2));
        yChip.setBackground(surface(0xB80E1826,0xB809101B,0x66FFD08A,5));
        footerHints.addView(yChip,new LinearLayout.LayoutParams(-2,-2));
        TextView yLbl=arcadeText(" Favorite",11,0xB8CFE3F5);yLbl.setSingleLine(true);yLbl.setIncludeFontPadding(false);
        LinearLayout.LayoutParams yLblLp=new LinearLayout.LayoutParams(-2,-2);yLblLp.rightMargin=dp(14);
        footerHints.addView(yLbl,yLblLp);
        TextView countHint=arcadeText(gameCountLabel,11,0x88C8D8EA);
        countHint.setFontFeatureSettings("tnum");countHint.setSingleLine(true);countHint.setIncludeFontPadding(false);
        footerHints.addView(countHint,new LinearLayout.LayoutParams(-2,-2));
        footer.addView(footerHints,new LinearLayout.LayoutParams(0,-2,1));
        TextView settingsFooterAction=libraryButton(all.isEmpty()?"Add folder":"Settings",view->{if(all.isEmpty()){foldersOpenedFromLibrary=true;folders();}else settings();});
        settingsFooterAction.setSingleLine(true);settingsFooterAction.setTextSize(11.5f);
        settingsFooterAction.setMinHeight(pillMinH);settingsFooterAction.setPadding(pillPadH,dp(4),pillPadH,dp(4));
        LinearLayout.LayoutParams settingsFooterLp=new LinearLayout.LayoutParams(-2,-2);settingsFooterLp.rightMargin=dp(6);
        footer.addView(settingsFooterAction,settingsFooterLp);
        TextView closeFooterAction=libraryButton("Close",view->dismiss());
        closeFooterAction.setSingleLine(true);closeFooterAction.setTextSize(11.5f);
        closeFooterAction.setMinHeight(pillMinH);closeFooterAction.setPadding(dp(14),dp(4),dp(14),dp(4));
        footer.addView(closeFooterAction);
        if(!touchMobile)arcade.addView(footer,new LinearLayout.LayoutParams(-1,-2));

        settingsFooterAction.setNextFocusLeftId(closeFooterAction.getId());
        settingsFooterAction.setNextFocusRightId(closeFooterAction.getId());
        closeFooterAction.setNextFocusLeftId(settingsFooterAction.getId());
        closeFooterAction.setNextFocusRightId(settingsFooterAction.getId());
        settingsFooterAction.setNextFocusDownId(activeSystem.getId());
        closeFooterAction.setNextFocusDownId(activeSystem.getId());
        if(detailActionsRef!=null&&detailActionsRef.length>0){
            for(int i=0;i<detailActionsRef.length;i++){
                detailActionsRef[i].setNextFocusDownId(i==detailActionsRef.length-1?closeFooterAction.getId():settingsFooterAction.getId());
            }
            settingsFooterAction.setNextFocusUpId(detailActionsRef[0].getId());
            closeFooterAction.setNextFocusUpId(detailActionsRef[detailActionsRef.length-1].getId());
        }else if(emptyAddFolder!=null){
            emptyAddFolder.setNextFocusDownId(settingsFooterAction.getId());
            emptyAddFolder.setNextFocusUpId(activeSystem.getId());
            settingsFooterAction.setNextFocusUpId(emptyAddFolder.getId());
            closeFooterAction.setNextFocusUpId(emptyAddFolder.getId());
        }else{
            int emptyDownId=settingsFooterAction.getId();
            systemDropdown.setNextFocusDownId(emptyDownId);
            sortAction.setNextFocusDownId(emptyDownId);
            searchAction.setNextFocusDownId(searchExpanded?searchInput.getId():emptyDownId);
            searchInput.setNextFocusDownId(emptyDownId);
            clearSearch.setNextFocusDownId(emptyDownId);
            themeAction.setNextFocusDownId(emptyDownId);
            rouletteAction.setNextFocusDownId(emptyDownId);
            controller.setNextFocusDownId(emptyDownId);
            if(lastAction!=null)lastAction.setNextFocusDownId(emptyDownId);
            settingsFooterAction.setNextFocusUpId(activeSystem.getId());
            closeFooterAction.setNextFocusUpId(controller.getId());
        }

        final TextView emptyAddFolderRef=emptyAddFolder;
        final TextView lastActionRef=lastAction;
        Runnable wireSearchLinks=()->{
            int fallbackDownId=gameList!=null?gameList.getId():emptyAddFolderRef!=null?emptyAddFolderRef.getId():settingsFooterAction.getId();
            int downMainId=searchExpanded?searchInput.getId():fallbackDownId;
            int downClearId=searchExpanded?clearSearch.getId():fallbackDownId;
            systemDropdown.setNextFocusDownId(downMainId);
            sortAction.setNextFocusDownId(downMainId);
            searchAction.setNextFocusDownId(downMainId);
            searchAction.setNextFocusRightId(searchExpanded?searchInput.getId():themeAction.getId());
            themeAction.setNextFocusDownId(downMainId);
            rouletteAction.setNextFocusDownId(downMainId);
            controller.setNextFocusDownId(downClearId);
            if(lastActionRef!=null)lastActionRef.setNextFocusDownId(downClearId);
            if(gameList!=null)gameList.setNextFocusUpId(searchExpanded?searchInput.getId():activeSystem.getId());
            else if(emptyAddFolderRef!=null)emptyAddFolderRef.setNextFocusUpId(searchExpanded?searchInput.getId():activeSystem.getId());
            else{
                settingsFooterAction.setNextFocusUpId(searchExpanded?searchInput.getId():activeSystem.getId());
                closeFooterAction.setNextFocusUpId(searchExpanded?clearSearch.getId():controller.getId());
            }
        };
        searchAction.setOnClickListener(view->{
            if(searchExpanded){
                if(curvyWell!=null)curvyWell.setActive(false);
                if(curvyFilterBg!=null)curvyFilterBg.setActive(false);
                query=searchInput.getText().toString().trim();focusSearchOnShow=true;searchExpanded=false;showGames(all,true);
            }else{
                searchExpanded=true;searchRow.setVisibility(View.VISIBLE);
                if(curvyWell!=null)curvyWell.setActive(true);
                if(curvyFilterBg!=null)curvyFilterBg.setActive(true);
                TextView btn=(TextView)view;
                if(touchMobile){
                    ViewGroup.LayoutParams lp=btn.getLayoutParams();
                    lp.width=ViewGroup.LayoutParams.WRAP_CONTENT;
                    lp.height=ViewGroup.LayoutParams.WRAP_CONTENT;
                    btn.setLayoutParams(lp);
                    btn.setMinWidth(0);btn.setMinimumWidth(0);
                    btn.setTextSize(11.5f);
                    btn.setPadding(pillPadH,dp(4),pillPadH,dp(4));
                }
                btn.setText("Done");
                view.setContentDescription("Apply search and close search field");
                wireSearchLinks.run();searchInput.requestFocus();
            }
        });
        if(searchExpanded)wireSearchLinks.run();

        AlertDialog value=new AlertDialog.Builder(host,touchMobile?android.R.style.Theme_Material_NoActionBar_Fullscreen:android.R.style.Theme_Material_Dialog_Alert)
                .setView(dialogRoot).create();
        int screenW=rawScreenW;
        int targetWidth=touchMobile?WindowManager.LayoutParams.MATCH_PARENT:Math.min(dp(740),Math.round(screenW*0.76f));
        int targetHeight=touchMobile?WindowManager.LayoutParams.MATCH_PARENT:WindowManager.LayoutParams.WRAP_CONTENT;
        if(!touchMobile)DetoxDialogStyle.prepareEntrance(value);
        value.setOnShowListener(d->{
            CompanionInput.dialog(value);
            Window w=value.getWindow();
            if(w!=null){
                w.setWindowAnimations(0);
                MenuTypography.tree(w.getDecorView());
                w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(touchMobile?0xFF0D0D0F:Color.TRANSPARENT));
                if(touchMobile){
                    w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                    w.setStatusBarColor(Color.TRANSPARENT);
                    w.setNavigationBarColor(Color.TRANSPARENT);
                    if(Build.VERSION.SDK_INT>=30){
                        WindowManager.LayoutParams lp=w.getAttributes();
                        lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                        w.setAttributes(lp);
                        w.setDecorFitsSystemWindows(false);
                        android.view.WindowInsetsController ctrl=w.getInsetsController();
                        if(ctrl!=null){
                            ctrl.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                            ctrl.hide(android.view.WindowInsets.Type.statusBars()|android.view.WindowInsets.Type.navigationBars());
                        }
                    }else{
                        if(Build.VERSION.SDK_INT>=28){
                            WindowManager.LayoutParams lp=w.getAttributes();
                            lp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                            w.setAttributes(lp);
                        }
                        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                |View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                |View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                |View.SYSTEM_UI_FLAG_FULLSCREEN
                                |View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                |View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                    }
                }else{
                    w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                    WindowManager.LayoutParams lp=w.getAttributes();
                    lp.dimAmount=0.24f;
                    w.setAttributes(lp);
                }
                w.setLayout(targetWidth,targetHeight);
                for(String name:new String[]{"parentPanel","topPanel","contentPanel","customPanel","custom","buttonPanel"}){
                    int id=value.getContext().getResources().getIdentifier(name,"id","android");
                    View panel=id==0?null:value.findViewById(id);
                    if(panel!=null){panel.setBackgroundColor(Color.TRANSPARENT);panel.setPadding(0,0,0,0);}
                }
            }
            if(!touchMobile)dialogRoot.post(()->DetoxDialogStyle.animateEntrance(value));
        });
        Window preWin=value.getWindow();
        if(preWin!=null){
            preWin.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(touchMobile?0xFF0D0D0F:Color.TRANSPARENT));
            if(touchMobile){
                preWin.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                preWin.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
                preWin.setStatusBarColor(Color.TRANSPARENT);
                preWin.setNavigationBarColor(Color.TRANSPARENT);
                if(Build.VERSION.SDK_INT>=30){
                    WindowManager.LayoutParams preLp=preWin.getAttributes();
                    preLp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                    preWin.setAttributes(preLp);
                    preWin.setDecorFitsSystemWindows(false);
                }else if(Build.VERSION.SDK_INT>=28){
                    WindowManager.LayoutParams preLp=preWin.getAttributes();
                    preLp.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                    preWin.setAttributes(preLp);
                }
            }else{
                preWin.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                WindowManager.LayoutParams preLp=preWin.getAttributes();
                preLp.dimAmount=0.24f;
                preWin.setAttributes(preLp);
            }
            preWin.setLayout(targetWidth,targetHeight);
        }
        libraryDialog=value;
        showDialog(value,null);
        if(dialog!=value)return;
        if(!games.isEmpty()&&selectedCover!=null&&selectedGame!=null){
            Bitmap cached=art.get(selectedGame.id);
            if(cached!=null){
                updateAmbientBackdrop(cached);
                Integer accent=artAccents.get(selectedGame.id);
                if(accent!=null)applySelectedArtworkTone(selectedGame,accent);
            }
        }
        updateControllerStatus(value,controller);
        if(lastAction!=null)scheduleLastSaveCheck(value,lastAction,lastPlayed,resumeSlot);
        if(gameList!=null&&!games.isEmpty()&&selectedGame!=null&&selectedPlayAction!=null)scheduleSelectedSaveCheck(value,selectedPlayAction,selectedGame);
        if(gameList!=null&&!games.isEmpty()){
            if(restoreSearchFocus){if(searchExpanded)searchInput.requestFocus();else searchAction.requestFocus();}
            else if(focusControllerOnReturn)controller.requestFocus();
            else if(focusTab&&activeSystem!=null)activeSystem.requestFocus();
            else gameList.requestFocus();
        }else if(restoreSearchFocus){if(searchExpanded)searchInput.requestFocus();else searchAction.requestFocus();}
        else if(focusControllerOnReturn||games.isEmpty())controller.requestFocus();
        if(!restoreSearchFocus&&focusTab&&activeSystem!=null)activeSystem.requestFocus();
        focusControllerOnReturn=false;
    }
    private TextView libraryButton(String label,View.OnClickListener action){
        TextView button=arcadeText(label,12,0xFFF5EAFF);
        button.setId(View.generateViewId());
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(12),dp(4),dp(12),dp(4));
        button.setMinHeight(dp(34));
        button.setBackground(menuRowBackground());
        button.setFocusable(true);
        button.setOnClickListener(action);
        DetoxPointerFocus.install(button);
        themedButtons.add(button);
        return button;
    }

    private android.graphics.drawable.Drawable mobileTintedPillBackground(int accent){
        android.graphics.drawable.StateListDrawable state=new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable pressed=new android.graphics.drawable.GradientDrawable();
        pressed.setCornerRadius(dp(999));
        pressed.setColor(0xFF2D2D35);
        pressed.setStroke(Math.max(1,dp(1)),(accent&0x00FFFFFF)|0x99000000);
        android.graphics.drawable.GradientDrawable idle=new android.graphics.drawable.GradientDrawable();
        idle.setCornerRadius(dp(999));
        idle.setColor(0xFF1A1A20);
        idle.setStroke(Math.max(1,dp(1)),(accent&0x00FFFFFF)|0x55000000);
        state.addState(new int[]{android.R.attr.state_pressed},pressed);
        state.addState(new int[]{android.R.attr.state_focused},pressed);
        state.addState(new int[0],idle);
        return state;
    }

    private android.graphics.drawable.Drawable mobileMattePillBackground(boolean primary){
        android.graphics.drawable.StateListDrawable state=new android.graphics.drawable.StateListDrawable();
        android.graphics.drawable.GradientDrawable pressed=new android.graphics.drawable.GradientDrawable();
        pressed.setCornerRadius(dp(999));
        pressed.setColor(primary?0xFFDCDCE0:0xFF2D2D35);
        if(!primary)pressed.setStroke(Math.max(1,dp(1)),0x30FFFFFF);
        android.graphics.drawable.GradientDrawable idle=new android.graphics.drawable.GradientDrawable();
        idle.setCornerRadius(dp(999));
        idle.setColor(primary?0xFFF5F5F7:0xFF1A1A20);
        if(!primary)idle.setStroke(Math.max(1,dp(1)),0x1CFFFFFF);
        state.addState(new int[]{android.R.attr.state_pressed},pressed);
        state.addState(new int[]{android.R.attr.state_focused},pressed);
        state.addState(new int[0],idle);
        return state;
    }

    private android.graphics.drawable.Drawable retroPrimaryPlayBackground(){
        boolean contrast=host.getSharedPreferences("config",0).getBoolean("highContrastFocus",false);
        int t=retroTheme();
        return new BatWingPlayButtonDrawable(
                host.getResources().getDisplayMetrics().density,
                THEME_ACCENTS[t],
                0xFF00B7FF,
                contrast,
                uiMotionAllowed());
    }

    private android.graphics.drawable.GradientDrawable retroPillDefault(){
        return retroPillDefault(999);
    }

    private android.graphics.drawable.GradientDrawable retroPillDefault(int radiusDp){
        android.graphics.drawable.GradientDrawable pill=new android.graphics.drawable.GradientDrawable();
        pill.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        pill.setCornerRadius(dp(radiusDp));
        pill.setColor(0x5A111D2C);
        pill.setStroke(0,0);
        return pill;
    }

    private android.graphics.drawable.StateListDrawable menuRowBackground(){
        android.graphics.drawable.StateListDrawable state=new android.graphics.drawable.StateListDrawable();
        boolean contrast=host.getSharedPreferences("config",0).getBoolean("highContrastFocus",false);
        state.addState(new int[]{android.R.attr.state_focused},retroNeonSurface(true,contrast));
        state.addState(new int[]{android.R.attr.state_selected},retroNeonSurface(false,contrast));
        state.addState(new int[]{android.R.attr.state_activated},retroNeonSurface(false,contrast));
        state.addState(new int[]{},retroPillDefault());
        return state;
    }

    private android.graphics.drawable.StateListDrawable retroNeonSelectionBackground(){
        return retroSelectionBackground(999);
    }

    private android.graphics.drawable.StateListDrawable retroListSelectionBackground(){
        return retroSelectionBackground(12);
    }

    private android.graphics.drawable.StateListDrawable retroSelectionBackground(int radiusDp){
        android.graphics.drawable.StateListDrawable state=new android.graphics.drawable.StateListDrawable();
        boolean contrast=host.getSharedPreferences("config",0).getBoolean("highContrastFocus",false);
        state.addState(new int[]{android.R.attr.state_focused},retroNeonSurface(true,contrast,radiusDp));
        state.addState(new int[]{android.R.attr.state_selected},retroNeonSurface(false,contrast,radiusDp));
        state.addState(new int[]{android.R.attr.state_activated},retroNeonSurface(false,contrast,radiusDp));
        state.addState(new int[]{},retroPillDefault(radiusDp));
        return state;
    }

    private android.graphics.drawable.GradientDrawable retroNeonSurface(boolean focused,boolean contrast){
        return retroNeonSurface(focused,contrast,999);
    }

    private android.graphics.drawable.GradientDrawable retroNeonSurface(boolean focused,boolean contrast,int radiusDp){
        int t=retroTheme();
        int[] colors=focused?new int[]{THEME_FOCUS_FILLS[t],0x4A374D82}:new int[]{THEME_SELECTED_FILLS[t],0x3A33446F};
        android.graphics.drawable.GradientDrawable surface=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,colors);
        surface.setCornerRadius(dp(radiusDp));
        int stroke=contrast?Color.WHITE:focused?THEME_FOCUS_STROKES[t]:THEME_SELECTED_STROKES[t];
        surface.setStroke(dp(focused?2:1),stroke);
        return surface;
    }

    private void applyRetroNeonText(TextView view){
        if(view==null)return;
        view.setShadowLayer(0f,0f,0f,Color.TRANSPARENT);
    }

    private void updateControllerStatus(AlertDialog value,TextView controller){
        if(dialog!=value||!resumed||closed)return;
        int slots=RetroInputHub.PADS.occupiedSlots(SystemClock.elapsedRealtime());
        boolean mobile=isTouchMobile();
        String label=(slots&1)!=0?((slots&2)!=0?(mobile?"2P":"2 controllers"):(mobile?"P1":"P1 connected")) : (mobile?"Pair":"Pair controller");
        if(!label.contentEquals(controller.getText()))controller.setText(label);
        controller.setContentDescription("Player 1 "+((slots&1)!=0?"connected":"available")+". Player 2 "+((slots&2)!=0?"connected":"available")+". Select to pair a phone controller.");
        ui.postDelayed(()->updateControllerStatus(value,controller),750);
    }

    private String saveHashFor(RetroLibrary.Game game) throws Exception {
        if ("PlayStation".equals(game.platform) || "Sega CD".equals(game.platform)) {
            String ext = RetroGamePolicy.extension(game.name);
            if ("cue".equals(ext) || "m3u".equals(ext)) {
                return RetroLibrary.hash((game.uri + ":" + game.size).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            boolean bin = "bin".equals(ext);
            File uploaded = library.uploadedFile(game.uri);
            android.net.Uri uri = android.net.Uri.parse(game.uri);
            File direct = uploaded != null && uploaded.isFile() ? uploaded
                    : ("file".equals(uri.getScheme()) && uri.getPath() != null ? new File(uri.getPath()) : null);
            if (direct != null && direct.isFile()) return RetroChdStaging.fastLocalHash(direct, bin);
            if (game.sha256 != null && !game.sha256.isEmpty()) return game.sha256;
            if (game.size > 0) {
                File cache = new File(host.getCacheDir(), "PlayStation".equals(game.platform) ? "retro-ps1-discs" : "retro-segacd-discs");
                String revision = ps1SafRevision(uri, game.size, bin);
                String hit = RetroChdStaging.cachedHash(cache, revision);
                if (hit != null) return hit;
                if (!revision.contains("\nno-mtime\n")) {
                    hit = RetroChdStaging.cachedHash(cache, game.uri + "\n" + game.size + "\nno-mtime\n" + (bin ? "bin" : "chd"));
                    if (hit != null) return hit;
                }
            }
            return null;
        }
        return library.romHash(game);
    }

    private String ps1SafRevision(android.net.Uri source, long fallbackSize, boolean bin) {
        long size = fallbackSize;
        long modified = -1L;
        String[] columns = {android.provider.DocumentsContract.Document.COLUMN_SIZE,
                android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED};
        try (android.database.Cursor cursor = host.getContentResolver().query(source, columns, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int sizeColumn = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_SIZE);
                int modifiedColumn = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn);
                if (modifiedColumn >= 0 && !cursor.isNull(modifiedColumn)) modified = cursor.getLong(modifiedColumn);
            }
        } catch (RuntimeException ignored) { }
        return source.toString() + "\n" + size + "\n" + (modified >= 0 ? modified : "no-mtime") + "\n" + (bin ? "bin" : "chd");
    }

    private File saveDirectoryFor(String platform) {
        return new File(host.getFilesDir(), "NES".equals(platform) ? "retro-saves" : "PlayStation".equals(platform) ? "retro-ps1-states" : "retro-states");
    }

    private void checkLastSave(AlertDialog value,TextView action,RetroLibrary.Game game,int[] resumeSlot){
        if(game==null||game.platform==null)return;
        File directory=saveDirectoryFor(game.platform);
        if(!directory.isDirectory())return;
        runWorker(()->{
            try{
                String hash=saveHashFor(game);
                if(hash==null)return;
                int slot=RetroPlayerActivity.latestCompatibleSlot(host.getFilesDir(),hash,game.platform);
                if(slot<0)return;
                ui.post(()->{
                    if(dialog!=value||!resumed||closed)return;
                    resumeSlot[0]=slot;
                    action.setText("Continue");
                    action.setContentDescription("Continue "+game.title()+" from slot "+(slot+1));
                });
            }catch(Exception ignored){}
        });
    }

    private void playSelected(RetroLibrary.Game game){
        if(launchPending)return;
        focusId=game.id;
        play(game);
    }

    private static String systemBadgeText(String platform){
        if("PlayStation".equals(platform))return "PS1 · 32-BIT";
        if("PS2".equals(platform))return "PS2 · 128-BIT";
        if("PSP".equals(platform))return "PSP · HANDHELD";
        if("N64".equals(platform))return "N64 · 64-BIT";
        if("NDS".equals(platform))return "NDS · DUAL SCREEN";
        if("Dreamcast".equals(platform))return "DREAMCAST · 128-BIT";
        if("Saturn".equals(platform))return "SATURN · 32-BIT";
        if("GameCube".equals(platform))return "GAMECUBE · 128-BIT";
        if("Wii".equals(platform))return "WII · CONSOLE";
        if("SNES".equals(platform))return "SNES · 16-BIT";
        if("GBA".equals(platform))return "GBA · 32-BIT";
        if("Genesis".equals(platform))return "GENESIS · 16-BIT";
        if("Sega CD".equals(platform))return "SEGA CD · 16-BIT";
        if("SG-1000".equals(platform))return "SG-1000 · 8-BIT";
        if("CPS1".equals(platform))return "CPS1 · ARCADE";
        if("CPS2".equals(platform))return "CPS2 · ARCADE";
        if("CPS3".equals(platform))return "CPS3 · ARCADE";
        if("Neo Geo".equals(platform))return "NEO GEO · ARCADE";
        if("Arcade".equals(platform))return "CLASSIC · ARCADE";
        if("GB".equals(platform)||"GBC".equals(platform)||"Master System".equals(platform)||"Game Gear".equals(platform))return platform.toUpperCase(Locale.ROOT)+" · 8-BIT";
        return "NES · 8-BIT";
    }

    private void updateSelectedGame(RetroLibrary.Game game,TextView title,TextView meta,TextView play,
            TextView cheatsAction,TextView coverAction,AlertDialog owner){
        if(game==null)return;
        focusId=game.id;selectedGame=game;selectedResumeSlot=-1;
        if(silkWaveView!=null){
            if(autoTheme()){
                Integer artTone=artAccents.get(game.id);
                silkWaveView.setAccentColor(artTone!=null?artTone:fallbackArtworkAccent(game.platform));
            }else{
                silkWaveView.setAccentColor(THEME_ACCENTS[manualTheme()]);
            }
        }
        if(selectedSystemBadge!=null)selectedSystemBadge.setText(systemBadgeText(game.platform));
        if(selectedFavBadge!=null)selectedFavBadge.setVisibility(game.favorite?View.VISIBLE:View.GONE);
        title.setText(cleanDisplayTitle(game.title()));
        String size=game.size>=0?String.format(Locale.ROOT,"%.1f MB",game.size/1000000.0):"Size unavailable";
        boolean hasArtwork=art.get(game.id)!=null;
        String played=game.playTimeMs>=5_000L?"  ·  Played "+RetroLibrary.formatPlayTime(game.playTimeMs):"";
        meta.setText(size+played+(game.favorite?"  ·  Favorite":"")+(hasArtwork||!missingCovers.contains(game.id)?"":"  ·  Artwork not found"));
        if(selectedCoverFrame!=null){
            selectedCoverFrame.animate().cancel();
            selectedCoverFrame.setRotationY(0f);
        }
        if(coverFlipped){
            coverFlipped=false;
            if(selectedCover!=null)selectedCover.setVisibility(View.VISIBLE);
            if(selectedCoverBack!=null)selectedCoverBack.setVisibility(View.GONE);
        }
        if(selectedCoverBack!=null){
            String pt=game.playTimeMs>=5_000L?RetroLibrary.formatPlayTime(game.playTimeMs):"New";
            selectedCoverBack.setText(game.platform+"\n"+pt+"\n"+(game.cheats.isEmpty()?"No cheats":game.cheats.size()+" cheats"));
        }
        stopLiveSnapPreview();
        bindCover(selectedCover,game);
        scheduleLiveSnapPreview(game);
        String cleanTitle=cleanDisplayTitle(game.title());
        play.setTag(game.id);play.setText("Play");play.setContentDescription("Play "+cleanTitle);
        cheatsAction.setTag(game.id);cheatsAction.setContentDescription("Cheats for "+cleanTitle);
        android.util.DisplayMetrics dmCover=host.getResources().getDisplayMetrics();
        coverAction.setTag(game.id);coverAction.setText(isTouchMobile()&&dmCover.heightPixels>dmCover.widthPixels?"Art":"Box art");
        coverAction.setContentDescription((hasArtwork?"Change":"Find")+" artwork for "+cleanTitle);
        if(gameList!=null)for(int i=0;i<gameList.getChildCount();i++){
            View card=gameList.getChildAt(i);
            if(card!=null&&card.getTag() instanceof String){
                boolean selected=game.id.equals(card.getTag());
                if(card.isSelected()!=selected){
                    updateGameSpotlight(card,selected);
                    if(card instanceof LinearLayout&&((LinearLayout)card).getChildCount()>1
                            &&((LinearLayout)card).getChildAt(1) instanceof TextView){
                        TextView label=(TextView)((LinearLayout)card).getChildAt(1);
                        boolean mobile=isTouchMobile();
                        label.setTextColor(selected?(mobile?0xFFF5F5F7:0xFFFFFFFF):(mobile?0xFF8E8E98:0xFFAFC9DB));
                    }
                }
            }
        }
        if(owner!=null)scheduleSelectedSaveCheck(owner,play,game);
    }

    private void cancelPendingSaveChecks(){
        selectedSaveCheckRevision++;lastSaveCheckRevision++;
        if(selectedSaveCheck!=null)ui.removeCallbacks(selectedSaveCheck);
        if(lastSaveCheck!=null)ui.removeCallbacks(lastSaveCheck);
        if(ambientBackdropPending!=null)ui.removeCallbacks(ambientBackdropPending);
        if(artworkTonePending!=null)ui.removeCallbacks(artworkTonePending);
        selectedSaveCheck=null;lastSaveCheck=null;ambientBackdropPending=null;artworkTonePending=null;
    }

    private void scheduleSelectedSaveCheck(AlertDialog owner,TextView action,RetroLibrary.Game game){
        if(owner==null||game==null||game.platform==null)return;
        if(selectedSaveCheck!=null)ui.removeCallbacks(selectedSaveCheck);
        final int revision=++selectedSaveCheckRevision;
        Runnable check=()->{
            if(revision!=selectedSaveCheckRevision)return;
            selectedSaveCheck=null;
            if(dialog!=owner||!resumed||closed||selectedGame==null||!game.id.equals(selectedGame.id)||!game.id.equals(action.getTag()))return;
            checkSelectedSave(owner,action,game);
        };
        selectedSaveCheck=check;
        ui.postDelayed(check,250);
    }
    private void updateGameSpotlight(View card,boolean selected){
        if(card==null)return;
        boolean isShelf=activeGridView==null&&gameList instanceof RetroShelfView;
        boolean mobile=isTouchMobile();
        float scale=selected&&isShelf?(mobile?1.03f:1.06f):1f;
        boolean enteringSelection=selected&&isShelf&&!card.isSelected();
        boolean leavingSelection=!selected&&isShelf&&card.isSelected();
        card.setSelected(selected);card.setActivated(selected);
        card.setElevation(0f);
        if(mobile&&card instanceof LinearLayout&&((LinearLayout)card).getChildCount()>0
                &&((LinearLayout)card).getChildAt(0) instanceof FrameLayout){
            FrameLayout af=(FrameLayout)((LinearLayout)card).getChildAt(0);
            int selAccent=lastAppliedAccent!=0?blendToneBright(lastAppliedAccent):0xFFF5F5F7;
            android.graphics.drawable.GradientDrawable rim=new android.graphics.drawable.GradientDrawable();
            rim.setColor(0xFF17171B);
            rim.setCornerRadius(dp(11));
            rim.setStroke(Math.max(1,dp(selected?2:1)),selected?selAccent:0x22FFFFFF);
            af.setBackground(rim);
            af.setElevation(selected?dp(6):0f);
        }
        if(!enteringSelection&&!leavingSelection){
            if(Math.abs(card.getScaleX()-scale)>0.001f){card.setScaleX(scale);card.setScaleY(scale);}
            return;
        }
        card.animate().cancel();
        if(enteringSelection&&motionAllowed()&&!gameList.isFastChasing())
            card.animate().scaleX(scale).scaleY(scale).setDuration(110L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.22f,1f,0.36f,1f))
                    .withLayer().start();
        else{card.setScaleX(scale);card.setScaleY(scale);}
    }

    private void scheduleLastSaveCheck(AlertDialog owner,TextView action,RetroLibrary.Game game,int[] resumeSlot){
        if(owner==null||game==null||game.platform==null)return;
        if(lastSaveCheck!=null)ui.removeCallbacks(lastSaveCheck);
        final int revision=++lastSaveCheckRevision;
        Runnable check=()->{
            if(revision!=lastSaveCheckRevision)return;
            lastSaveCheck=null;
            if(dialog!=owner||!resumed||closed)return;
            checkLastSave(owner,action,game,resumeSlot);
        };
        lastSaveCheck=check;
        ui.postDelayed(check,250);
    }
    private void checkSelectedSave(AlertDialog owner,TextView action,RetroLibrary.Game game){
        if(game==null||game.platform==null)return;
        File directory=saveDirectoryFor(game.platform);if(!directory.isDirectory())return;
        runWorker(()->{try{String hash=saveHashFor(game);int compatible=RetroPlayerActivity.latestCompatibleSlot(host.getFilesDir(),hash,game.platform);if(compatible<0)return;ui.post(()->{if(dialog!=owner||!resumed||closed||selectedGame==null||!game.id.equals(selectedGame.id)||!game.id.equals(action.getTag()))return;selectedResumeSlot=compatible;action.setText("Continue · S"+(compatible+1));action.setContentDescription("Continue "+game.title()+" from save slot "+(compatible+1));});}catch(Exception ignored){}});
    }
    private TextView arcadeText(String text,int size,int color){
        TextView view=new TextView(host);
        view.setText(text);view.setTextSize(size);view.setTextColor(color);
        return view;
    }

    private static android.graphics.drawable.Drawable latticeSearchWellDrawable(float radiusPx,float density,boolean focused){
        final float d=Math.max(1f,density);
        final Paint fillPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(focused?0xF5070B12:0xE6070B12);
        final Paint haloPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(Math.max(1.5f,2.0f*d));
        haloPaint.setColor(0x2B48F0C8);
        final Paint rimPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f,(focused?1.5f:1.05f)*d));
        final Paint specPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        specPaint.setStyle(Paint.Style.STROKE);
        specPaint.setStrokeWidth(Math.max(0.75f,0.8f*d));
        specPaint.setStrokeCap(Paint.Cap.ROUND);
        specPaint.setColor(focused?0x4248F0C8:0x1EFFFFFF);
        final RectF rect=new RectF();
        final RectF haloRect=new RectF();
        return new android.graphics.drawable.Drawable(){
            private int lastW=-1,lastH=-1;
            @Override public void draw(Canvas canvas){
                Rect b=getBounds();if(b.isEmpty())return;
                float inset=focused?Math.max(1.5f,1.8f*d):rimPaint.getStrokeWidth()*0.5f;
                rect.set(b.left+inset,b.top+inset,b.right-inset,b.bottom-inset);
                if(lastW!=b.width()||lastH!=b.height()){
                    lastW=b.width();lastH=b.height();
                    if(focused){
                        rimPaint.setShader(new LinearGradient(rect.left,rect.centerY(),rect.right,rect.centerY(),
                                new int[]{0xFF48F0C8,0xFF00B7FF,0xCC4F46E5},null,Shader.TileMode.CLAMP));
                    }else{
                        rimPaint.setShader(null);
                        rimPaint.setColor(0x40CBD5E1);
                    }
                }
                if(focused){
                    haloRect.set(rect.left-0.9f*d,rect.top-0.9f*d,rect.right+0.9f*d,rect.bottom+0.9f*d);
                    canvas.drawRoundRect(haloRect,radiusPx+0.9f*d,radiusPx+0.9f*d,haloPaint);
                }
                canvas.drawRoundRect(rect,radiusPx,radiusPx,fillPaint);
                float specPad=Math.min(rect.width()*0.2f,radiusPx*0.85f);
                if(rect.right-specPad>rect.left+specPad){
                    float sy=rect.top+rimPaint.getStrokeWidth()*0.9f;
                    canvas.drawLine(rect.left+specPad,sy,rect.right-specPad,sy,specPaint);
                }
                canvas.drawRoundRect(rect,radiusPx,radiusPx,rimPaint);
            }
            @Override public void setAlpha(int a){fillPaint.setAlpha(a);rimPaint.setAlpha(a);haloPaint.setAlpha(a);specPaint.setAlpha(a);}
            @Override public void setColorFilter(ColorFilter cf){fillPaint.setColorFilter(cf);rimPaint.setColorFilter(cf);haloPaint.setColorFilter(cf);specPaint.setColorFilter(cf);}
            @Override @SuppressWarnings("deprecation") public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }

    private static android.graphics.drawable.Drawable latticeMagnifierDrawable(float density,int color){
        final float d=Math.max(1f,density);
        final int size=Math.round(16f*d);
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1.4f,1.7f*d));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        return new android.graphics.drawable.Drawable(){
            @Override public int getIntrinsicWidth(){return size;}
            @Override public int getIntrinsicHeight(){return size;}
            @Override public void draw(Canvas canvas){
                Rect b=getBounds();if(b.isEmpty())return;
                float s=Math.min(b.width(),b.height());
                float cx=b.left+s*0.43f,cy=b.top+s*0.43f,r=s*0.28f;
                canvas.drawCircle(cx,cy,r,paint);
                canvas.drawLine(cx+r*0.72f,cy+r*0.72f,b.left+s*0.84f,b.top+s*0.84f,paint);
            }
            @Override public void setAlpha(int a){paint.setAlpha(a);}
            @Override public void setColorFilter(ColorFilter cf){paint.setColorFilter(cf);}
            @Override @SuppressWarnings("deprecation") public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }

    private static android.graphics.drawable.Drawable topLitObsidianCardDrawable(float radiusPx,float density,int topAccent){
        final float d=Math.max(1f,density);
        final Paint fillPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0xEE070B12);
        final Paint glowPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        glowPaint.setStyle(Paint.Style.FILL);
        final Paint rimPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1.2f,1.45f*d));
        final RectF rect=new RectF();
        return new android.graphics.drawable.Drawable(){
            private int lastW=-1,lastH=-1;
            @Override public void draw(Canvas canvas){
                Rect b=getBounds();if(b.isEmpty())return;
                float half=rimPaint.getStrokeWidth()*0.5f;
                rect.set(b.left+half,b.top+half,b.right-half,b.bottom-half);
                if(lastW!=b.width()||lastH!=b.height()){
                    lastW=b.width();lastH=b.height();
                    glowPaint.setShader(new LinearGradient(rect.left,rect.top,rect.left,rect.top+rect.height()*0.55f,
                            (topAccent&0x00FFFFFF)|0x1A000000,0x00070B12,Shader.TileMode.CLAMP));
                    rimPaint.setShader(new LinearGradient(rect.left,rect.top,rect.left,rect.bottom,
                            new int[]{(topAccent&0x00FFFFFF)|0xCC000000,0x4400B7FF,0x00070B12},
                            new float[]{0f,0.42f,1f},Shader.TileMode.CLAMP));
                }
                canvas.drawRoundRect(rect,radiusPx,radiusPx,fillPaint);
                canvas.drawRoundRect(rect,radiusPx,radiusPx,glowPaint);
                canvas.drawRoundRect(rect,radiusPx,radiusPx,rimPaint);
            }
            @Override public void setAlpha(int a){fillPaint.setAlpha(a);glowPaint.setAlpha(a);rimPaint.setAlpha(a);}
            @Override public void setColorFilter(ColorFilter cf){fillPaint.setColorFilter(cf);glowPaint.setColorFilter(cf);rimPaint.setColorFilter(cf);}
            @Override @SuppressWarnings("deprecation") public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        };
    }

    private android.graphics.drawable.GradientDrawable surface(int top,int bottom,int border,int radius){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{top,bottom});
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1),border);
        return shape;
    }

    private android.graphics.drawable.Drawable retroDetailSurface(){
        int t=retroTheme();
        android.graphics.drawable.GradientDrawable base=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x86111928,0x940B111C,0xA4080C14,0xB006090F});
        base.setCornerRadius(dp(16));
        base.setStroke(Math.max(1,dp(1)),(THEME_FOCUS_STROKES[t]&0x00FFFFFF)|0x88000000);
        return base;
    }

    private String quickThemeLabel(){
        if(autoTheme()){
            String name=THEME_NAMES[retroTheme()];
            if("Game Boy Matrix".equals(name))return "✦ Auto · Game Boy";
            return "✦ Auto · "+name.split(" ")[0];
        }
        return "● "+THEME_NAMES[retroTheme()];
    }

    private void cycleQuickTheme(){
        if(autoTheme()){
            prefs.edit().putBoolean("retroAutoTheme",false).putInt("retroTheme",0).apply();
        }else{
            int cur=manualTheme();
            if(cur+1>=THEME_NAMES.length)prefs.edit().putBoolean("retroAutoTheme",true).apply();
            else prefs.edit().putInt("retroTheme",cur+1).apply();
        }
        syncLiveThemeSurface(true);
        Toast.makeText(host,autoTheme()?"Theme: Auto by Console":"Theme: "+THEME_NAMES[retroTheme()],Toast.LENGTH_SHORT).show();
    }

    private void syncLiveThemeSurface(){
        syncLiveThemeSurface(false);
    }

    private void syncLiveThemeSurface(boolean force){
        int t=retroTheme();
        if(!force&&t==lastSyncedTheme)return;
        lastSyncedTheme=t;
        int themeAccent=THEME_ACCENTS[t];
        if(isTouchMobile()){
            if(silkWaveView!=null){
                if(autoTheme()&&selectedGame!=null){
                    Integer artTone=artAccents.get(selectedGame.id);
                    silkWaveView.setAccentColor(artTone!=null?artTone:fallbackArtworkAccent(selectedGame.platform));
                }else{
                    silkWaveView.setAccentColor(themeAccent);
                }
                silkWaveView.setPaused(!isBackdropEnabled());
            }
            if(selectedSystemBadge!=null){
                selectedSystemBadge.setTextColor(themeAccent);
                android.graphics.drawable.GradientDrawable mb=new android.graphics.drawable.GradientDrawable();
                mb.setColor((themeAccent&0x00FFFFFF)|0x24000000);
                mb.setStroke(Math.max(1,dp(1)),(themeAccent&0x00FFFFFF)|0x66000000);
                mb.setCornerRadius(dp(6));
                selectedSystemBadge.setBackground(mb);
            }
            if(activeSystemButton!=null){
                activeSystemButton.setBackground(mobileTintedPillBackground(themeAccent));
            }
            applyDetailSurfaceColors(t);
            changed.run();
            return;
        }
        if(terrainView!=null)terrainView.setTheme(t);
        if(selectedSystemBadge!=null){
            selectedSystemBadge.setTextColor(THEME_ACCENTS[t]);
            android.graphics.drawable.Drawable sysBg=selectedSystemBadge.getBackground();
            if(sysBg instanceof GlassStatusChipDrawable){
                ((GlassStatusChipDrawable)sysBg).setColors(THEME_ACCENTS[t],THEME_ACCENTS[t]);
            }else{
                updatePillSurface(selectedSystemBadge,THEME_SELECTED_FILLS[t]|0x55000000,THEME_PANEL_TINTS[t]|0x88000000,THEME_FOCUS_STROKES[t],6);
            }
        }
        if(themeQuickPill!=null){
            themeQuickPill.setText(quickThemeLabel());
            themeQuickPill.setTextColor(THEME_ACCENTS[t]);
        }
        for(TextView btn:themedButtons)btn.setBackground(menuRowBackground());
        if(activeSystemButton!=null){
            activeSystemButton.setBackground(retroNeonSelectionBackground());
            applyRetroNeonText(activeSystemButton);
        }
        if(activePlayButton!=null){
            activePlayButton.setBackground(retroPrimaryPlayBackground());
            activePlayButton.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_focused},new int[]{android.R.attr.state_pressed},new int[0]},
                    new int[]{0xFF04151C,0xFF04151C,0xFFEBF8FF}));
        }
        if(gameList!=null){
            for(int i=0;i<gameList.getChildCount();i++){
                View child=gameList.getChildAt(i);
                child.setBackground(retroListSelectionBackground());
                if(selectedGame!=null&&selectedGame.id.equals(child.getTag())){
                    updateGameSpotlight(child,true);
                    if(child instanceof LinearLayout&&((LinearLayout)child).getChildCount()>1){
                        View second=((LinearLayout)child).getChildAt(1);
                        if(second instanceof TextView)((TextView)second).setTextColor(0xFFFFFFFF);
                        else if(second instanceof LinearLayout&&((LinearLayout)second).getChildCount()>0&&((LinearLayout)second).getChildAt(0) instanceof TextView)
                            ((TextView)((LinearLayout)second).getChildAt(0)).setTextColor(0xFFFFFFFF);
                    }
                }
            }
        }
        if(selectedGame!=null){
            Integer accent=artAccents.get(selectedGame.id);
            int tone=accent!=null?accent:fallbackArtworkAccent(selectedGame.platform);
            lastAppliedAccent=tone;
            applyDetailSurfaceColors(t);
            boolean globalActive=host.getSharedPreferences("config",0).getBoolean("detoxGlobalThemeActive",false);
            int beamAccent=globalActive?DetoxThemeEngine.accent(host):tone;
            if(selectedCoverFrame!=null&&selectedCoverFrame.getBackground() instanceof DetoxFlipBeamDrawable){
                ((DetoxFlipBeamDrawable)selectedCoverFrame.getBackground()).setAccent(beamAccent);
            }
            if(terrainView!=null)terrainView.setAccentColor(globalActive?beamAccent:tone);
        }
    }

    private void applyDetailSurfaceColors(int themeIndex){
        if(selectedDetailSurface==null)return;
        int stroke=(THEME_FOCUS_STROKES[themeIndex]&0x00FFFFFF)|(isTouchMobile()?0x4D000000:0x99000000);
        android.graphics.drawable.Drawable bg=selectedDetailSurface.getBackground();
        if(bg instanceof android.graphics.drawable.GradientDrawable){
            ((android.graphics.drawable.GradientDrawable)bg).setStroke(Math.max(1,dp(1)),stroke);
        }else if(!isTouchMobile()){
            selectedDetailSurface.setBackground(retroDetailSurface());
        }
    }

    private void updatePillSurface(View target,int top,int bottom,int border,int radius){
        android.graphics.drawable.Drawable bg=target.getBackground();
        if(bg instanceof android.graphics.drawable.GradientDrawable){
            android.graphics.drawable.GradientDrawable gd=(android.graphics.drawable.GradientDrawable)bg;
            gd.setColors(new int[]{top,bottom});
            gd.setStroke(dp(1),border);
        }else{
            target.setBackground(surface(top,bottom,border,radius));
        }
    }

    private void applySelectedArtworkTone(RetroLibrary.Game game,int accent){
        if(game==null||selectedGame==null||selectedDetailSurface==null||!game.id.equals(selectedGame.id))return;
        if(isTouchMobile()){
            lastAppliedAccent=accent;
            if(autoTheme()&&silkWaveView!=null)silkWaveView.setAccentColor(accent);
            updateTopAmbientGlow(accent);
            applyMobileDockAtmosphere(accent);
            if(activeGridView!=null){
                for(int i=0;i<activeGridView.getChildCount();i++){
                    View child=activeGridView.getChildAt(i);
                    if(child!=null&&game.id.equals(child.getTag()))updateGameSpotlight(child,true);
                }
            }
            return;
        }
        if(artworkTonePending!=null){ui.removeCallbacks(artworkTonePending);artworkTonePending=null;}
        Runnable applyTone=()->{
            artworkTonePending=null;
            if(closed||!resumed||selectedGame==null||selectedDetailSurface==null||!game.id.equals(selectedGame.id))return;
            if(autoTheme())syncLiveThemeSurface();
            else if(lastAppliedAccent!=accent){
                lastAppliedAccent=accent;
                applyDetailSurfaceColors(retroTheme());
            }
            boolean globalActive=host.getSharedPreferences("config",0).getBoolean("detoxGlobalThemeActive",false);
            int beamAccent=globalActive?DetoxThemeEngine.accent(host):accent;
            if(selectedCoverFrame!=null){
                int border=(accent&0x00FFFFFF)|0xB8000000;
                android.graphics.drawable.Drawable cfBg=selectedCoverFrame.getBackground();
                if(cfBg instanceof DetoxFlipBeamDrawable){
                    ((DetoxFlipBeamDrawable)cfBg).setAccent(beamAccent);
                }else if(cfBg instanceof android.graphics.drawable.GradientDrawable){
                    ((android.graphics.drawable.GradientDrawable)cfBg).setStroke(dp(1),border);
                }else{
                    selectedCoverFrame.setBackground(surface(0xFF20324A,0xFF0D1728,border,12));
                }
            }
            if(terrainView!=null)terrainView.setAccentColor(globalActive?beamAccent:accent);
        };
        artworkTonePending=applyTone;
        ui.postDelayed(applyTone,180L);
    }

    private static int fallbackArtworkAccent(String platform){
        if("PlayStation".equals(platform))return 0xFF8C9EFF;
        if("PS2".equals(platform))return 0xFF60A5FA;
        if("PSP".equals(platform))return 0xFF38BDF8;
        if("N64".equals(platform))return 0xFF4ADE80;
        if("NDS".equals(platform))return 0xFFF472B6;
        if("Dreamcast".equals(platform))return 0xFFFB923C;
        if("Saturn".equals(platform))return 0xFF818CF8;
        if("GameCube".equals(platform))return 0xFFA78BFA;
        if("Wii".equals(platform))return 0xFFE2E8F0;
        if("NES".equals(platform))return 0xFFFF6E8D;
        if("SNES".equals(platform))return 0xFFC084FC;
        if("GBA".equals(platform)||"GB".equals(platform)||"GBC".equals(platform))return 0xFFB6D96C;
        if("CPS1".equals(platform))return 0xFFFFB347;
        if("CPS2".equals(platform))return 0xFF4FD6E7;
        if("CPS3".equals(platform))return 0xFFF43F5E;
        if("Neo Geo".equals(platform))return 0xFFFACC15;
        if("Arcade".equals(platform))return 0xFFFB923C;
        if("Sega CD".equals(platform))return 0xFF60A5FA;
        if("SG-1000".equals(platform))return 0xFF2DD4BF;
        return 0xFFFFC66E;
    }

    /** Samples a small set of colorful pixels off the UI thread; it never copies or blurs the cover. */
    private static int coverAccent(Bitmap bitmap,int fallback){
        if(bitmap==null||bitmap.isRecycled()||bitmap.getWidth()<1||bitmap.getHeight()<1)return fallback;
        float[] hsv=new float[3];float[] weights=new float[12];int[] reds=new int[12],greens=new int[12],blues=new int[12],counts=new int[12];
        int stepX=Math.max(1,bitmap.getWidth()/24),stepY=Math.max(1,bitmap.getHeight()/24);
        for(int y=stepY/2;y<bitmap.getHeight();y+=stepY)for(int x=stepX/2;x<bitmap.getWidth();x+=stepX){
            int pixel=bitmap.getPixel(x,y);if(Color.alpha(pixel)<160)continue;
            Color.RGBToHSV(Color.red(pixel),Color.green(pixel),Color.blue(pixel),hsv);
            if(hsv[1]<.24f||hsv[2]<.18f||hsv[2]>.94f)continue;
            int bin=Math.min(11,(int)(hsv[0]/30f));
            float weight=hsv[1]*(.35f+.65f*(1f-Math.abs(hsv[2]-.55f)));
            weights[bin]+=weight;reds[bin]+=Color.red(pixel);greens[bin]+=Color.green(pixel);blues[bin]+=Color.blue(pixel);counts[bin]++;
        }
        int best=0;for(int i=1;i<weights.length;i++)if(weights[i]>weights[best])best=i;
        if(counts[best]<2)return fallback;
        return Color.rgb(reds[best]/counts[best],greens[best]/counts[best],blues[best]/counts[best]);
    }

    private static String platformDetailsNote(String platform) {
        if ("NES".equals(platform)) return "FCEUmm supports iNES and NES 2.0.";
        if ("PlayStation".equals(platform)) return "PCSX ReARMed plays standalone CHD v5 and recognized PlayStation BIN data discs.";
        if ("Sega CD".equals(platform)) return "Genesis Plus GX plays Sega CD .chd, .cue/.bin, and .m3u disc images.";
        if ("N64".equals(platform)) return "Mupen64Plus-Next (GLES3) plays .z64, .n64, and .v64 ROMs.";
        if ("NDS".equals(platform)) return "melonDS plays .nds and .dsi dual-screen ROMs.";
        if ("PSP".equals(platform)) return "PPSSPP plays .iso, .cso, .pbp, and .chd PSP images.";
        if ("Dreamcast".equals(platform)) return "Flycast plays .chd, .cdi, and .gdi Dreamcast discs.";
        if ("Saturn".equals(platform)) return "YabaSanshiro plays .chd, .cue/.bin, and .iso Saturn discs.";
        if ("GameCube".equals(platform) || "Wii".equals(platform)) return "Dolphin plays .rvz, .gcz, .gcm, .wbfs, and .iso images (best on fast ARM64 phones).";
        if ("PS2".equals(platform)) return "Play! plays .iso and .chd PS2 images (experimental — speed varies by device).";
        if ("SG-1000".equals(platform)) return "Genesis Plus GX plays SG-1000 .sg ROMs.";
        if ("Neo Geo".equals(platform)) return "FBNeo plays Neo Geo .zip ROM sets (add neogeo.zip BIOS in Retro Settings).";
        if (RetroEmulators.isArcadePlatform(platform)) return "FBNeo plays CPS1/CPS2/CPS3 and classic arcade .zip ROM sets.";
        return "Runs natively via bundled Libretro core with TV/Bluetooth controller and Phone Gamepad support.";
    }

    private void flipSelectedCover(){
        if(selectedCoverFrame==null||selectedCover==null||selectedCoverBack==null)return;
        selectedCoverFrame.animate().cancel();
        if(!motionAllowed()){
            coverFlipped=!coverFlipped;
            if(coverFlipped)stopLiveSnapPreview();
            else if(selectedGame!=null){bindCover(selectedCover,selectedGame);scheduleLiveSnapPreview(selectedGame);}
            selectedCover.setVisibility(coverFlipped?View.GONE:View.VISIBLE);
            selectedCoverBack.setVisibility(coverFlipped?View.VISIBLE:View.GONE);
            selectedCoverFrame.setRotationY(0f);
            return;
        }
        float d=host.getResources().getDisplayMetrics().density;
        selectedCoverFrame.setCameraDistance(6000f*d);
        selectedCoverFrame.animate().rotationY(90f).setDuration(140L).withEndAction(()->{
            if(closed||!resumed||selectedCoverFrame==null||selectedCover==null||selectedCoverBack==null)return;
            coverFlipped=!coverFlipped;
            if(coverFlipped)stopLiveSnapPreview();
            else if(selectedGame!=null){bindCover(selectedCover,selectedGame);scheduleLiveSnapPreview(selectedGame);}
            selectedCover.setVisibility(coverFlipped?View.GONE:View.VISIBLE);
            selectedCoverBack.setVisibility(coverFlipped?View.VISIBLE:View.GONE);
            selectedCoverFrame.setRotationY(-90f);
            selectedCoverFrame.animate().rotationY(0f).setDuration(140L).start();
        }).start();
    }

    private void details(RetroLibrary.Game game){
        String playedNote=game.playTimeMs>=5_000L?" · Played "+RetroLibrary.formatPlayTime(game.playTimeMs):"";
        String text=game.platform+" · ."+RetroGamePolicy.extension(game.name)+(game.size>=0?" · "+String.format(Locale.ROOT,"%.1f MB",game.size/1000000.0):"")+playedNote+"\n\n"+platformDetailsNote(game.platform);
        AlertDialog value=DetoxDialogStyle.builder(host).setTitle(game.title()).setMessage(text).setPositiveButton("Play",(d,w)->play(game)).setNeutralButton(game.favorite?"Remove favorite":"Favorite",(d,w)->job(()->{library.favorite(game.id);invalidateLibraryCache();return "Favorite updated";},this::show)).setNegativeButton("More",(d,w)->gameMore(game)).create();showDialog(value,this::show);
    }
    static void requestPhoneLaunch(RetroLibrary.Game game, java.util.function.BooleanSupplier authorized,
            java.util.function.Consumer<String> result){
        RetroStationUI station=foreground;
        if(station==null){result.accept("unavailable");return;}
        station.ui.post(()->station.launchPhoneGame(game,authorized,result));
    }

    private void launchPhoneGame(RetroLibrary.Game game,java.util.function.BooleanSupplier authorized,
            java.util.function.Consumer<String> result){
        if(!resumed||closed||!enabled()||busy||launchPending||!authorized.getAsBoolean()
                ||!(host.hasWindowFocus()||dialog!=null&&dialog.getWindow()!=null
                &&dialog.getWindow().getDecorView().hasWindowFocus())){
            result.accept("unavailable");
            return;
        }
        focusId=game.id;
        play(game,-1,result,authorized);
    }

    private void play(RetroLibrary.Game game){play(game,-1);}
    private void play(RetroLibrary.Game game,int slot){play(game,slot,state->{},()->true);}
    private void play(RetroLibrary.Game game,int slot,java.util.function.Consumer<String> result,
            java.util.function.BooleanSupplier authorized){if(launchPending)return;launchPending=true;RetroStationWatchdog.recordLaunchAttempt(host,game==null?null:game.platform,game==null?null:game.title());dismiss();final int ticket=generation;worker.execute(()->{
        try{
            File uploaded=library.uploadedFile(game.uri);
            if(RetroLibrary.isBundled(game)){
                library.rom(game);
            }else if(uploaded!=null){
                if(!uploaded.isFile()||uploaded.length()<16)throw new IOException("Uploaded game file is unavailable");
            }else try(android.os.ParcelFileDescriptor fd=host.getContentResolver().openFileDescriptor(Uri.parse(game.uri),"r")){
                if(fd==null)throw new IOException("Game file is unavailable; reselect its folder");
            }
            game.played=System.currentTimeMillis();
            cachedLastPlayedGame=game;
            cachedLastPlayedTitle=game.title();
            ui.post(()->{launchPending=false;if(ticket!=generation||closed||!resumed){result.accept("unavailable");return;}if(!authorized.getAsBoolean()){result.accept("cancelled");return;}try{returnToLibrary=true;if(!RetroEmulators.supports(host,game.platform))throw new IllegalArgumentException("This build does not include the "+game.platform+" core");host.startActivity(new Intent(host,RetroPlayerActivity.class).putExtra("game",game.id).putExtra(RetroEmulators.EXTRA_SAVE_SLOT,slot).putExtra("retroPrefsSnapshot",buildRetroPrefsSnapshot()));result.accept("launched");}catch(Exception e){RetroStationWatchdog.recordLaunchFailure(host,game.platform,safe(e));result.accept("unavailable");returnToLibrary=false;message("Cannot start game",safe(e),()->details(game));}});
        }catch(Exception e){RetroStationWatchdog.recordLaunchFailure(host,game==null?null:game.platform,safe(e));ui.post(()->{launchPending=false;result.accept("unavailable");if(ticket!=generation||closed||!resumed)return;message("Game unavailable",safe(e),()->details(game));});}
    });}
    private String buildRetroPrefsSnapshot(){
        try{
            org.json.JSONObject root=new org.json.JSONObject();
            root.put("config",encodePrefsStore("config",true));
            root.put("detox_retro_emulators",encodePrefsStore("detox_retro_emulators",false));
            root.put("detox_retro",encodePrefsStore("detox_retro",false));
            return root.toString();
        }catch(Exception ignored){
            return "";
        }
    }
    private org.json.JSONObject encodePrefsStore(String name,boolean onlyRetroPrefix)throws org.json.JSONException{
        org.json.JSONObject out=new org.json.JSONObject();
        SharedPreferences sp=host.getSharedPreferences(name,0);
        for(Map.Entry<String,?> entry:sp.getAll().entrySet()){
            String k=entry.getKey();
            Object v=entry.getValue();
            if(k==null||v==null)continue;
            if(onlyRetroPrefix&&!k.startsWith("retro")&&!"gamingMotion".equals(k)&&!"launcherMotionPreset".equals(k)&&!"launcherAnimationMode".equals(k)&&!"highContrastFocus".equals(k))continue;
            org.json.JSONObject item=new org.json.JSONObject();
            if(v instanceof Boolean){item.put("t","bool");item.put("v",((Boolean)v).booleanValue());}
            else if(v instanceof Integer){item.put("t","int");item.put("v",((Integer)v).intValue());}
            else if(v instanceof Long){item.put("t","long");item.put("v",((Long)v).longValue());}
            else if(v instanceof Float){item.put("t","float");item.put("v",((Float)v).doubleValue());}
            else if(v instanceof String){item.put("t","str");item.put("v",(String)v);}
            else continue;
            out.put(k,item);
        }
        return out;
    }
    private void gameMore(RetroLibrary.Game game){
        int active=0;for(RetroLibrary.Cheat cheat:game.cheats)if(cheat.enabled)active++;
        showDialog(DetoxDialogStyle.builder(host).setTitle("Game options")
                .setItems(new String[]{"Cheats · "+active+" active","Download cover art online","Edit title & cover","Controller & save support"},(d,n)->{
                    if(n==0)cheats(game,()->gameMore(game));
                    else if(n==1)confirmOnlineArtwork(game);
                    else if(n==2)editGame(game);
                    else message("Controllers & saves","Supports NES, SNES, GBA, GB/GBC, Sega (Genesis/CD/SMS/GG/SG-1000), Arcade (CPS1/CPS2/CPS3/Neo Geo), and PlayStation using a connected TV/USB/Bluetooth controller or the paired phone gamepad. Save and Load are available from the in-game Back menu (or Select + Start). Cheats are stored per game and applied at launch.",()->gameMore(game));
                }).setNegativeButton("Back",(d,w)->details(game)).create(),()->details(game));
    }

    private void showGameOptionsPopup(RetroLibrary.Game game,View anchor){
        if(game==null||anchor==null||closed||!resumed)return;
        dismissGameOptionsPopup(false,true);
        focusId=game.id;
        float density=host.getResources().getDisplayMetrics().density;
        int active=0;for(RetroLibrary.Cheat cheat:game.cheats)if(cheat.enabled)active++;
        List<LiquidGlassDropdown.Item> items=new ArrayList<>();
        items.add(new LiquidGlassDropdown.Item(game.favorite?"Remove favorite":"Add to favorites","★",game.favorite,false));
        items.add(new LiquidGlassDropdown.Item("Cheats · "+active+" active","✦",false,false));
        items.add(new LiquidGlassDropdown.Item("Flip 3D Box Art","⟲",false,false));
        items.add(new LiquidGlassDropdown.Item("Find cover art online","↓",false,false));
        items.add(new LiquidGlassDropdown.Item("Edit title & cover","✎",false,false));
        items.add(new LiquidGlassDropdown.Item("Controller & save help","⊕",false,true));
        items.add(new LiquidGlassDropdown.Item("Game details","ⓘ",false,false));
        Runnable[] actions={
                ()->job(()->{final boolean wasFav=game.favorite;library.favorite(game.id);invalidateLibraryCache();return wasFav?"Removed from favorites":"Added to favorites";},this::show),
                ()->cheats(game),
                this::flipSelectedCover,
                ()->confirmOnlineArtwork(game,this::show),
                ()->editGame(game),
                ()->message("Controllers & saves","Supports NES, SNES, GBA, GB/GBC, Sega (Genesis/CD/SMS/GG/SG-1000), Arcade (CPS1/CPS2/CPS3/Neo Geo), and PlayStation using a connected TV/USB/Bluetooth controller or the paired phone gamepad. Save and Load are available from the in-game Back menu (or Select + Start).",this::show),
                ()->details(game)
        };
        final PopupWindow[] popupRef={null};
        boolean touchMobile=isTouchMobile();
        int[] safeInsets=safeDisplayInsets();
        LiquidGlassDropdown.BuiltMenu built=LiquidGlassDropdown.buildMenu(
                host,
                "GAME OPTIONS",
                items,
                density,
                14f*density,
                CartridgeCover.TITLE_TYPEFACE,
                false,
                false,
                motionAllowed(),
                dp(256),
                dp(touchMobile?44:42),
                index->{
                    dismissGameOptionsPopup(false,false,actions[index]);
                },
                ()->dismissGameOptionsPopup(true));
        int sw=host.getResources().getDisplayMetrics().widthPixels;
        int safeSw=Math.max(dp(260),sw-safeInsets[0]-safeInsets[2]);
        int popupWidth=Math.max(dp(256),Math.min(built.estimatedWidthPx,safeSw-dp(24)));
        PopupWindow popup=new PopupWindow(built.container,popupWidth,ViewGroup.LayoutParams.WRAP_CONTENT,true);
        popupRef[0]=popup;
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(14));popup.setOutsideTouchable(true);popup.setFocusable(true);
        optionsPopup=popup;optionsSurface=built.container;optionsRestoreFocus=true;optionsDismissing=false;
        int[] anchorLoc=new int[2];anchor.getLocationOnScreen(anchorLoc);
        int sh=host.getResources().getDisplayMetrics().heightPixels;
        int estH=Math.min(built.estimatedHeightPx,sh-dp(32));
        boolean fitsBelow=anchorLoc[1]+anchor.getHeight()+dp(4)+estH<=sh-dp(16);
        optionsPivotX=Math.max(0f,Math.min(popupWidth,popupWidth-anchor.getWidth()*0.5f));
        optionsPivotY=fitsBelow?0f:estH;
        popup.setOnDismissListener(()->{
            if(optionsPopup==popup)optionsPopup=null;
            if(optionsSurface==built.container)optionsSurface=null;
            optionsDismissing=false;
            if(optionsRestoreFocus&&resumed&&!closed&&anchor.isAttachedToWindow())anchor.requestFocus();
        });
        if(fitsBelow){
            popup.showAsDropDown(anchor,0,dp(4),Gravity.END);
        }else{
            int x=Math.max(dp(16),Math.min(anchorLoc[0]+anchor.getWidth()-popupWidth,sw-popupWidth-dp(16)));
            int y=Math.max(dp(16),anchorLoc[1]-estH-dp(4));
            optionsPivotX=Math.max(0f,Math.min(popupWidth,(anchorLoc[0]+anchor.getWidth()*0.5f)-x));
            optionsPivotY=estH;
            popup.showAtLocation(anchor,Gravity.TOP|Gravity.START,x,y);
        }
        built.container.post(()->{
            if(optionsPopup==popup&&popup.isShowing()){
                LiquidGlassDropdown.animateUnfold(built.container,optionsPivotX,optionsPivotY,motionAllowed());
                if(!built.rows.isEmpty())built.rows.get(0).requestFocus();
            }
        });
    }

    private void dismissGameOptionsPopup(boolean restoreFocus){dismissGameOptionsPopup(restoreFocus,false,null);}
    private void dismissGameOptionsPopup(boolean restoreFocus,boolean immediate){dismissGameOptionsPopup(restoreFocus,immediate,null);}
    private void dismissGameOptionsPopup(boolean restoreFocus,boolean immediate,Runnable after){
        PopupWindow popup=optionsPopup;
        if(popup==null){if(after!=null)after.run();return;}
        if(optionsDismissing){if(immediate&&popup.isShowing())popup.dismiss();return;}
        optionsRestoreFocus=restoreFocus;
        View surface=optionsSurface;
        float px=optionsPivotX,py=optionsPivotY;
        boolean animate=!immediate&&motionAllowed()&&resumed&&!closed&&surface!=null&&popup.isShowing();
        if(!animate){
            optionsPopup=null;optionsSurface=null;
            if(popup.isShowing())popup.dismiss();
            if(after!=null)after.run();
            return;
        }
        optionsDismissing=true;
        LiquidGlassDropdown.animateFoldAndFinish(surface,px,py,true,()->{
            optionsDismissing=false;
            if(optionsPopup==popup)optionsPopup=null;
            if(optionsSurface==surface)optionsSurface=null;
            if(popup.isShowing())popup.dismiss();
            if(after!=null)after.run();
        });
    }

    private void artworkOptions(RetroLibrary.Game game,Runnable parent){
        showDialog(DetoxDialogStyle.builder(host).setTitle("Game artwork")
                .setItems(new String[]{"Find artwork online","Search cover by name","Choose image from this device"},(d,n)->{
                    if(n==0)confirmOnlineArtwork(game,()->artworkOptions(game,parent));
                    else if(n==1)promptCustomArtworkSearch(game,()->artworkOptions(game,parent));
                    else pickCover(game);
                }).setNegativeButton("Back",(d,w)->{if(parent!=null)parent.run();}).create(),parent);
    }

    private static final class CoverCandidate {
        final String folder, file;
        CoverCandidate(String folder, String file) { this.folder = folder; this.file = file; }
        String label() {
            String base = file.toLowerCase(Locale.ROOT).endsWith(".png") ? file.substring(0, file.length() - 4) : file;
            String tag = "Named_Titles".equals(folder) ? "Title" : "Named_Snaps".equals(folder) ? "Snap" : "Box";
            return "[" + tag + "]  " + base;
        }
    }

    private void promptCustomArtworkSearch(RetroLibrary.Game game,Runnable parent){
        EditText input=new EditText(host);
        input.setSingleLine(true);
        String seed=RetroArtworkPolicy.suggestedSearchTitle(game.name);
        input.setText(seed);
        input.setSelection(seed.length());
        input.setHint("e.g. Super Mario World");
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        input.setPadding(dp(14),dp(12),dp(14),dp(12));
        FrameLayout box=new FrameLayout(host);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(20),dp(8),dp(20),dp(4));
        box.addView(input,lp);
        final AlertDialog[] holder=new AlertDialog[1];
        Runnable submit=()->{
            String q=input.getText().toString().trim();
            if(q.isEmpty()){Toast.makeText(host,"Enter a game title first",Toast.LENGTH_SHORT).show();return;}
            if(holder[0]!=null&&holder[0].isShowing())holder[0].dismiss();
            runCustomArtworkSearch(game,q,parent);
        };
        input.setOnEditorActionListener((v,actionId,ev)->{
            if(actionId==android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH||actionId==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){
                submit.run();return true;
            }
            return false;
        });
        AlertDialog d=DetoxDialogStyle.builder(host)
                .setTitle("Search cover by name")
                .setMessage("Enter a keyword or game title for "+game.platform+". Searches Libretro box art, title screens, and snapshots.")
                .setView(box)
                .setPositiveButton("Search",(dlg,w)->submit.run())
                .setNegativeButton("Cancel",(dlg,w)->{if(parent!=null)parent.run();})
                .create();
        holder[0]=d;
        showDialog(d,parent);
    }

    private void runCustomArtworkSearch(RetroLibrary.Game game,String query,Runnable parent){
        if(busy){Toast.makeText(host,"Library operation in progress",Toast.LENGTH_SHORT).show();return;}
        String system=RetroArtworkPolicy.onlineSystem(game.platform);
        String repository=RetroArtworkPolicy.onlineRepository(game.platform);
        if(system==null||repository==null){
            message("Unavailable","Online artwork is not available for "+game.platform+".",parent);
            return;
        }
        busy=true;
        dismiss();
        final CancellationSignal request=cancel;
        Toast.makeText(host,"Searching Libretro covers for \""+query+"\"…",Toast.LENGTH_SHORT).show();
        worker.execute(()->{
            List<CoverCandidate> matches=new ArrayList<>();
            String error=null;
            try{
                List<String> boxCatalog=fetchOnlineBoxartCatalog(system,repository,"Named_Boxarts",BOXART_CATALOG_CACHE,request);
                if(boxCatalog!=null){
                    for(String f:RetroArtworkPolicy.searchCatalogMatches(boxCatalog,query,20))
                        matches.add(new CoverCandidate("Named_Boxarts",f));
                }
                if(matches.size()<6){
                    for(String folder:new String[]{"Named_Titles","Named_Snaps"}){
                        if(request.isCanceled())break;
                        List<String> alt=fetchOnlineBoxartCatalog(system,repository,folder,BOXART_CATALOG_CACHE,request);
                        if(alt!=null){
                            for(String f:RetroArtworkPolicy.searchCatalogMatches(alt,query,Math.max(4,12-matches.size())))
                                matches.add(new CoverCandidate(folder,f));
                        }
                        if(matches.size()>=20)break;
                    }
                }
            }catch(Exception e){
                if(!(e instanceof OperationCanceledException))error=safe(e);
            }
            final String err=error;
            ui.post(()->{
                busy=false;
                if(closed||!resumed||request!=cancel)return;
                if(matches.isEmpty()){
                    if(err!=null){
                        message("Search failed","Could not reach Libretro's thumbnail server: "+err,()->promptCustomArtworkSearch(game,parent));
                    }else{
                        message("No covers found","No "+game.platform+" cover matched \""+query+"\". Try a shorter keyword (e.g. \"Mario\") or Pause → 'Save Frame as Cover Art'.",()->promptCustomArtworkSearch(game,parent));
                    }
                    return;
                }
                if(matches.size()==1){
                    CoverCandidate pick=matches.get(0);
                    job(()->downloadSpecificCover(game,system,repository,pick.folder,pick.file,request,false),this::showAfterCoverChange);
                    return;
                }
                String[] labels=new String[matches.size()];
                for(int i=0;i<matches.size();i++)labels[i]=matches.get(i).label();
                showDialog(DetoxDialogStyle.builder(host)
                        .setTitle("Covers for \""+query+"\" ("+matches.size()+")")
                        .setItems(labels,(d,idx)->{
                            if(idx>=0&&idx<matches.size()){
                                CoverCandidate pick=matches.get(idx);
                                job(()->downloadSpecificCover(game,system,repository,pick.folder,pick.file,request,false),this::showAfterCoverChange);
                            }
                        })
                        .setNegativeButton("Search again",(d,w)->promptCustomArtworkSearch(game,parent))
                        .create(),parent);
            });
        });
    }

    private String downloadSpecificCover(RetroLibrary.Game game,String system,String repository,String folder,String file,CancellationSignal signal,boolean preserveStorage)throws Exception{
        String encodedSystem=android.net.Uri.encode(system);
        String cdn="https://thumbnails.libretro.com/"+encodedSystem+"/"+folder+"/";
        boolean[] reachable={false};
        IOException lastError=null;
        try{
            Bitmap bitmap=fetchOnlineCover(cdn,file,reachable,signal);
            if(bitmap!=null){
                saveOnlineCover(game,bitmap,signal,preserveStorage);
                return "Named_Titles".equals(folder)?"Title screen saved as cover art":"Named_Snaps".equals(folder)?"Gameplay snapshot saved as cover art":COVER_DOWNLOAD_SUCCESS;
            }
        }catch(IOException network){if(signal!=null)signal.throwIfCanceled();lastError=network;}
        String github="https://raw.githubusercontent.com/libretro-thumbnails/"+repository+"/master/"+folder+"/";
        try{
            Bitmap bitmap=fetchOnlineCover(github,file,reachable,signal);
            if(bitmap!=null){
                saveOnlineCover(game,bitmap,signal,preserveStorage);
                return "Named_Titles".equals(folder)?"Title screen saved as cover art":"Named_Snaps".equals(folder)?"Gameplay snapshot saved as cover art":COVER_DOWNLOAD_SUCCESS;
            }
        }catch(IOException network){if(signal!=null)signal.throwIfCanceled();lastError=network;}
        if(lastError!=null&&!reachable[0])throw new IOException("Could not download that cover image. Check your internet connection.",lastError);
        return "That cover file was unavailable on the server. Try another match.";
    }

    private void confirmOnlineArtwork(RetroLibrary.Game game){confirmOnlineArtwork(game,()->gameMore(game));}
    private void confirmOnlineArtwork(RetroLibrary.Game game,Runnable parent){
        showDialog(DetoxDialogStyle.builder(host).setTitle("Find cover art online?")
                .setMessage("Rudra Retro checks Libretro's public thumbnail server, then its official GitHub thumbnail catalog, and saves a matching cover on this device. Only the game filename is requested; the ROM file and its contents are never uploaded. Some multicarts and modified ROMs have no catalog cover. Artwork may be copyrighted by its original owners.")
                .setPositiveButton("Download",(d,w)->{CancellationSignal request=cancel;job(()->downloadOnlineCover(game,request),this::showAfterCoverChange);})
                .setNegativeButton("Cancel",(d,w)->parent.run()).create(),parent);
    }

    private String downloadOnlineCover(RetroLibrary.Game game,CancellationSignal signal)throws Exception{return downloadOnlineCover(game,null,signal,false,BOXART_CATALOG_CACHE);}
    private String downloadOnlineCover(RetroLibrary.Game game,CancellationSignal signal,boolean preserveStorage,Map<String,CatalogEntry> catalogCache)throws Exception{return downloadOnlineCover(game,null,signal,preserveStorage,catalogCache);}
    private String downloadOnlineCover(RetroLibrary.Game game,String overrideQuery,CancellationSignal signal,boolean preserveStorage,Map<String,CatalogEntry> catalogCache)throws Exception{
        if(signal!=null)signal.throwIfCanceled();
        String lookupName=(overrideQuery!=null&&!overrideQuery.trim().isEmpty())?overrideQuery.trim():game.name;
        String lookupTitle=(overrideQuery!=null&&!overrideQuery.trim().isEmpty())?overrideQuery.trim():game.title();
        List<String> names=RetroArtworkPolicy.onlineFilenames(lookupName,game.platform);
        String system=RetroArtworkPolicy.onlineSystem(game.platform);
        String repository=RetroArtworkPolicy.onlineRepository(game.platform);
        if(system==null||repository==null||names.isEmpty())throw new IOException("Online artwork is not available for this game system");
        List<String> candidates=new ArrayList<>();
        for(String name:names){
            String f=name+".png";
            if(!candidates.contains(f))candidates.add(f);
            if(candidates.size()>=12)break;
        }
        boolean[] githubReachable={false},cdnReachable={false};IOException cdnFailure=null,githubFailure=null;
        String encodedSystem=android.net.Uri.encode(system);
        String cdn="https://thumbnails.libretro.com/"+encodedSystem+"/Named_Boxarts/";
        for(String file:candidates){
            if(signal!=null)signal.throwIfCanceled();
            try{Bitmap bitmap=fetchOnlineCover(cdn,file,cdnReachable,signal);if(bitmap!=null)return saveOnlineCover(game,bitmap,signal,preserveStorage);}
            catch(IOException network){if(signal!=null)signal.throwIfCanceled();cdnFailure=network;break;}
        }
        List<String> catalog=fetchOnlineBoxartCatalog(system,repository,"Named_Boxarts",catalogCache!=null?catalogCache:BOXART_CATALOG_CACHE,signal);
        if(catalog!=null){
            String matched=RetroArtworkPolicy.bestCatalogMatch(catalog,lookupName,lookupTitle,game.platform);
            if(matched!=null&&!candidates.contains(matched)){
                candidates.add(0,matched);
                if(cdnFailure==null){
                    if(signal!=null)signal.throwIfCanceled();
                    try{Bitmap bitmap=fetchOnlineCover(cdn,matched,cdnReachable,signal);if(bitmap!=null)return saveOnlineCover(game,bitmap,signal,preserveStorage);}
                    catch(IOException network){if(signal!=null)signal.throwIfCanceled();cdnFailure=network;}
                }
            }
        }
        String github="https://raw.githubusercontent.com/libretro-thumbnails/"+repository+"/master/Named_Boxarts/";
        for(String file:candidates){
            if(signal!=null)signal.throwIfCanceled();
            try{Bitmap bitmap=fetchOnlineCover(github,file,githubReachable,signal);if(bitmap!=null)return saveOnlineCover(game,bitmap,signal,preserveStorage);}
            catch(IOException network){if(signal!=null)signal.throwIfCanceled();githubFailure=network;break;}
        }
        // Fallback to Libretro Title Screens and Gameplay Snapshots when Box Art is missing (helpful for hacks/translations/bootlegs).
        if(cdnFailure==null){
            for(String folder:RetroArtworkPolicy.onlineFolders()){
                if("Named_Boxarts".equals(folder))continue;
                String altCdn="https://thumbnails.libretro.com/"+encodedSystem+"/"+folder+"/";
                for(String file:candidates){
                    if(signal!=null)signal.throwIfCanceled();
                    try{
                        Bitmap bitmap=fetchOnlineCover(altCdn,file,cdnReachable,signal);
                        if(bitmap!=null){
                            saveOnlineCover(game,bitmap,signal,preserveStorage);
                            return "Named_Titles".equals(folder)
                                    ?"Title screen saved as cover art"
                                    :"Gameplay snapshot saved as cover art";
                        }
                    }catch(IOException network){if(signal!=null)signal.throwIfCanceled();cdnFailure=network;break;}
                }
                if(cdnFailure!=null)break;
            }
        }
        if((githubFailure!=null&&!githubReachable[0])||(cdnFailure!=null&&!cdnReachable[0])||(githubFailure!=null&&cdnFailure!=null)){
            IOException cause=githubFailure!=null?githubFailure:cdnFailure;
            throw new IOException("Could not complete the online artwork lookup. Check the TV's internet connection and try again.",cause);
        }
        return "No matching online cover was found. Try 'Search cover by name' or Pause → 'Save Frame as Cover Art' while playing.";
    }

    private static final class BoundedInputStream extends FilterInputStream {
        private long remaining;
        BoundedInputStream(InputStream in,long maxBytes){super(in);this.remaining=maxBytes;}
        @Override public int read()throws IOException{
            if(remaining<=0)throw new IOException("Response exceeds size limit");
            int b=super.read();
            if(b>=0)remaining--;
            return b;
        }
        @Override public int read(byte[] buf,int off,int len)throws IOException{
            if(remaining<=0)throw new IOException("Response exceeds size limit");
            int n=super.read(buf,off,(int)Math.min(len,remaining));
            if(n>0)remaining-=n;
            return n;
        }
    }

    private interface JsonStreamParser<T>{T parse(android.util.JsonReader reader)throws IOException;}

    private static <T> T fetchGitHubJson(String address,CancellationSignal signal,long maxBytes,String userAgent,JsonStreamParser<T> parser)throws IOException{
        HttpURLConnection connection=null;
        try{
            if(signal!=null)signal.throwIfCanceled();
            connection=(HttpURLConnection)new URL(address).openConnection();
            if(signal!=null){final HttpURLConnection active=connection;signal.setOnCancelListener(()->{Thread t=new Thread(active::disconnect,"Detox-NetCancel");t.setDaemon(true);t.start();});signal.throwIfCanceled();}
            connection.setConnectTimeout(3000);connection.setReadTimeout(12000);connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent",userAgent);
            connection.setRequestProperty("Accept","application/vnd.github+json,application/json");
            int code=connection.getResponseCode();if(signal!=null)signal.throwIfCanceled();
            if(code==HttpURLConnection.HTTP_NOT_FOUND||code==HttpURLConnection.HTTP_GONE
                    ||code==HttpURLConnection.HTTP_FORBIDDEN||code==429)return null;
            if(code!=HttpURLConnection.HTTP_OK)throw new IOException("Catalog returned HTTP "+code);
            int length=connection.getContentLength();
            if(length>maxBytes)return null;
            try(InputStream raw=connection.getInputStream();
                android.util.JsonReader reader=new android.util.JsonReader(
                        new InputStreamReader(new BoundedInputStream(raw,maxBytes),StandardCharsets.UTF_8))){
                T parsed=parser.parse(reader);
                if(signal!=null)signal.throwIfCanceled();
                return parsed;
            }
        }finally{if(signal!=null)signal.setOnCancelListener(null);if(connection!=null)connection.disconnect();}
    }

    private static String readTreeDirSha(android.util.JsonReader reader,String targetName)throws IOException{
        String found=null;
        reader.beginObject();
        while(reader.hasNext()){
            String key=reader.nextName();
            if("tree".equals(key)&&reader.peek()==android.util.JsonToken.BEGIN_ARRAY){
                reader.beginArray();
                while(reader.hasNext()){
                    String path=null,sha=null;
                    reader.beginObject();
                    while(reader.hasNext()){
                        String fk=reader.nextName();
                        if("path".equals(fk)&&reader.peek()==android.util.JsonToken.STRING)path=reader.nextString();
                        else if("sha".equals(fk)&&reader.peek()==android.util.JsonToken.STRING)sha=reader.nextString();
                        else reader.skipValue();
                    }
                    reader.endObject();
                    if(found==null&&targetName.equals(path)&&sha!=null&&!sha.isEmpty())found=sha;
                }
                reader.endArray();
            }else reader.skipValue();
        }
        reader.endObject();
        return found;
    }

    private static List<String> readTreeFiles(android.util.JsonReader reader,boolean directSubtree,String requiredPrefix,String extLower)throws IOException{
        List<String> files=new ArrayList<>();
        reader.beginObject();
        while(reader.hasNext()){
            String key=reader.nextName();
            if("tree".equals(key)&&reader.peek()==android.util.JsonToken.BEGIN_ARRAY){
                reader.beginArray();
                while(reader.hasNext()){
                    String path=null;
                    reader.beginObject();
                    while(reader.hasNext()){
                        String fk=reader.nextName();
                        if("path".equals(fk)&&reader.peek()==android.util.JsonToken.STRING)path=reader.nextString();
                        else reader.skipValue();
                    }
                    reader.endObject();
                    if(path==null)continue;
                    if(directSubtree){
                        if(path.toLowerCase(Locale.ROOT).endsWith(extLower))files.add(path);
                    }else if(requiredPrefix!=null&&path.startsWith(requiredPrefix)&&path.toLowerCase(Locale.ROOT).endsWith(extLower)){
                        files.add(path.substring(requiredPrefix.length()));
                    }
                }
                reader.endArray();
            }else reader.skipValue();
        }
        reader.endObject();
        return files;
    }

    private static String readContentsDirSha(android.util.JsonReader reader,String targetName)throws IOException{
        String found=null;
        reader.beginArray();
        while(reader.hasNext()){
            String name=null,sha=null;
            reader.beginObject();
            while(reader.hasNext()){
                String fk=reader.nextName();
                if("name".equals(fk)&&reader.peek()==android.util.JsonToken.STRING)name=reader.nextString();
                else if("sha".equals(fk)&&reader.peek()==android.util.JsonToken.STRING)sha=reader.nextString();
                else reader.skipValue();
            }
            reader.endObject();
            if(found==null&&targetName.equals(name)&&sha!=null&&!sha.isEmpty())found=sha;
        }
        reader.endArray();
        return found;
    }

    private static final java.util.regex.Pattern CDN_HREF_PNG_PATTERN =
            java.util.regex.Pattern.compile("<a\\s+href=\"([^\"]+\\.png)\"", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static String unescapeBasicHtml(String raw){
        if(raw==null||raw.indexOf('&')<0)return raw;
        return raw.replace("&amp;","&").replace("&quot;","\"").replace("&#39;","'").replace("&lt;","<").replace("&gt;",">");
    }

    /** Primary catalog source: Libretro nginx directory index (no GitHub API 403 rate limits). */
    private static List<String> fetchCdnDirectoryCatalog(String system,String folder,CancellationSignal signal){
        HttpURLConnection connection=null;
        final long maxHtmlBytes=6L*1024L*1024L;
        try{
            String url="https://thumbnails.libretro.com/"+android.net.Uri.encode(system)+"/"+folder+"/";
            connection=openHttpsVerified(url,4000,12000,"RudraLauncher-RetroArtwork/1.3","text/html,*/*;q=0.5",signal,"Detox-DirCancel");
            int code=connection.getResponseCode();
            if(signal!=null)signal.throwIfCanceled();
            if(code!=HttpURLConnection.HTTP_OK)return null;
            List<String> files=new ArrayList<>();
            try(java.io.BufferedReader br=new java.io.BufferedReader(
                    new InputStreamReader(new BoundedInputStream(connection.getInputStream(),maxHtmlBytes),StandardCharsets.UTF_8))){
                String line;
                while((line=br.readLine())!=null){
                    if(signal!=null)signal.throwIfCanceled();
                    java.util.regex.Matcher m=CDN_HREF_PNG_PATTERN.matcher(line);
                    while(m.find()){
                        String href=unescapeBasicHtml(m.group(1));
                        if(href==null||href.startsWith("../")||href.contains("/"))continue;
                        String decoded=android.net.Uri.decode(href);
                        if(decoded!=null&&decoded.toLowerCase(Locale.ROOT).endsWith(".png"))files.add(decoded);
                    }
                }
            }
            return files.isEmpty()?null:files;
        }catch(OperationCanceledException cancelled){
            throw cancelled;
        }catch(Exception ignored){
            return null;
        }finally{
            if(signal!=null)signal.setOnCancelListener(null);
            if(connection!=null)connection.disconnect();
        }
    }

    private List<String> fetchOnlineBoxartCatalog(String system,String repository,String folder,Map<String,CatalogEntry> catalogCache,CancellationSignal signal){
        long now=System.currentTimeMillis();
        String cacheKey=system+"|"+folder;
        if(catalogCache!=null){
            CatalogEntry cached=catalogCache.get(cacheKey);
            if(cached!=null){
                if(now<cached.expiresAtMs)return cached.files.isEmpty()?null:cached.files;
                catalogCache.remove(cacheKey);
            }
        }
        List<String> cdnFiles=fetchCdnDirectoryCatalog(system,folder,signal);
        if(cdnFiles!=null&&!cdnFiles.isEmpty()){
            if(catalogCache!=null)catalogCache.put(cacheKey,new CatalogEntry(cdnFiles,now+CATALOG_POSITIVE_TTL_MS));
            return cdnFiles;
        }
        final long maxCatalogBytes=12L*1024L*1024L;
        final String ua="RudraLauncher-RetroArtwork/1.3";
        try{
            String folderSha=fetchGitHubJson("https://api.github.com/repos/libretro-thumbnails/"+repository+"/git/trees/master",
                    signal,maxCatalogBytes,ua,r->readTreeDirSha(r,folder));
            boolean directSubtree=folderSha!=null&&!folderSha.isEmpty();
            String treeUrl=directSubtree
                    ?"https://api.github.com/repos/libretro-thumbnails/"+repository+"/git/trees/"+folderSha
                    :"https://api.github.com/repos/libretro-thumbnails/"+repository+"/git/trees/master?recursive=1";
            List<String> files=fetchGitHubJson(treeUrl,signal,maxCatalogBytes,ua,
                    r->readTreeFiles(r,directSubtree,folder+"/",".png"));
            if(files==null||files.isEmpty()){
                if(catalogCache!=null)catalogCache.put(cacheKey,new CatalogEntry(Collections.emptyList(),now+CATALOG_NEGATIVE_TTL_MS));
                return null;
            }
            if(catalogCache!=null)catalogCache.put(cacheKey,new CatalogEntry(files,now+CATALOG_POSITIVE_TTL_MS));
            return files;
        }catch(OperationCanceledException cancelled){
            throw cancelled;
        }catch(Exception ignored){
            if(catalogCache!=null)catalogCache.put(cacheKey,new CatalogEntry(Collections.emptyList(),now+CATALOG_NEGATIVE_TTL_MS));
            return null;
        }
    }

    private String saveOnlineCover(RetroLibrary.Game game,Bitmap bitmap,CancellationSignal signal,boolean preserveStorage)throws Exception{
        try{
            if(signal!=null)signal.throwIfCanceled();
            if(preserveStorage){
                long required=BULK_ARTWORK_FREE_SPACE_RESERVE+bitmap.getByteCount();
                if(host.getFilesDir().getUsableSpace()<required)
                    throw new IOException("Stopped to preserve at least 128 MB of free TV storage. Free space, then run the update again.");
            }
            library.setCover(game.id,bitmap);
        }
        finally{if(!bitmap.isRecycled())bitmap.recycle();}
        return COVER_DOWNLOAD_SUCCESS;
    }

    private static Bitmap fetchOnlineCover(String baseUrl,String file,boolean[] reachable,CancellationSignal signal)throws IOException{
        return fetchOnlineCoverInternal(baseUrl,file,reachable,signal,0);
    }

    private static HttpURLConnection openHttpsVerified(String startUrl,int connectMs,int readMs,String ua,String accept,CancellationSignal signal,String cancelThreadName)throws IOException{
        String current=startUrl;
        for(int hop=0;hop<5;hop++){
            if(signal!=null)signal.throwIfCanceled();
            URL parsed=new URL(current);
            if(!"https".equalsIgnoreCase(parsed.getProtocol()))throw new IOException("Blocked non-HTTPS URL");
            HttpURLConnection conn=(HttpURLConnection)parsed.openConnection();
            if(signal!=null){final HttpURLConnection active=conn;signal.setOnCancelListener(()->{Thread t=new Thread(active::disconnect,cancelThreadName);t.setDaemon(true);t.start();});}
            conn.setConnectTimeout(connectMs);conn.setReadTimeout(readMs);conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent",ua);
            if(accept!=null)conn.setRequestProperty("Accept",accept);
            int code=conn.getResponseCode();
            if(code==HttpURLConnection.HTTP_MOVED_PERM||code==HttpURLConnection.HTTP_MOVED_TEMP||code==HttpURLConnection.HTTP_SEE_OTHER||code==307||code==308){
                String loc=conn.getHeaderField("Location");
                conn.disconnect();
                if(loc==null||loc.isEmpty())throw new IOException("Redirect without location");
                current=new URL(parsed,loc).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects");
    }

    private static Bitmap fetchOnlineCoverInternal(String baseUrl,String file,boolean[] reachable,CancellationSignal signal,int depth)throws IOException{
        HttpURLConnection connection=null;
        try{
            if(signal!=null)signal.throwIfCanceled();
            String address=baseUrl+android.net.Uri.encode(file,"/");
            connection=openHttpsVerified(address,3000,4500,"RudraLauncher-RetroArtwork/1.2","image/png,image/*;q=0.9,*/*;q=0.5",signal,"Detox-ArtCancel");
            int code=connection.getResponseCode();if(signal!=null)signal.throwIfCanceled();if(reachable!=null)reachable[0]=true;
            if(code==HttpURLConnection.HTTP_NOT_FOUND||code==HttpURLConnection.HTTP_GONE)return null;
            if(code!=HttpURLConnection.HTTP_OK)throw new IOException("Artwork source returned HTTP "+code);
            String contentType=connection.getContentType();
            if(contentType!=null&&(contentType.toLowerCase(Locale.ROOT).startsWith("text/html")||contentType.toLowerCase(Locale.ROOT).contains("json")))return null;
            int length=connection.getContentLength();
            if(length>3*1024*1024)return null;
            byte[] bytes;
            try(InputStream input=connection.getInputStream()){bytes=RetroLibrary.limited(input,3*1024*1024);}
            if(signal!=null)signal.throwIfCanceled();
            if(depth<2&&bytes.length>4&&bytes.length<300){
                String target=new String(bytes,java.nio.charset.StandardCharsets.UTF_8).trim();
                if(target.startsWith("../Named_Boxarts/"))target=target.substring("../Named_Boxarts/".length());
                if(target.toLowerCase(Locale.ROOT).endsWith(".png")&&!target.contains("\n")&&!target.contains("..")&&!target.startsWith("/")&&!target.contains("\\")&&!target.equals(file)){
                    return fetchOnlineCoverInternal(baseUrl,target,reachable,signal,depth+1);
                }
            }
            Bitmap bitmap=decodeOnlineCover(bytes);
            if(signal!=null&&signal.isCanceled()){
                if(bitmap!=null)bitmap.recycle();
                signal.throwIfCanceled();
            }
            return bitmap;
        }finally{if(signal!=null)signal.setOnCancelListener(null);if(connection!=null)connection.disconnect();}
    }

    private static Bitmap decodeOnlineCover(byte[] bytes){
        if(bytes==null||bytes.length==0)return null;
        BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);
        if(options.outWidth<=0||options.outHeight<=0||(long)options.outWidth*options.outHeight>40000000)return null;
        options.inJustDecodeBounds=false;options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        int sample=1;while(options.outWidth/sample>512||options.outHeight/sample>768)sample*=2;options.inSampleSize=sample;
        try{return BitmapFactory.decodeByteArray(bytes,0,bytes.length,options);}catch(OutOfMemoryError tooLarge){return null;}
    }

    private List<RetroLibrary.Cheat> copyCheats(List<RetroLibrary.Cheat> source){
        List<RetroLibrary.Cheat> copy=new ArrayList<>();
        if(source!=null)for(RetroLibrary.Cheat item:source)if(item!=null)copy.add(new RetroLibrary.Cheat(item.code,item.description,item.enabled));
        return copy;
    }

    private void cheats(RetroLibrary.Game game){cheats(game,this::show,0);}
    private void cheats(RetroLibrary.Game game,Runnable parent){cheats(game,parent,0);}
    private void cheats(RetroLibrary.Game game,Runnable parent,int scrollToPos){
        if(!RetroEmulators.supportsCheats(game.platform)){
            message(game.platform+" cheats unavailable",RetroCheatPolicy.hint(game.platform),parent);
            return;
        }
        List<RetroLibrary.Cheat> saved=copyCheats(game.cheats);
        boolean hasSaved=!saved.isEmpty();
        int enabledCount=0;for(RetroLibrary.Cheat item:saved)if(item.enabled)enabledCount++;
        final boolean anyOff=enabledCount<saved.size();
        final boolean hasOnline=RetroCheatPolicy.onlineCheatSystem(game.platform)!=null;
        int extra=hasSaved?6:4;
        String[] rows=new String[saved.size()+extra];
        rows[0]="Add cheat code";
        rows[1]="Import .cht cheat file";
        rows[2]=hasOnline?"Find cheats online":"Find cheats online (not available)";
        rows[3]="Supported formats · "+saved.size()+" / "+RetroCheatPolicy.MAX_CHEATS_PER_GAME+" saved";
        if(hasSaved){
            rows[4]=anyOff?"Enable all cheats":"Disable all cheats";
            rows[5]="Clear all cheats";
        }
        for(int i=0;i<saved.size();i++){
            RetroLibrary.Cheat cheat=saved.get(i);
            String label=cheat.description==null||cheat.description.trim().isEmpty()?cheat.code:cheat.description+" · "+cheat.code;
            rows[i+extra]=label;
        }
        String titleCount=hasSaved?" ("+enabledCount+"/"+saved.size()+" On)":"";
        // Do not combine AlertDialog.setMessage() with setItems(): several TV builds hide the list.
        AlertDialog cheatDialog=DetoxDialogStyle.builder(host).setTitle(game.platform+" cheats"+titleCount+" · "+game.title())
                .setItems(rows,(d,index)->{
                    if(index==0)addCheat(game,saved,parent);
                    else if(index==1)pickCheatFile(game);
                    else if(index==2)confirmOnlineCheats(game,parent);
                    else if(index==3)message("Supported "+game.platform+" cheats",RetroCheatPolicy.hint(game.platform)+"\n\nImported .cht entries stay attached to this game. You can also toggle cheats live inside Pause → Controls & Game → Cheats.",()->cheats(game,parent,3));
                    else if(hasSaved&&index==4){
                        List<RetroLibrary.Cheat> next=copyCheats(saved);
                        boolean enable=anyOff;
                        for(RetroLibrary.Cheat item:next)item.enabled=enable;
                        job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return enable?"All cheats enabled":"All cheats disabled";},()->{game.cheats=next;cheats(game,parent,4);});
                    }else if(hasSaved&&index==5){
                        showDialog(DetoxDialogStyle.builder(host).setTitle("Clear all cheats?").setMessage("Remove all "+saved.size()+" saved cheat(s) for "+game.title()+"?")
                                .setPositiveButton("Clear",(x,w)->job(()->{library.setCheats(game.id,new ArrayList<>());invalidateLibraryCache();return "All cheats cleared";},()->{game.cheats=new ArrayList<>();cheats(game,parent,0);}))
                                .setNegativeButton("Cancel",(x,w)->cheats(game,parent,5)).create(),()->cheats(game,parent,5));
                    }else if(index>=extra&&index<saved.size()+extra)cheatActions(game,saved,index-extra,parent,index);
                })
                .setNegativeButton("Back",(d,w)->{if(parent!=null)parent.run();}).create();
        showDialog(cheatDialog,parent);
        if(dialog==cheatDialog&&cheatDialog.getListView()!=null){
            final android.widget.ListView lv=cheatDialog.getListView();
            if(rows.length>8){
                android.util.DisplayMetrics dm=host.getResources().getDisplayMetrics();
                int listMaxH=Math.round(dm.heightPixels*0.50f);
                android.view.ViewGroup.LayoutParams lvLp=lv.getLayoutParams();
                if(lvLp!=null){lvLp.height=listMaxH;lv.setLayoutParams(lvLp);}
                lv.setVerticalScrollBarEnabled(true);
            }
            if(!saved.isEmpty()){
                final android.widget.ListAdapter base=lv.getAdapter();
                if(base!=null){
                    final int accent=THEME_ACCENTS[retroTheme()];
                    final float cbDensity=host.getResources().getDisplayMetrics().density;
                    final boolean allowMotion=uiMotionAllowed();
                    lv.setAdapter(new android.widget.BaseAdapter(){
                        @Override public int getCount(){return base.getCount();}
                        @Override public Object getItem(int pos){return base.getItem(pos);}
                        @Override public long getItemId(int pos){return base.getItemId(pos);}
                        @Override public boolean areAllItemsEnabled(){return base.areAllItemsEnabled();}
                        @Override public boolean isEnabled(int pos){return base.isEnabled(pos);}
                        @Override public View getView(int pos,View convert,ViewGroup parentView){
                            View v=base.getView(pos,convert,parentView);
                            if(v instanceof TextView){
                                TextView tv=(TextView)v;
                                if(pos>=extra&&pos<saved.size()+extra){
                                    DetoxCheckboxDrawable cb=new DetoxCheckboxDrawable(accent,cbDensity);
                                    cb.setMotionAllowed(allowMotion);
                                    cb.setChecked(saved.get(pos-extra).enabled,false);
                                    tv.setCompoundDrawablesRelativeWithIntrinsicBounds(cb,null,null,null);
                                    tv.setCompoundDrawablePadding(dp(10));
                                }else{
                                    tv.setCompoundDrawablesRelativeWithIntrinsicBounds(null,null,null,null);
                                }
                            }
                            return v;
                        }
                    });
                }
            }
            if(scrollToPos>0&&scrollToPos<rows.length){
                lv.post(()->lv.setSelection(scrollToPos));
            }
        }
    }

    private void pickCheatFile(RetroLibrary.Game game){
        dismiss();
        pendingCheatGame=game;
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"text/plain","application/octet-stream"})
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{host.startActivityForResult(picker,CHT_REQUEST);}
        catch(RuntimeException failure){pendingCheatGame=null;message("Cheat file picker unavailable","This device does not have a compatible document picker.",()->cheats(game));}
    }

    private void confirmOnlineCheats(RetroLibrary.Game game,Runnable parent){
        if(RetroCheatPolicy.onlineCheatSystem(game.platform)==null){
            message("Online cheats unavailable",RetroCheatPolicy.hint(game.platform),()->cheats(game,parent));
            return;
        }
        showDialog(DetoxDialogStyle.builder(host).setTitle("Find cheats online?")
                .setMessage("Rudra Retro checks Libretro's public cheat catalog on GitHub and imports matching codes for this game on your TV. Only the game filename is requested; the ROM file is never uploaded. Imported cheats start Off until you turn them on.")
                .setPositiveButton("Download",(d,w)->{CancellationSignal request=cancel;job(()->{
                    String msg=downloadOnlineCheats(game,request);
                    try{game.cheats=library.get(game.id).cheats;}catch(Exception ignored){}
                    return msg;
                },()->cheats(game,parent));})
                .setNegativeButton("Cancel",(d,w)->cheats(game,parent)).create(),parent);
    }

    private String downloadOnlineCheats(RetroLibrary.Game game,CancellationSignal signal)throws Exception{
        String msg=downloadOnlineCheatsInternal(game,signal,CHEAT_CATALOG_CACHE);
        return msg!=null?msg:"No matching cheats were found in Libretro's catalog for this game.";
    }

    private String downloadOnlineCheatsInternal(RetroLibrary.Game game,CancellationSignal signal,Map<String,CatalogEntry> catalogCache)throws Exception{
        if(signal!=null)signal.throwIfCanceled();
        String system=RetroCheatPolicy.onlineCheatSystem(game.platform);
        if(system==null)throw new IOException("Online cheats are not available for "+game.platform);
        String base="https://raw.githubusercontent.com/libretro/libretro-database/master/cht/"+android.net.Uri.encode(system)+"/";

        List<String> directCandidates=new ArrayList<>();
        List<String> names=RetroArtworkPolicy.onlineFilenames(game.name,game.platform);
        String[] suffixes=RetroCheatPolicy.onlineSuffixes(game.platform);
        for(String name:names){
            for(String suffix:suffixes){
                String candidate=name+suffix;
                if(!directCandidates.contains(candidate))directCandidates.add(candidate);
            }
            if(directCandidates.size()>=8)break;
        }

        // Try top direct raw .cht candidates first (~250ms) before downloading multi-MB GitHub tree JSON.
        boolean[] reachable={false};IOException networkFailure=null;
        for(String file:directCandidates){
            if(signal!=null)signal.throwIfCanceled();
            try{
                String text=fetchOnlineText(base+android.net.Uri.encode(file,"/"),reachable,signal);
                if(text!=null&&!text.isEmpty()){
                    RetroCheatPolicy.ChtImport parsed=RetroCheatPolicy.parseCht(game.platform,text);
                    if(!parsed.cheats.isEmpty()){
                        return mergeImportedCheats(game,parsed,true);
                    }
                }
            }catch(IOException failure){
                if(signal!=null)signal.throwIfCanceled();
                networkFailure=failure;
                break;
            }
        }

        List<String> catalog=fetchOnlineCheatCatalog(system,catalogCache!=null?catalogCache:CHEAT_CATALOG_CACHE,signal);
        List<String> fallbackCandidates=new ArrayList<>();
        if(catalog!=null){
            String matched=RetroCheatPolicy.bestCatalogMatch(catalog,game.title(),game.name,game.platform);
            if(matched!=null&&!directCandidates.contains(matched))fallbackCandidates.add(matched);
        }
        for(String file:fallbackCandidates){
            if(signal!=null)signal.throwIfCanceled();
            try{
                String text=fetchOnlineText(base+android.net.Uri.encode(file,"/"),reachable,signal);
                if(text!=null&&!text.isEmpty()){
                    RetroCheatPolicy.ChtImport parsed=RetroCheatPolicy.parseCht(game.platform,text);
                    if(!parsed.cheats.isEmpty()){
                        return mergeImportedCheats(game,parsed,true);
                    }
                }
            }catch(IOException failure){
                if(signal!=null)signal.throwIfCanceled();
                networkFailure=failure;
                break;
            }
        }
        if(networkFailure!=null&&!reachable[0])
            throw new IOException("Could not complete the online cheat lookup. Check the TV's internet connection and try again.",networkFailure);
        return null;
    }

    private List<String> fetchOnlineCheatCatalog(String system,Map<String,CatalogEntry> catalogCache,CancellationSignal signal){
        long now=System.currentTimeMillis();
        if(catalogCache!=null){
            CatalogEntry cached=catalogCache.get(system);
            if(cached!=null){
                if(now<cached.expiresAtMs)return cached.files.isEmpty()?null:cached.files;
                catalogCache.remove(system);
            }
        }
        final String ua="RudraLauncher-RetroCheats/1.2";
        try{
            String sha=fetchGitHubJson("https://api.github.com/repos/libretro/libretro-database/contents/cht",
                    signal,4L*1024L*1024L,ua,r->readContentsDirSha(r,system));
            if(sha==null||sha.isEmpty()){
                if(catalogCache!=null)catalogCache.put(system,new CatalogEntry(Collections.emptyList(),now+CATALOG_NEGATIVE_TTL_MS));
                return null;
            }
            List<String> files=fetchGitHubJson("https://api.github.com/repos/libretro/libretro-database/git/trees/"+sha,
                    signal,8L*1024L*1024L,ua,r->readTreeFiles(r,true,null,".cht"));
            if(files==null||files.isEmpty()){
                if(catalogCache!=null)catalogCache.put(system,new CatalogEntry(Collections.emptyList(),now+CATALOG_NEGATIVE_TTL_MS));
                return null;
            }
            if(catalogCache!=null)catalogCache.put(system,new CatalogEntry(files,now+CATALOG_POSITIVE_TTL_MS));
            return files;
        }catch(OperationCanceledException cancelled){
            throw cancelled;
        }catch(Exception ignored){
            if(catalogCache!=null)catalogCache.put(system,new CatalogEntry(Collections.emptyList(),now+CATALOG_NEGATIVE_TTL_MS));
            return null;
        }
    }

    private static String fetchOnlineText(String address,boolean[] reachable,CancellationSignal signal)throws IOException{
        return fetchOnlineText(address,reachable,signal,RetroCheatPolicy.MAX_CHT_BYTES);
    }

    private static String fetchOnlineText(String address,boolean[] reachable,CancellationSignal signal,int maxBytes)throws IOException{
        HttpURLConnection connection=null;
        try{
            if(signal!=null)signal.throwIfCanceled();
            connection=openHttpsVerified(address,3000,maxBytes>RetroCheatPolicy.MAX_CHT_BYTES?12000:4500,"RudraLauncher-RetroCheats/1.2",null,signal,"Detox-CheatCancel");
            int code=connection.getResponseCode();if(signal!=null)signal.throwIfCanceled();if(reachable!=null)reachable[0]=true;
            if(code==HttpURLConnection.HTTP_NOT_FOUND||code==HttpURLConnection.HTTP_GONE)return null;
            if(code!=HttpURLConnection.HTTP_OK)throw new IOException("Cheat catalog returned HTTP "+code);
            int length=connection.getContentLength();
            if(length>maxBytes)return null;
            byte[] bytes;
            try(InputStream input=connection.getInputStream()){bytes=RetroLibrary.limited(input,maxBytes);}
            if(signal!=null)signal.throwIfCanceled();
            return new String(bytes,StandardCharsets.UTF_8);
        }finally{if(signal!=null)signal.setOnCancelListener(null);if(connection!=null)connection.disconnect();}
    }

    private String importCheats(RetroLibrary.Game game,Uri uri)throws Exception{
        if(uri==null||!"content".equals(uri.getScheme()))throw new IOException("Choose a .cht file from the document picker");
        byte[] bytes;
        try(InputStream input=host.getContentResolver().openInputStream(uri)){
            if(input==null)throw new IOException("Could not open the selected cheat file");
            bytes=RetroLibrary.limited(input,RetroCheatPolicy.MAX_CHT_BYTES);
        }
        String text=new String(bytes,StandardCharsets.UTF_8);
        if(text.startsWith("\uFEFF"))text=text.substring(1);
        RetroCheatPolicy.ChtImport parsed=RetroCheatPolicy.parseCht(game.platform,text);
        if(parsed.cheats.isEmpty())throw new IOException("This .cht file has no codes supported by the "+game.platform+" emulator ("+parsed.invalidCount+" skipped)");
        return mergeImportedCheats(game,parsed,false);
    }

    private String mergeImportedCheats(RetroLibrary.Game game,RetroCheatPolicy.ChtImport parsed,boolean startDisabled)throws Exception{
        RetroLibrary.Game fresh=library.get(game.id);
        List<RetroLibrary.Cheat> next=copyCheats(fresh!=null?fresh.cheats:null);
        Set<String> known=new HashSet<>();for(RetroLibrary.Cheat old:next)known.add(old.code);
        int added=0,addedOff=0,duplicates=0,limit=0;
        for(RetroCheatPolicy.ImportedCheat imported:parsed.cheats){
            if(!known.add(imported.code)){duplicates++;continue;}
            if(next.size()>=RetroCheatPolicy.MAX_CHEATS_PER_GAME){limit++;continue;}
            boolean en=!startDisabled&&imported.enabled;
            next.add(new RetroLibrary.Cheat(imported.code,imported.description,en));
            added++;
            if(!en)addedOff++;
        }
        if(added>0){library.setCheats(game.id,next);invalidateLibraryCache();}
        StringBuilder status=new StringBuilder(added==0?"No new cheats imported":"Imported "+added+" cheat(s)");
        if(!startDisabled&&added>0){
            int enabled=0;for(RetroCheatPolicy.ImportedCheat imported:parsed.cheats)if(imported.enabled)enabled++;
            status.append(" · ").append(enabled).append(" enabled in the file");
        }
        if(parsed.invalidCount>0)status.append(" · ").append(parsed.invalidCount).append(" unsupported skipped");
        if(duplicates>0)status.append(" · ").append(duplicates).append(" duplicate skipped");
        if(limit>0)status.append(" · ").append(limit).append(" skipped at the ").append(RetroCheatPolicy.MAX_CHEATS_PER_GAME).append("-code limit");
        if(addedOff>0)status.append(". Toggle any Off code on before or during play.");
        else if(added>0)status.append(".");
        return status.toString();
    }

    private void addCheat(RetroLibrary.Game game,List<RetroLibrary.Cheat> saved,Runnable parent){
        if(saved.size()>=RetroCheatPolicy.MAX_CHEATS_PER_GAME){message("Cheat limit reached","Each game can store up to "+RetroCheatPolicy.MAX_CHEATS_PER_GAME+" codes.",()->cheats(game,parent));return;}
        EditText descInput=new EditText(host);descInput.setSingleLine(true);descInput.setHint("Label (optional, e.g. Infinite Lives)");
        descInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100)});
        EditText input=new EditText(host);input.setSingleLine(!"PlayStation".equals(game.platform));input.setMinLines(1);input.setMaxLines("PlayStation".equals(game.platform)?3:1);input.setSelectAllOnFocus(true);
        input.setHint("NES".equals(game.platform)?"Game Genie or raw code":"PlayStation".equals(game.platform)?"Hex address/value pairs":"Game Genie, Action Replay, or GameShark");
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|("NES".equals(game.platform)?0:android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(RetroCheatPolicy.MAX_CODE_LENGTH)});
        LinearLayout box=new LinearLayout(host);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(4),dp(18),dp(4));
        box.addView(descInput,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams codeLp=new LinearLayout.LayoutParams(-1,-2);codeLp.topMargin=dp(8);
        box.addView(input,codeLp);
        AlertDialog editor=DetoxDialogStyle.builder(host).setTitle("Add "+game.platform+" cheat").setMessage(RetroCheatPolicy.hint(game.platform)).setView(box)
                .setPositiveButton("Save",(d,w)->{
                    String code=RetroCheatPolicy.normalize(game.platform,input.getText().toString());
                    if(!RetroCheatPolicy.isValid(game.platform,code)){message("Unsupported cheat format",RetroCheatPolicy.hint(game.platform),()->addCheat(game,saved,parent));return;}
                    List<RetroLibrary.Cheat> next=copyCheats(saved);for(RetroLibrary.Cheat item:next)if(item.code.equals(code)){message("Cheat already saved","This game already has that code.",()->cheats(game,parent));return;}
                    next.add(new RetroLibrary.Cheat(code,descInput.getText().toString().trim(),true));
                    job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return "Cheat saved; it will apply the next time this game starts";},()->{game.cheats=next;cheats(game,parent);});
                }).setNegativeButton("Cancel",(d,w)->cheats(game,parent)).create();
        showDialog(editor,()->cheats(game,parent));if(dialog==editor)input.requestFocus();
    }

    private void cheatActions(RetroLibrary.Game game,List<RetroLibrary.Cheat> saved,int index,Runnable parent,int rowPos){
        if(index<0||index>=saved.size())return;
        RetroLibrary.Cheat selected=saved.get(index);List<RetroLibrary.Cheat> next=copyCheats(saved);
        String label=selected.description==null||selected.description.isEmpty()?"":selected.description+"\n\n";
        String[] actions={selected.enabled?"Turn off":"Turn on","Edit code","Rename label","Remove code"};
        showDialog(DetoxDialogStyle.builder(host).setTitle(selected.code)
                .setItems(actions,(d,which)->{
                    if(which==0){
                        next.get(index).enabled=!selected.enabled;
                        job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return "Cheat setting saved";},()->{game.cheats=next;cheats(game,parent,rowPos);});
                    }else if(which==1){
                        EditText codeInput=new EditText(host);
                        codeInput.setSingleLine(!"PlayStation".equals(game.platform));
                        codeInput.setText(selected.code);codeInput.setSelectAllOnFocus(true);
                        codeInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS|("NES".equals(game.platform)?0:android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE));
                        codeInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(RetroCheatPolicy.MAX_CODE_LENGTH)});
                        LinearLayout box=new LinearLayout(host);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(4),dp(18),dp(4));
                        box.addView(codeInput,new LinearLayout.LayoutParams(-1,-2));
                        AlertDialog edit=DetoxDialogStyle.builder(host).setTitle("Edit cheat code").setMessage(RetroCheatPolicy.hint(game.platform)).setView(box)
                                .setPositiveButton("Save",(x,w)->{
                                    String code=RetroCheatPolicy.normalize(game.platform,codeInput.getText().toString());
                                    if(!RetroCheatPolicy.isValid(game.platform,code)){message("Unsupported cheat format",RetroCheatPolicy.hint(game.platform),()->cheatActions(game,saved,index,parent,rowPos));return;}
                                    for(int i=0;i<next.size();i++)if(i!=index&&next.get(i).code.equals(code)){message("Cheat already saved","Another entry already uses this code.",()->cheatActions(game,saved,index,parent,rowPos));return;}
                                    next.get(index).code=code;
                                    job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return "Cheat code updated";},()->{game.cheats=next;cheats(game,parent,rowPos);});
                                }).setNegativeButton("Cancel",(x,w)->cheatActions(game,saved,index,parent,rowPos)).create();
                        showDialog(edit,()->cheatActions(game,saved,index,parent,rowPos));if(dialog==edit)codeInput.requestFocus();
                    }else if(which==2){
                        EditText descInput=new EditText(host);descInput.setSingleLine(true);descInput.setText(selected.description);descInput.setSelectAllOnFocus(true);
                        descInput.setHint("Cheat label");descInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(100)});
                        LinearLayout box=new LinearLayout(host);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(4),dp(18),dp(4));
                        box.addView(descInput,new LinearLayout.LayoutParams(-1,-2));
                        AlertDialog rename=DetoxDialogStyle.builder(host).setTitle("Rename cheat").setMessage(label+selected.code).setView(box)
                                .setPositiveButton("Save",(x,w)->{
                                    next.get(index).description=descInput.getText().toString().trim();
                                    job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return "Cheat label saved";},()->{game.cheats=next;cheats(game,parent,rowPos);});
                                }).setNegativeButton("Cancel",(x,w)->cheatActions(game,saved,index,parent,rowPos)).create();
                        showDialog(rename,()->cheatActions(game,saved,index,parent,rowPos));if(dialog==rename)descInput.requestFocus();
                    }else if(which==3){
                        next.remove(index);
                        job(()->{library.setCheats(game.id,next);invalidateLibraryCache();return "Cheat removed";},()->{game.cheats=next;cheats(game,parent,Math.max(0,rowPos-1));});
                    }
                }).setNegativeButton("Back",(d,w)->cheats(game,parent,rowPos)).create(),()->cheats(game,parent,rowPos));
    }

    private void editGame(RetroLibrary.Game game){
        focusId=game.id;
        showDialog(DetoxDialogStyle.builder(host).setTitle("Edit title & cover")
                .setItems(new String[]{"Rename game","Choose cover image","Use automatically matched cover"},(d,n)->{
                    if(n==0)renameGame(game);
                    else if(n==1)pickCover(game);
                    else job(()->{library.setCover(game.id,null);return "Automatic cover restored";},this::showAfterCoverChange);
                }).setNegativeButton("Back",(d,w)->gameMore(game)).create(),()->gameMore(game));
    }

    private void renameGame(RetroLibrary.Game game){
        EditText input=new EditText(host);
        input.setSingleLine(true);
        input.setHint(RetroGamePolicy.title(game.name));
        input.setText(game.customTitle);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
        input.setSelectAllOnFocus(true);
        LinearLayout box=new LinearLayout(host);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(dp(18),dp(4),dp(18),dp(4));box.addView(input,new LinearLayout.LayoutParams(-1,-2));
        AlertDialog editor=DetoxDialogStyle.builder(host).setTitle("Rename game")
                .setMessage("Leave blank to restore the original display title.")
                .setView(box)
                .setPositiveButton("Save",(d,w)->{
                    String title=input.getText().toString();
                    job(()->{library.rename(game.id,title);invalidateLibraryCache();return "Title saved";},this::show);
                }).setNegativeButton("Cancel",(d,w)->editGame(game)).create();
        showDialog(editor,()->editGame(game));
        if(dialog==editor)input.requestFocus();
    }

    private void pickCover(RetroLibrary.Game game){
        dismiss();
        coverGameId=game.id;
        Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{host.startActivityForResult(picker,COVER_REQUEST);}
        catch(RuntimeException failure){
            coverGameId=null;
            message("Image picker unavailable","This device does not have a compatible image picker.",()->editGame(game));
        }
    }

    private void showAfterCoverChange(){
        invalidateCovers();
        show();
    }
    void pairPhones(){
        PhoneCompanionServer server=PhoneCompanionServer.activeServer();
        if(server==null){
            try{
                server=new PhoneCompanionServer(host,new PhoneCompanionServer.Listener(){
                    @Override public String appsJson(){return "[]";}
                    @Override public boolean onRemoteKey(String key){return false;}
                    @Override public boolean onLaunch(String name){return false;}
                    @Override public boolean onTextReceived(String text){return false;}
                    @Override public void onPaired(){}
                    @Override public void onSessionStopped(){}
                    @Override public void onWallpaperReceived(File file){file.delete();}
                    @Override public void onVideoReceived(File file){file.delete();}
                },true);
                server.start();
                ownedPairingServer=server;
            }catch(IOException|RuntimeException error){
                message("Controller pairing unavailable","Connect the TV to your home network and try again.",this::show);
                return;
            }
        }
        final PhoneCompanionServer session=server;
        final boolean ownsSession=(session==ownedPairingServer);
        String scanUrl=session.pairingUrl()+"&gamepad=1";
        int themeAccent=DetoxThemeEngine.accent(host);
        boolean allowMotion=uiMotionAllowed();
        float density=host.getResources().getDisplayMetrics().density;

        LinearLayout content=new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        content.setPadding(dp(20),dp(14),dp(20),dp(14));

        // Clean custom header row matching Rudra Phone Companion
        LinearLayout headerRow=new LinearLayout(host);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=arcadeText("Phone Controller",18,Color.WHITE);
        MenuTypography.set(heading,true,18f*host.getResources().getDisplayMetrics().scaledDensity);
        heading.setIncludeFontPadding(false);
        heading.setLetterSpacing(-0.015f);
        heading.setSingleLine(true);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams headingLp=new LinearLayout.LayoutParams(0,-2,1f);
        headingLp.rightMargin=dp(10);
        headerRow.addView(heading,headingLp);

        LinearLayout statusPill=new LinearLayout(host);
        statusPill.setOrientation(LinearLayout.HORIZONTAL);
        statusPill.setGravity(Gravity.CENTER_VERTICAL);
        statusPill.setPadding(dp(10),dp(4),dp(11),dp(4));
        android.graphics.drawable.GradientDrawable statusBg=new android.graphics.drawable.GradientDrawable();
        statusBg.setColor(0x2E34D399);
        statusBg.setCornerRadius(dp(999));
        statusBg.setStroke(Math.max(1,dp(1)),0x8034D399);
        statusPill.setBackground(statusBg);
        View statusDot=new View(host);
        android.graphics.drawable.GradientDrawable dotBg=new android.graphics.drawable.GradientDrawable();
        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dotBg.setColor(0xFF34D399);
        statusDot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp=new LinearLayout.LayoutParams(dp(7),dp(7));
        dotLp.rightMargin=dp(6);
        statusPill.addView(statusDot,dotLp);
        TextView statusText=arcadeText("GAMEPAD",11,0xFFD1FAE5);
        statusText.setLetterSpacing(0.08f);
        statusPill.addView(statusText,new LinearLayout.LayoutParams(-2,-2));
        headerRow.addView(statusPill,new LinearLayout.LayoutParams(-2,-2));
        LinearLayout.LayoutParams hdrLp=new LinearLayout.LayoutParams(-1,-2);
        hdrLp.bottomMargin=dp(4);
        DetoxDialogStyle.enableMatrixBackdrop(content);
        content.addView(headerRow,hdrLp);

        TextView subtitle=arcadeText("Same Wi-Fi  ·  Scan QR or enter address & code",13,0xFFB8CBE0);
        subtitle.setGravity(Gravity.LEFT);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams subLp=new LinearLayout.LayoutParams(-1,-2);
        subLp.bottomMargin=dp(12);
        content.addView(subtitle,subLp);

        // Generate the small QR synchronously (<2ms) so it never gets stuck blank behind single-thread worker jobs.
        int side=Math.max(dp(146),Math.min(dp(156),host.getResources().getDisplayMetrics().heightPixels/3));
        Bitmap qrBmp=PhoneCompanionQr.make(scanUrl,side+dp(20));

        LinearLayout qrCard=new LinearLayout(host);
        qrCard.setGravity(Gravity.CENTER);
        qrCard.setPadding(dp(5),dp(5),dp(5),dp(5));
        final NeonBeamCardDrawable qrNeon=new NeonBeamCardDrawable(dp(20),dp(3),allowMotion);
        qrNeon.setBeamColors(themeAccent,0xFF38BDF8);
        qrCard.setBackground(qrNeon);
        qrCard.setElevation(dp(12));
        qrCard.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){qrNeon.setAnimationEnabled(allowMotion,true);}
            @Override public void onViewDetachedFromWindow(View v){qrNeon.stop();}
        });
        LinearLayout qrInner=new LinearLayout(host);
        qrInner.setGravity(Gravity.CENTER);
        qrInner.setPadding(dp(9),dp(9),dp(9),dp(9));
        android.graphics.drawable.GradientDrawable qrBg=new android.graphics.drawable.GradientDrawable();
        qrBg.setColor(Color.WHITE);
        qrBg.setCornerRadius(dp(15));
        qrInner.setBackground(qrBg);
        ImageView qr=new ImageView(host);
        qr.setContentDescription("Phone controller pairing QR code");
        qr.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if(qrBmp!=null){
            qr.setImageBitmap(qrBmp);
            qrInner.addView(qr,new LinearLayout.LayoutParams(side,side));
        }else{
            TextView fallback=arcadeText("Use address & code below",13,0xFF0F172A);
            fallback.setGravity(Gravity.CENTER);
            qrInner.addView(fallback,new LinearLayout.LayoutParams(side,dp(64)));
        }
        qrCard.addView(qrInner,new LinearLayout.LayoutParams(-2,-2));
        LinearLayout.LayoutParams qrLp=new LinearLayout.LayoutParams(-2,-2);
        qrLp.bottomMargin=dp(12);
        content.addView(qrCard,qrLp);

        // Clean boxless info section so the Matrix rain flows seamlessly behind URL pill & keycaps
        LinearLayout infoCard=new LinearLayout(host);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setGravity(Gravity.CENTER_HORIZONTAL);
        infoCard.setPadding(dp(4),dp(6),dp(4),dp(8));

        TextView address=arcadeText(session.url()+"/?gamepad=1",13,0xFFA5F3FC);
        address.setSingleLine(true);
        address.setEllipsize(android.text.TextUtils.TruncateAt.END);
        address.setTextIsSelectable(true);
        address.setGravity(Gravity.CENTER);
        address.setPadding(dp(14),dp(6),dp(14),dp(6));
        android.graphics.drawable.GradientDrawable addrBg=new android.graphics.drawable.GradientDrawable();
        addrBg.setColor(0xA6071422);
        addrBg.setCornerRadius(dp(999));
        addrBg.setStroke(Math.max(1,dp(1)),(themeAccent&0x00FFFFFF)|0x99000000);
        address.setBackground(addrBg);
        LinearLayout.LayoutParams addrLp=new LinearLayout.LayoutParams(-2,-2);
        addrLp.bottomMargin=dp(12);
        infoCard.addView(address,addrLp);

        TextView pinLabel=arcadeText("Pairing code",12,0xFF9FB6CC);
        pinLabel.setLetterSpacing(0.18f);
        pinLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams pinLblLp=new LinearLayout.LayoutParams(-2,-2);
        pinLblLp.bottomMargin=dp(8);
        infoCard.addView(pinLabel,pinLblLp);

        LinearLayout digitRow=new LinearLayout(host);
        digitRow.setOrientation(LinearLayout.HORIZONTAL);
        digitRow.setGravity(Gravity.CENTER);
        String pinText=session.pin()==null?"":session.pin().trim();
        for(int i=0;i<pinText.length();i++){
            TextView tile=arcadeText(String.valueOf(pinText.charAt(i)),21,Color.WHITE);
            MenuTypography.set(tile,true,21f*host.getResources().getDisplayMetrics().scaledDensity);
            tile.setGravity(Gravity.CENTER);
            tile.setFontFeatureSettings("tnum, zero");
            android.graphics.drawable.GradientDrawable tileBg=new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x4222344A,0x3A0E1724});
            tileBg.setCornerRadius(dp(10));
            tileBg.setStroke(Math.max(1,dp(1)),0x4DFFFFFF);
            tile.setBackground(tileBg);
            LinearLayout.LayoutParams tileLp=new LinearLayout.LayoutParams(dp(38),dp(42));
            if(i>0)tileLp.leftMargin=dp(i==3&&pinText.length()==6?12:6);
            digitRow.addView(tile,tileLp);
        }
        infoCard.addView(digitRow,new LinearLayout.LayoutParams(-2,-2));

        LinearLayout.LayoutParams infoLp=new LinearLayout.LayoutParams(-1,-2);
        infoLp.bottomMargin=dp(12);
        content.addView(infoCard,infoLp);

        // Guaranteed side-by-side glass pill buttons
        LinearLayout actionRow=new LinearLayout(host);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setGravity(Gravity.CENTER_VERTICAL);
        actionRow.setClipChildren(false);
        actionRow.setClipToPadding(false);

        ScrollView pairScroll=new ScrollView(host);
        pairScroll.setFillViewport(false);
        pairScroll.setVerticalScrollBarEnabled(false);
        pairScroll.setClipChildren(false);
        pairScroll.setClipToPadding(false);
        pairScroll.addView(content,new FrameLayout.LayoutParams(-1,-2));
        final AlertDialog pairDialog=DetoxDialogStyle.builder(host).setView(pairScroll).create();
        final Bitmap[] qrBmpRef={qrBmp};

        TextView backBtn=new TextView(host);
        backBtn.setId(View.generateViewId());
        backBtn.setText(ownsSession?"Back to Retro":"Back to Retro Station");
        DetoxDialogStyle.styleGlassButton(backBtn,DetoxDialogStyle.BUTTON_PRIMARY,density,themeAccent,allowMotion);
        backBtn.setOnClickListener(v->returnFromPairing());

        LinearLayout.LayoutParams backLp=new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f);
        actionRow.addView(backBtn,backLp);

        if(ownsSession){
            backLp.rightMargin=dp(10);
            TextView stopBtn=new TextView(host);
            stopBtn.setId(View.generateViewId());
            stopBtn.setText("Stop Pairing");
            DetoxDialogStyle.styleGlassButton(stopBtn,DetoxDialogStyle.BUTTON_DANGER,density,themeAccent,allowMotion);
            stopBtn.setOnClickListener(v->{
                ownedPairingServer=null;
                if(!runWorker(session::stop)){Thread stopper=new Thread(session::stop,"Detox-RetroPairingStop");stopper.setDaemon(true);stopper.start();}
                returnFromPairing();
            });
            backBtn.setNextFocusRightId(stopBtn.getId());
            stopBtn.setNextFocusLeftId(backBtn.getId());
            actionRow.addView(stopBtn,new LinearLayout.LayoutParams(0,ViewGroup.LayoutParams.WRAP_CONTENT,1f));
        }
        content.addView(actionRow,new LinearLayout.LayoutParams(-1,-2));

        showDialog(pairDialog,this::returnFromPairing);
        pairDialog.setOnDismissListener(d->{
            qrNeon.stop();
            DetoxDialogStyle.stopAnimatedBackground(pairDialog);
            CompanionInput.clearDialog(pairDialog);
            if(dialog==pairDialog){dialog=null;if(!launchPending)notifyRetroOverlay(false);}
            if(libraryDialog==pairDialog)libraryDialog=null;
            qr.setImageDrawable(null);
            if(qrBmpRef[0]!=null&&!qrBmpRef[0].isRecycled()){qrBmpRef[0].recycle();qrBmpRef[0]=null;}
        });
        if(pairDialog.getWindow()!=null){
            int sw=host.getResources().getDisplayMetrics().widthPixels;
            pairDialog.getWindow().setLayout(Math.min(dp(460),sw-dp(64)),ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        backBtn.post(backBtn::requestFocus);
    }

    private void returnFromPairing(){
        focusControllerOnReturn=true;
        show();
    }

    private void openRetroAchievementsDialog(){
        if(RetroAchievementsClient.isLoggedIn(host)){
            String user=RetroAchievementsClient.username(host);
            boolean enabled=RetroAchievementsClient.isEnabled(host);
            showDialog(DetoxDialogStyle.builder(host)
                    .setTitle("RetroAchievements · "+user)
                    .setMessage("Connected as "+user+".\nStatus: "+(enabled?"Enabled":"Paused")+"\n\nAchievements are matched by ROM MD5 when you launch a game.")
                    .setPositiveButton(enabled?"Pause":"Enable",(d,w)->{
                        RetroAchievementsClient.setEnabled(host,!enabled);
                        openSettingsTab(3,null);
                    })
                    .setNeutralButton("Sign out",(d,w)->{
                        RetroAchievementsClient.logout(host);
                        Toast.makeText(host,"Signed out of RetroAchievements",Toast.LENGTH_SHORT).show();
                        openSettingsTab(3,null);
                    })
                    .setNegativeButton("Back",(d,w)->openSettingsTab(3,null))
                    .create(),()->openSettingsTab(3,null));
            return;
        }
        LinearLayout form=new LinearLayout(host);form.setOrientation(LinearLayout.VERTICAL);form.setPadding(dp(20),dp(10),dp(20),dp(6));
        EditText userInput=new EditText(host);userInput.setHint("RetroAchievements Username");userInput.setSingleLine(true);userInput.setTextColor(0xFFF5FAFF);userInput.setHintTextColor(0x88CFE3F5);
        EditText passInput=new EditText(host);passInput.setHint("Password (used once to fetch token)");passInput.setSingleLine(true);passInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);passInput.setTextColor(0xFFF5FAFF);passInput.setHintTextColor(0x88CFE3F5);
        form.addView(userInput,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout.LayoutParams pLp=new LinearLayout.LayoutParams(-1,-2);pLp.topMargin=dp(10);
        form.addView(passInput,pLp);
        showDialog(DetoxDialogStyle.builder(host)
                .setTitle("Sign in to RetroAchievements")
                .setView(form)
                .setPositiveButton("Sign in",(d,w)->{
                    String u=userInput.getText().toString().trim();
                    String p=passInput.getText().toString();
                    job(()->"Connected as "+RetroAchievementsClient.login(host,u,p),()->openSettingsTab(3,null));
                })
                .setNegativeButton("Cancel",(d,w)->openSettingsTab(3,null))
                .create(),()->openSettingsTab(3,null));
    }
    private void troubleshooting(){message("Retro help","Supported formats: NES (.nes), SNES (.sfc/.smc), GBA (.gba), GB/GBC (.gb/.gbc), Sega Genesis/CD/SMS/GG/SG-1000 (.md/.gen/.chd/.cue/.sms/.gg/.sg), Arcade CPS1/CPS2/CPS3/Neo Geo (.zip — neogeo.zip BIOS for Neo Geo), and PlayStation (.chd/.cue/.bin/.m3u). You can add local folders or send ROMs directly from Phone Companion.\n\nPhysical controllers claim a free player slot on first input; hold Select + Start to open the pause menu. The phone Gamepad tab uses the existing Companion pairing; a second phone gets gamepad-only access.\n\nBack opens the pause menu (with CRT/LCD Display Filters, Console Bezels, Button Remapping, Multi-Disc Swapper, RetroAchievements, Auto-resume, and save slots with thumbnails). Local PNG/JPG/JPEG/WebP images are matched by ROM name, or use Box art / Add cover.",()->openSettingsTab(4,null));}

    private final class GameShelfAdapter extends BaseAdapter {
        private final List<RetroLibrary.Game> games;
        private final boolean compact;
        private final boolean mobile;
        private final boolean shortPhone;
        GameShelfAdapter(List<RetroLibrary.Game> games,boolean compact,boolean mobile,boolean shortPhone){this.games=games;this.compact=compact;this.mobile=mobile;this.shortPhone=shortPhone;}
        @Override public int getCount(){return games.size();}
        @Override public Object getItem(int index){return games.get(index);}
        @Override public long getItemId(int index){return index;}

        @Override public View getView(int index,View recycled,ViewGroup parent) {
            LinearLayout card;
            if(recycled instanceof LinearLayout)card=(LinearLayout)recycled;
            else{
                card=new LinearLayout(host);card.setOrientation(LinearLayout.VERTICAL);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                if(mobile){
                    card.setPadding(dp(2),dp(4),dp(2),dp(2));
                    card.setBackgroundColor(Color.TRANSPARENT);
                    boolean isGridItem=parent instanceof android.widget.AbsListView;
                    boolean isPortraitWin=host.getResources().getDisplayMetrics().heightPixels>host.getResources().getDisplayMetrics().widthPixels;
                    int aW=dp(shortPhone?98:116);
                    int aH=dp(shortPhone?131:155);
                    if(isGridItem&&isPortraitWin){
                        int cols=3;
                        int maxCell=Math.max(dp(80),(host.getResources().getDisplayMetrics().widthPixels-dp(28)-dp(10)*(cols-1))/cols-dp(6));
                        aW=Math.min(dp(116),maxCell);
                        aH=Math.round(aW*1.33f);
                    }
                    int cW=dp(shortPhone?110:128);
                    int cH=isGridItem&&isPortraitWin?(aH+dp(32)):dp(shortPhone?158:188);
                    card.setLayoutParams(isGridItem
                            ?new android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,cH)
                            :new ViewGroup.LayoutParams(cW,cH));
                    FrameLayout artFrame=new FrameLayout(host);
                    android.graphics.drawable.GradientDrawable baseRim=new android.graphics.drawable.GradientDrawable();
                    baseRim.setColor(0xFF17171B);
                    baseRim.setCornerRadius(dp(10));
                    baseRim.setStroke(Math.max(1,dp(1)),0x1CFFFFFF);
                    artFrame.setBackground(baseRim);
                    artFrame.setPadding(dp(2),dp(2),dp(2),dp(2));
                    ImageView cover=new ImageView(host);cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    artFrame.addView(cover,new FrameLayout.LayoutParams(-1,-1));
                    TextView platform=arcadeText("",10,0xFFF0F2F6);
                    platform.setIncludeFontPadding(false);platform.setSingleLine(true);platform.setGravity(Gravity.CENTER);
                    platform.setPadding(dp(6),0,dp(6),0);
                    android.graphics.drawable.GradientDrawable platBg=new android.graphics.drawable.GradientDrawable();
                    platBg.setColor(0xBC090A0E);platBg.setCornerRadius(dp(6));
                    platBg.setStroke(Math.max(1,dp(1)),0x2CFFFFFF);
                    platform.setBackground(platBg);
                    FrameLayout.LayoutParams platformLp=new FrameLayout.LayoutParams(-2,dp(18),Gravity.TOP|Gravity.LEFT);
                    platformLp.setMargins(dp(6),dp(6),0,0);artFrame.addView(platform,platformLp);
                    TextView star=arcadeText("★",9,0xFFFFDFA8);
                    star.setIncludeFontPadding(false);star.setSingleLine(true);star.setGravity(Gravity.CENTER);
                    star.setPadding(dp(5),0,dp(5),0);
                    android.graphics.drawable.GradientDrawable starBg=new android.graphics.drawable.GradientDrawable();
                    starBg.setColor(0xC209090B);starBg.setCornerRadius(dp(6));
                    star.setBackground(starBg);
                    star.setVisibility(View.GONE);
                    FrameLayout.LayoutParams starLp=new FrameLayout.LayoutParams(-2,dp(16),Gravity.TOP|Gravity.RIGHT);
                    starLp.setMargins(0,dp(6),dp(6),0);artFrame.addView(star,starLp);
                    LinearLayout.LayoutParams coverLpOuter=new LinearLayout.LayoutParams(aW,aH);
                    coverLpOuter.gravity=Gravity.CENTER_HORIZONTAL;card.addView(artFrame,coverLpOuter);
                    TextView title=arcadeText("",12,0xFFF5F5F7);
                    title.setTypeface(CartridgeCover.TITLE_TYPEFACE);
                    title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    title.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams titleLp=new LinearLayout.LayoutParams(-1,dp(20));
                    titleLp.topMargin=dp(6);card.addView(title,titleLp);
                }else{
                    card.setPadding(dp(4),dp(3),dp(4),dp(3));
                    card.setBackground(retroListSelectionBackground());
                    card.setLayoutParams(parent instanceof android.widget.AbsListView
                            ?new android.widget.AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(compact?128:146))
                            :new ViewGroup.LayoutParams(dp(compact?104:124),dp(compact?128:146)));
                    FrameLayout artFrame=new FrameLayout(host);
                    ImageView cover=new ImageView(host);cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    cover.setBackground(surface(0xFF202E44,0xFF111C2C,0x806BAFC6,8));
                    FrameLayout.LayoutParams coverLp=new FrameLayout.LayoutParams(-1,-1);artFrame.addView(cover,coverLp);
                    TextView platform=arcadeText("",compact?8:9,0xFFF5FAFF);
                    platform.setIncludeFontPadding(false);platform.setSingleLine(true);platform.setGravity(Gravity.CENTER);
                    platform.setPadding(dp(5),0,dp(5),0);platform.setBackground(surface(0xE51B3044,0xE51A2740,0xB36BE7FF,7));
                    FrameLayout.LayoutParams platformLp=new FrameLayout.LayoutParams(-2,dp(compact?15:17),Gravity.TOP|Gravity.LEFT);
                    platformLp.setMargins(dp(4),dp(4),0,0);artFrame.addView(platform,platformLp);
                    TextView star=arcadeText("★",compact?8:9,0xFFFFDFA8);
                    star.setIncludeFontPadding(false);star.setSingleLine(true);star.setGravity(Gravity.CENTER);
                    star.setPadding(dp(4),0,dp(4),0);star.setBackground(surface(0xE54D320E,0xE5301F09,0xCCFFD08A,7));
                    star.setVisibility(View.GONE);
                    FrameLayout.LayoutParams starLp=new FrameLayout.LayoutParams(-2,dp(compact?15:17),Gravity.TOP|Gravity.RIGHT);
                    starLp.setMargins(0,dp(4),dp(4),0);artFrame.addView(star,starLp);
                    View glossRim=new View(host);
                    glossRim.setBackground(surface(0x1EFFFFFF,0x00000000,0x22FFFFFF,8));
                    artFrame.addView(glossRim,new FrameLayout.LayoutParams(-1,dp(compact?20:24),Gravity.TOP));
                    LinearLayout.LayoutParams coverLpOuter=new LinearLayout.LayoutParams(dp(compact?80:98),dp(compact?102:120));
                    coverLpOuter.gravity=Gravity.CENTER_HORIZONTAL;card.addView(artFrame,coverLpOuter);
                    TextView title=arcadeText("",compact?10:11,0xFFF5FAFF);
                    title.setTypeface(CartridgeCover.TITLE_TYPEFACE);
                    title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    title.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams titleLp=new LinearLayout.LayoutParams(-1,dp(compact?17:19));
                    titleLp.topMargin=dp(2);card.addView(title,titleLp);
                }
                card.setFocusable(false);card.setFocusableInTouchMode(false);
            }
            RetroLibrary.Game game=games.get(index);
            card.setTag(game.id);
            View artFrame=card.getChildAt(0);
            if(artFrame instanceof FrameLayout){
                FrameLayout af=(FrameLayout)artFrame;
                String platKey=game.platform==null?"NES":game.platform;
                if(!platKey.equals(af.getTag())){
                    af.setTag(platKey);
                    if(mobile){
                        if(af.getChildCount()>1&&af.getChildAt(1) instanceof TextView){
                            ((TextView)af.getChildAt(1)).setText(platformBadge(game.platform));
                        }
                    }else{
                        int[] pal=consolePalette(game.platform);
                        int pTop=pal[0],pBot=pal[1],pBorder=pal[2];
                        if(af.getChildCount()>0&&af.getChildAt(0) instanceof ImageView)
                            af.getChildAt(0).setBackground(surface(pTop,pBot,pBorder,8));
                        if(af.getChildCount()>1&&af.getChildAt(1) instanceof TextView){
                            TextView plat=(TextView)af.getChildAt(1);
                            plat.setText(platformBadge(game.platform));
                            plat.setBackground(surface(pTop|0xE5000000,pBot|0xE5000000,pBorder|0xB3000000,7));
                        }
                    }
                }
                if(af.getChildCount()>2)af.getChildAt(2).setVisibility(game.favorite?View.VISIBLE:View.GONE);
            }
            boolean selected=selectedGame!=null&&game.id.equals(selectedGame.id);
            updateGameSpotlight(card,selected);
            TextView cardTitle=(TextView)card.getChildAt(1);
            String titleText=cleanDisplayTitle(game.title());
            if(!titleText.contentEquals(cardTitle.getText()))cardTitle.setText(titleText);
            cardTitle.setTextColor(selected?(mobile?0xFFF5F5F7:0xFFFFFFFF):(mobile?0xFF8E8E98:0xFFAFC9DB));
            String desc=titleText+" · "+game.platform+(game.favorite?" · Favorite":"");
            if(!desc.equals(card.getContentDescription()))card.setContentDescription(desc);
            bindCover(shelfCover(card),game);
            return card;
        }
    }

    private static String platformBadge(String platform){
        if("PlayStation".equals(platform))return "PS1";
        if("PS2".equals(platform))return "PS2";
        if("PSP".equals(platform))return "PSP";
        if("N64".equals(platform))return "N64";
        if("NDS".equals(platform))return "NDS";
        if("Dreamcast".equals(platform))return "DC";
        if("Saturn".equals(platform))return "SAT";
        if("GameCube".equals(platform))return "NGC";
        if("Wii".equals(platform))return "WII";
        if("Master System".equals(platform))return "SMS";
        if("Game Gear".equals(platform))return "GG";
        if("SG-1000".equals(platform))return "SG1K";
        if("Sega CD".equals(platform))return "MCD";
        if("Genesis".equals(platform))return "GEN";
        if("CPS3".equals(platform))return "CPS3";
        if("Neo Geo".equals(platform))return "NEO";
        if("Arcade".equals(platform))return "ARC";
        return platform==null||platform.isEmpty()?"NES":platform;
    }

    /** Shared {top, bottom, border, badgeBg, accentText} visual palette per retro console family. */
    private static int[] consolePalette(String platform){
        if("PlayStation".equals(platform)||"PS2".equals(platform)||"PSP".equals(platform))return new int[]{0xFF2E3F7D,0xFF1A163D,0xAA9DEBFF,0xAA11152D,0xFFBCEEFF};
        if("N64".equals(platform)||"NDS".equals(platform))return new int[]{0xFF1F4238,0xFF10211C,0xCC4ADE80,0xAA0C1A16,0xFFD0FFE2};
        if("Dreamcast".equals(platform)||"Saturn".equals(platform))return new int[]{0xFF4F2B16,0xFF26140A,0xCCFB923C,0xAA1E1008,0xFFFFE2C4};
        if("GameCube".equals(platform)||"Wii".equals(platform))return new int[]{0xFF362863,0xFF1A1333,0xCCA78BFA,0xAA140E26,0xFFE4DAFF};
        if("SNES".equals(platform))return new int[]{0xFF423175,0xFF21173D,0xCCC5A3FF,0xAA1B1433,0xFFE8D8FF};
        if("GBA".equals(platform)||"GB".equals(platform)||"GBC".equals(platform))return new int[]{0xFF284830,0xFF132419,0xCC9FE060,0xAA111F15,0xFFDDFFB8};
        if("Genesis".equals(platform)||"Master System".equals(platform)||"Game Gear".equals(platform)||"Sega CD".equals(platform)||"SG-1000".equals(platform))return new int[]{0xFF19354F,0xFF0E1B2B,0xCC5CE1FF,0xAA0B1622,0xFFC2F3FF};
        if("CPS1".equals(platform))return new int[]{0xFF5A2B15,0xFF281209,0xCCFFB347,0xAA210F07,0xFFFFE2B0};
        if("CPS2".equals(platform))return new int[]{0xFF1A3A5C,0xFF0D1D33,0xCC4FD6E7,0xAA091524,0xFFC4F5FF};
        if("CPS3".equals(platform))return new int[]{0xFF5C1A2F,0xFF290B15,0xCCF43F5E,0xAA210912,0xFFFFCDD8};
        if("Neo Geo".equals(platform))return new int[]{0xFF4D3B0F,0xFF241B07,0xCCFACC15,0xAA1C1505,0xFFFFF0B8};
        if("Arcade".equals(platform))return new int[]{0xFF5A2815,0xFF281208,0xCCFB923C,0xAA200E06,0xFFFFDEC2};
        return new int[]{0xFF8C3640,0xFF3E1931,0xCCFFB87A,0xAA29131F,0xFFFFDFA8};
    }

    private ImageView shelfCover(View card){
        if(!(card instanceof LinearLayout)||((LinearLayout)card).getChildCount()==0)return null;
        View artFrame=((LinearLayout)card).getChildAt(0);
        if(artFrame instanceof ImageView)return (ImageView)artFrame;
        if(artFrame instanceof FrameLayout&&((FrameLayout)artFrame).getChildCount()>0
                &&((FrameLayout)artFrame).getChildAt(0) instanceof ImageView)
            return (ImageView)((FrameLayout)artFrame).getChildAt(0);
        return null;
    }

    private void bindCover(ImageView cover,RetroLibrary.Game game){
        if(cover==null||game==null)return;
        cover.setTag(game.id);
        Bitmap cached=art.get(game.id);
        if(cached!=null){
            setRoundedCover(cover,cached,dp(8));
            if(cover==selectedCover){
                updateAmbientBackdrop(cached);
                if(selectedCoverFoil!=null)selectedCoverFoil.trigger();
            }
            Integer accent=artAccents.get(game.id);if(accent!=null)applySelectedArtworkTone(game,accent);
            return;
        }
        if(cover==selectedCover)updateAmbientBackdrop(null);
        if(selectedCoverFoil!=null&&cover==selectedCover)selectedCoverFoil.trigger();
        cover.setImageDrawable(new CartridgeCover(game.platform,game.title()));
        applySelectedArtworkTone(game,fallbackArtworkAccent(game.platform));
        if(missingCovers.contains(game.id))return;
        if(!RetroLibrary.hasCover(host,game)){missingCovers.add(game.id);return;}
        if(!artPending.add(game.id))return;
        final int revision=artRevision;
        final CoverTask coverTask=new CoverTask(game.id,()->{
            Bitmap loaded=null;try{loaded=RetroLibrary.loadCover(host,game);}catch(RuntimeException revokedOrUnavailable){/* Keep the placeholder and allow a later refresh to retry. */}
            final Bitmap result=loaded;
            final int accent=coverAccent(result,fallbackArtworkAccent(game.platform));
            ui.post(()->{
                if(revision!=artRevision||closed){
                    if(result!=null&&!result.isRecycled())result.recycle();
                    return;
                }
                artPending.remove(game.id);
                boolean isSelected=selectedGame!=null&&game.id.equals(selectedGame.id);
                if(result==null){missingCovers.add(game.id);if(isSelected)applySelectedArtworkTone(game,accent);return;}
                art.put(game.id,result);
                artAccents.put(game.id,accent);
                if(isSelected)applySelectedArtworkTone(game,accent);
                setCoverIfCurrent(selectedCover,game.id,result);
                if(gameList!=null)for(int i=0;i<gameList.getChildCount();i++){
                    View child=gameList.getChildAt(i);
                    if(child instanceof LinearLayout&&((LinearLayout)child).getChildCount()>0)
                        setCoverIfCurrent(shelfCover(child),game.id,result);
                }
                if(activeGridView!=null)for(int i=0;i<activeGridView.getChildCount();i++){
                    View child=activeGridView.getChildAt(i);
                    if(child instanceof LinearLayout&&((LinearLayout)child).getChildCount()>0)
                        setCoverIfCurrent(shelfCover(child),game.id,result);
                }
            });
        });
        try{artworkWorker.execute(coverTask);}catch(RejectedExecutionException saturated){
            Runnable dropped=artworkWorker.getQueue().poll();
            if(dropped instanceof CoverTask)artPending.remove(((CoverTask)dropped).id);
            try{artworkWorker.execute(coverTask);}catch(RejectedExecutionException ignored){artPending.remove(game.id);}
        }
    }
    private void invalidateCovers(){
        artRevision++;
        art.evictAll();
        artAccents.evictAll();
        artPending.clear();
        missingCovers.clear();
    }

    static Bitmap decodeCover(Context context,String source){
        Uri uri=Uri.parse(source);
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;
        try {
            try(InputStream in=context.getContentResolver().openInputStream(uri)){BitmapFactory.decodeStream(in,null,options);}
            if(options.outWidth<=0||options.outHeight<=0||(long)options.outWidth*options.outHeight>40000000)return null;
            options.inJustDecodeBounds=false;
            int sample=1;
            // Box art is portrait; a 320x224 ceiling downsampled it to tiny thumbnails before CENTER_CROP.
            while(options.outWidth/sample>360||options.outHeight/sample>540)sample*=2;
            options.inSampleSize=sample;
            try(InputStream in=context.getContentResolver().openInputStream(uri)){return BitmapFactory.decodeStream(in,null,options);}
        }catch(Exception ignored){return null;}
    }

    private void setCoverIfCurrent(ImageView view,String id,Bitmap bitmap){
        if(view!=null&&id.equals(view.getTag())){
            setRoundedCover(view,bitmap,dp(8));
            if(view==selectedCover)updateAmbientBackdrop(bitmap);
        }
    }

    private void setRoundedCover(ImageView view,Bitmap bitmap,float cornerPx){
        if(view==null||bitmap==null||bitmap.isRecycled())return;
        android.graphics.drawable.Drawable current=view.getDrawable();
        if(current instanceof RoundedCoverDrawable){
            ((RoundedCoverDrawable)current).setBitmap(bitmap);
        }else{
            view.setImageDrawable(new RoundedCoverDrawable(bitmap,cornerPx,255,false));
        }
    }

    private interface DropdownPick { void onPick(int index); }

    private void showRetroDropdown(View anchor,List<String> labels,int selectedIdx,DropdownPick onSelect){
        int t=retroTheme();
        int accent=THEME_ACCENTS[t];
        final float ddDensity=host.getResources().getDisplayMetrics().density;
        final boolean touchMobile=isTouchMobile();
        final boolean isSortMenu=!labels.isEmpty()&&labels.get(0)!=null&&labels.get(0).startsWith("Sort:");
        final boolean daylight=isDaylightBackdrop();
        if(touchMobile){
            showMobileFilterSheet(anchor,labels,selectedIdx,isSortMenu,accent,daylight,ddDensity,onSelect);
            return;
        }
        android.widget.PopupWindow popup=new android.widget.PopupWindow(host);
        LinearLayout panel=new LinearLayout(host);panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(8),dp(8),dp(8),dp(8));
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                daylight?new int[]{0xFF1A2D44,0xFF111E30}:new int[]{0xFF131926,0xFF0B0F17});
        bg.setCornerRadius(dp(16));
        bg.setStroke(Math.max(1,dp(1)),0x34FFFFFF);
        panel.setBackground(bg);

        TextView head=arcadeText(isSortMenu?"Sort order":"Select console",11,(accent&0x00FFFFFF)|0xE6000000);
        head.setLetterSpacing(0.02f);
        head.setPadding(dp(10),dp(4),dp(10),dp(6));
        panel.addView(head,new LinearLayout.LayoutParams(-1,-2));

        android.widget.ScrollView scroller=new android.widget.ScrollView(host);
        scroller.setVerticalScrollBarEnabled(false);
        LinearLayout list=new LinearLayout(host);list.setOrientation(LinearLayout.VERTICAL);
        List<LinearLayout> rows=new ArrayList<>(labels.size());
        final int[] safeInsets=safeDisplayInsets();
        final int rowMinH=dp(42);
        for(int i=0;i<labels.size();i++){
            final int idx=i;
            boolean picked=i==selectedIdx;
            String full=labels.get(i)==null?"":labels.get(i).trim();
            int dot=full.lastIndexOf(" · ");
            String title=dot>0?full.substring(0,dot).trim():full;
            if(isSortMenu&&title.startsWith("Sort:"))title=title.substring(5).trim();
            String count=dot>0?full.substring(dot+3).trim():"";

            ConsoleGlyphDrawable glyph=new ConsoleGlyphDrawable(full,ddDensity,true);

            LinearLayout row=new LinearLayout(host);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10),dp(6),dp(10),dp(6));
            row.setMinimumHeight(rowMinH);
            row.setFocusable(true);
            row.setSelected(picked);

            android.graphics.drawable.GradientDrawable focusedBg=new android.graphics.drawable.GradientDrawable();
            focusedBg.setColor(0x2AFFFFFF);
            focusedBg.setCornerRadius(dp(10));
            focusedBg.setStroke(Math.max(1,dp(1)),0x88FFFFFF);
            android.graphics.drawable.GradientDrawable pickedBg=new android.graphics.drawable.GradientDrawable();
            pickedBg.setColor((accent&0x00FFFFFF)|0x26000000);
            pickedBg.setCornerRadius(dp(10));
            pickedBg.setStroke(Math.max(1,dp(1)),(accent&0x00FFFFFF)|0x66000000);
            android.graphics.drawable.GradientDrawable idleBg=new android.graphics.drawable.GradientDrawable();
            idleBg.setColor(Color.TRANSPARENT);
            idleBg.setCornerRadius(dp(10));
            android.graphics.drawable.StateListDrawable rowStates=new android.graphics.drawable.StateListDrawable();
            rowStates.addState(new int[]{android.R.attr.state_focused},focusedBg);
            rowStates.addState(new int[]{android.R.attr.state_selected},pickedBg);
            rowStates.addState(new int[0],idleBg);
            row.setBackground(rowStates);

            ImageView icon=new ImageView(host);
            icon.setImageDrawable(glyph);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(dp(28),dp(28));
            iconLp.rightMargin=dp(10);
            row.addView(icon,iconLp);

            TextView titleTv=arcadeText(title,12,picked?Color.WHITE:0xFFDCE6F2);
            titleTv.setSingleLine(true);
            titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            titleTv.setIncludeFontPadding(false);
            LinearLayout.LayoutParams titleLp=new LinearLayout.LayoutParams(0,-2,1f);
            titleLp.rightMargin=dp(8);
            row.addView(titleTv,titleLp);

            if(!count.isEmpty()){
                TextView countTv=arcadeText(count,11,picked?0xF0FFFFFF:0x99C8D6E5);
                countTv.setFontFeatureSettings("tnum");
                countTv.setGravity(Gravity.END|Gravity.CENTER_VERTICAL);
                countTv.setIncludeFontPadding(false);
                LinearLayout.LayoutParams countLp=new LinearLayout.LayoutParams(dp(34),-2);
                countLp.rightMargin=dp(6);
                row.addView(countTv,countLp);
            }

            View mark;
            if(picked){
                TextView tick=arcadeText("✓",12,accent);
                tick.setGravity(Gravity.CENTER);
                tick.setIncludeFontPadding(false);
                mark=tick;
            }else{
                mark=new View(host);
            }
            row.addView(mark,new LinearLayout.LayoutParams(dp(14),dp(14)));

            DetoxPointerFocus.install(row);
            row.setOnClickListener(v->{popup.dismiss();onSelect.onPick(idx);});
            row.setOnKeyListener((v,key,event)->{
                if(key==KeyEvent.KEYCODE_BUTTON_B){
                    if(event.getAction()==KeyEvent.ACTION_UP&&event.getRepeatCount()==0){popup.dismiss();anchor.requestFocus();}
                    return true;
                }
                return false;
            });
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(264),-2);
            if(i>0)lp.topMargin=dp(3);
            list.addView(row,lp);rows.add(row);
            boolean addDivider=(i==0&&title.toLowerCase(java.util.Locale.ROOT).startsWith("all"))
                    ||(i+1<labels.size()&&labels.get(i+1)!=null&&labels.get(i+1).contains("Favorites"));
            if(addDivider){
                View sep=new View(host);
                sep.setBackgroundColor(0x1EFFFFFF);
                LinearLayout.LayoutParams sepLp=new LinearLayout.LayoutParams(dp(240),Math.max(1,dp(1)));
                sepLp.gravity=Gravity.CENTER_HORIZONTAL;
                sepLp.topMargin=dp(4);sepLp.bottomMargin=dp(2);
                list.addView(sep,sepLp);
            }
        }
        scroller.addView(list);
        int[] aPos=new int[2],rPos=new int[2];
        anchor.getLocationOnScreen(aPos);
        View frameRoot=(dialog!=null&&dialog.getWindow()!=null)?dialog.getWindow().getDecorView():anchor.getRootView();
        frameRoot.getLocationOnScreen(rPos);
        int frameBottom=frameRoot.getHeight()>0?(rPos[1]+frameRoot.getHeight()):(host.getResources().getDisplayMetrics().heightPixels-safeInsets[3]);
        int roomBelow=frameBottom-(aPos[1]+anchor.getHeight()+dp(5))-dp(28);
        int maxH=Math.max(dp(84),Math.min(dp(300),roomBelow));
        int estH=labels.size()*dp(45)+dp(22);
        panel.addView(scroller,new LinearLayout.LayoutParams(dp(264),estH>maxH?maxH:-2));
        if(activeDropdown!=null){PopupWindow old=activeDropdown;activeDropdown=null;if(old.isShowing())old.dismiss();}
        activeDropdown=popup;
        popup.setOnDismissListener(()->{if(activeDropdown==popup)activeDropdown=null;});
        popup.setContentView(panel);
        popup.setFocusable(true);popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(18));
        popup.showAsDropDown(anchor,0,dp(5));
        if(uiMotionAllowed()){
            panel.setPivotX(0f);
            panel.setPivotY(0f);
            panel.setAlpha(0f);
            panel.setScaleX(0.95f);
            panel.setScaleY(0.95f);
            panel.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(140L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.23f,1f,0.32f,1f))
                    .start();
        }
        if(selectedIdx>=0&&selectedIdx<rows.size())rows.get(selectedIdx).post(()->rows.get(selectedIdx).requestFocus());
    }

    /** Compact bottom-sheet picker for touch phones: 3-column hardware console grid (under half screen) or sort list. */
    private void showMobileFilterSheet(View anchor,List<String> labels,int selectedIdx,boolean isSortMenu,int accent,boolean daylight,float ddDensity,DropdownPick onSelect){
        android.widget.PopupWindow popup=new android.widget.PopupWindow(host);
        popup.setWidth(ViewGroup.LayoutParams.MATCH_PARENT);
        popup.setHeight(ViewGroup.LayoutParams.MATCH_PARENT);
        popup.setFocusable(true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setClippingEnabled(false);

        FrameLayout overlay=new FrameLayout(host);
        View scrim=new View(host);
        scrim.setBackgroundColor(0xA004060A);
        scrim.setOnClickListener(v->popup.dismiss());
        overlay.addView(scrim,new FrameLayout.LayoutParams(-1,-1));

        LinearLayout sheet=new LinearLayout(host);
        sheet.setOrientation(LinearLayout.VERTICAL);
        int[] safeInsets=safeDisplayInsets();
        sheet.setPadding(dp(14),dp(9),dp(14),Math.max(dp(16),safeInsets[3]+dp(10)));
        android.graphics.drawable.GradientDrawable sheetBg=new android.graphics.drawable.GradientDrawable();
        sheetBg.setColor(daylight?0xFA142233:0xFA111318);
        float topR=dp(22);
        sheetBg.setCornerRadii(new float[]{topR,topR,topR,topR,0,0,0,0});
        sheetBg.setStroke(Math.max(1,dp(1)),0x20FFFFFF);
        sheet.setBackground(sheetBg);
        sheet.setElevation(dp(24));
        sheet.setClickable(true);

        // Drag handle pill
        View handle=new View(host);
        android.graphics.drawable.GradientDrawable handleBg=new android.graphics.drawable.GradientDrawable();
        handleBg.setColor(0x46FFFFFF);
        handleBg.setCornerRadius(dp(99));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams handleLp=new LinearLayout.LayoutParams(dp(38),dp(4));
        handleLp.gravity=Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin=dp(9);
        sheet.addView(handle,handleLp);

        // Compact header
        LinearLayout header=new LinearLayout(host);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView heading=arcadeText(isSortMenu?"Sort games":"Select console",16,0xFFF8FAFC);
        heading.setTypeface(CartridgeCover.TITLE_TYPEFACE);
        heading.setIncludeFontPadding(false);
        header.addView(heading,new LinearLayout.LayoutParams(-2,-2));
        if(!isSortMenu){
            int sysCount=Math.max(0,labels.size()-2);
            TextView subInline=arcadeText("  ·  "+sysCount+(sysCount==1?" system":" systems"),12,0x99CBD5E1);
            subInline.setFontFeatureSettings("tnum");
            subInline.setIncludeFontPadding(false);
            header.addView(subInline,new LinearLayout.LayoutParams(0,-2,1f));
        }else{
            header.addView(new View(host),new LinearLayout.LayoutParams(0,1,1f));
        }

        TextView closeBtn=arcadeText("✕",12,0xFFE2E8F0);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setIncludeFontPadding(false);
        android.graphics.drawable.GradientDrawable closeBg=new android.graphics.drawable.GradientDrawable();
        closeBg.setColor(0x1EFFFFFF);
        closeBg.setCornerRadius(dp(99));
        closeBg.setStroke(Math.max(1,dp(1)),0x26FFFFFF);
        closeBtn.setBackground(closeBg);
        closeBtn.setContentDescription(isSortMenu?"Close sort picker":"Close console picker");
        closeBtn.setOnClickListener(v->popup.dismiss());
        header.addView(closeBtn,new LinearLayout.LayoutParams(dp(40),dp(40)));
        LinearLayout.LayoutParams headLp=new LinearLayout.LayoutParams(-1,-2);
        headLp.bottomMargin=dp(10);
        sheet.addView(header,headLp);

        android.widget.ScrollView scroller=new android.widget.ScrollView(host);
        scroller.setVerticalScrollBarEnabled(false);
        LinearLayout content=new LinearLayout(host);
        content.setOrientation(LinearLayout.VERTICAL);

        int estListH=0;
        if(isSortMenu){
            final String[] sortWheelNames={"A–Z","RECENT","FAVS"};
            final String[] sortWheelSubs={"Alphabetical by title","Most recently played first","Starred games pinned on top"};
            final int initSort=Math.max(0,Math.min(sortWheelNames.length-1,selectedIdx));
            final int[] chosenSort={initSort};
            RotaryWheelView wheel=new RotaryWheelView(
                    host,sortWheelNames,sortWheelSubs,initSort,uiMotionAllowed(),
                    idx->chosenSort[0]=idx);
            content.addView(wheel,new LinearLayout.LayoutParams(-1,dp(168)));

            TextView applyBtn=arcadeText("Apply Sort",14,0xFF0C0E13);
            applyBtn.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            applyBtn.setGravity(Gravity.CENTER);
            applyBtn.setIncludeFontPadding(false);
            applyBtn.setBackground(new TactileKeyDrawable(0xFFF5F6FA,0xFFCFD4E0,0xFFFFFFFF,999f,ddDensity));
            applyBtn.setClickable(true);
            applyBtn.setFocusable(true);
            applyBtn.setContentDescription("Apply selected sort order");
            applyBtn.setOnClickListener(v->{popup.dismiss();onSelect.onPick(chosenSort[0]);});
            LinearLayout.LayoutParams abLp=new LinearLayout.LayoutParams(-1,dp(48));
            abLp.topMargin=dp(12);
            content.addView(applyBtn,abLp);
            estListH=dp(168)+dp(60);
        }else{
            // Find "All" (usually index 0) and "Favorites" (usually last) and put BOTH in one compact top row!
            int allIdx=-1,favIdx=-1;
            List<Integer> consoleIdxs=new ArrayList<>();
            for(int i=0;i<labels.size();i++){
                String low=(labels.get(i)==null?"":labels.get(i).trim()).toLowerCase(Locale.ROOT);
                if(allIdx<0&&low.startsWith("all"))allIdx=i;
                else if(favIdx<0&&low.contains("fav"))favIdx=i;
                else consoleIdxs.add(i);
            }
            if(allIdx>=0||favIdx>=0){
                LinearLayout topRow=new LinearLayout(host);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                if(allIdx>=0){
                    final int pi=allIdx;
                    String full=labels.get(allIdx).trim();
                    int dot=full.lastIndexOf(" · ");
                    String t0=dot>0?full.substring(0,dot).trim():full;
                    String c0=dot>0?full.substring(dot+3).trim():"";
                    View pill=buildCompactSheetPill(full,t0,c0,allIdx==selectedIdx,false,daylight,ddDensity,()->{
                        popup.dismiss();onSelect.onPick(pi);
                    });
                    topRow.addView(pill,new LinearLayout.LayoutParams(0,dp(44),1.3f));
                }
                if(favIdx>=0){
                    final int pi=favIdx;
                    String full=labels.get(favIdx).trim();
                    int dot=full.lastIndexOf(" · ");
                    String tF=dot>0?full.substring(0,dot).trim():full;
                    String cF=dot>0?full.substring(dot+3).trim():"";
                    View pill=buildCompactSheetPill(full,tF,cF,favIdx==selectedIdx,true,daylight,ddDensity,()->{
                        popup.dismiss();onSelect.onPick(pi);
                    });
                    LinearLayout.LayoutParams fLp=new LinearLayout.LayoutParams(0,dp(44),1f);
                    if(allIdx>=0)fLp.leftMargin=dp(8);
                    topRow.addView(pill,fLp);
                }
                LinearLayout.LayoutParams trLp=new LinearLayout.LayoutParams(-1,-2);
                trLp.bottomMargin=dp(8);
                content.addView(topRow,trLp);
                estListH+=dp(52);
            }
            // 3-column compact real-hardware console grid (12 consoles = 4 crisp rows, zero scroll, <44% screen!)
            int cols=3;
            int rows=(consoleIdxs.size()+cols-1)/cols;
            for(int r=0;r<rows;r++){
                LinearLayout row=new LinearLayout(host);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for(int c=0;c<cols;c++){
                    int pos=r*cols+c;
                    LinearLayout.LayoutParams cellLp=new LinearLayout.LayoutParams(0,dp(64),1f);
                    if(c>0)cellLp.leftMargin=dp(7);
                    if(pos<consoleIdxs.size()){
                        final int pickIdx=consoleIdxs.get(pos);
                        String full=labels.get(pickIdx)==null?"":labels.get(pickIdx).trim();
                        int dot=full.lastIndexOf(" · ");
                        String title=dot>0?full.substring(0,dot).trim():full;
                        String count=dot>0?full.substring(dot+3).trim():"";
                        View tile=buildCompactConsoleTile(full,title,count,pickIdx==selectedIdx,daylight,ddDensity,()->{
                            popup.dismiss();onSelect.onPick(pickIdx);
                        });
                        row.addView(tile,cellLp);
                    }else{
                        row.addView(new View(host),cellLp);
                    }
                }
                LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);
                if(r>0)rowLp.topMargin=dp(6);
                content.addView(row,rowLp);
            }
            estListH+=rows*dp(64)+Math.max(0,rows-1)*dp(6)+dp(6);
        }
        scroller.addView(content);
        int screenH=host.getResources().getDisplayMetrics().heightPixels;
        int maxSheetListH=Math.round(screenH*(isSortMenu?0.52f:0.40f));
        sheet.addView(scroller,new LinearLayout.LayoutParams(-1,estListH>maxSheetListH?maxSheetListH:-2));

        FrameLayout.LayoutParams sheetLp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        overlay.addView(sheet,sheetLp);
        overlay.setFocusableInTouchMode(true);
        overlay.setOnKeyListener((v,key,ev)->{
            if((key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_BUTTON_B)&&ev.getAction()==KeyEvent.ACTION_UP){
                popup.dismiss();return true;
            }
            return false;
        });

        if(activeDropdown!=null){PopupWindow old=activeDropdown;activeDropdown=null;if(old.isShowing())old.dismiss();}
        activeDropdown=popup;
        popup.setOnDismissListener(()->{if(activeDropdown==popup)activeDropdown=null;});
        popup.setContentView(overlay);
        View hostRoot=(dialog!=null&&dialog.getWindow()!=null)?dialog.getWindow().getDecorView():anchor.getRootView();
        popup.showAtLocation(hostRoot,Gravity.NO_GRAVITY,0,0);

        if(uiMotionAllowed()){
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(160L).start();
            sheet.setTranslationY(dp(220));
            sheet.setAlpha(0.8f);
            sheet.animate().translationY(0f).alpha(1f)
                    .setDuration(210L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.22f,1f,0.36f,1f))
                    .start();
        }
    }

    private View buildCompactSheetPill(String iconKey,String title,String count,boolean picked,boolean isFav,boolean daylight,float ddDensity,Runnable onTap){
        LinearLayout pill=new LinearLayout(host);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(12),0,dp(12),0);
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(12));
        if(picked){
            bg.setColor(daylight?0x482B4B72:0xFF262934);
            bg.setStroke(Math.max(1,Math.round(1.5f*ddDensity)),0xFFF5F5F7);
        }else{
            bg.setColor(daylight?0x301B314C:0xFF1A1C24);
            bg.setStroke(Math.max(1,Math.round(0.8f*ddDensity)),0x1AFFFFFF);
        }
        pill.setBackground(bg);

        ImageView icon=new ImageView(host);
        int gCol=isFav?0xFFF5B942:(picked?0xFFF5F5F7:0xFFD4D7E0);
        icon.setImageDrawable(new ConsoleGlyphDrawable(iconKey,gCol,ddDensity));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(dp(19),dp(19));
        ilp.rightMargin=dp(8);
        pill.addView(icon,ilp);

        TextView tv=arcadeText(title,12.5f>12?13:12,picked?0xFFFFFFFF:0xFFECEDF2);
        tv.setTypeface(CartridgeCover.TITLE_TYPEFACE);
        tv.setSingleLine(true);
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tv.setIncludeFontPadding(false);
        pill.addView(tv,new LinearLayout.LayoutParams(0,-2,1f));

        if(count!=null&&!count.isEmpty()){
            TextView ct=arcadeText(count,13,picked?0xFFFFFFFF:0xFF9EA5B5);
            ct.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            ct.setFontFeatureSettings("tnum");
            ct.setIncludeFontPadding(false);
            pill.addView(ct);
        }
        pill.setClickable(true);
        pill.setOnClickListener(v->onTap.run());
        return pill;
    }

    private View buildCompactConsoleTile(String iconKey,String title,String count,boolean picked,boolean daylight,float ddDensity,Runnable onTap){
        LinearLayout tile=new LinearLayout(host);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setPadding(dp(5),dp(5),dp(5),dp(5));
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(dp(12));
        if(picked){
            bg.setColor(daylight?0x482B4B72:0xFF2B2F3C);
            bg.setStroke(Math.max(1,Math.round(1.5f*ddDensity)),0xFFF5F5F7);
        }else{
            bg.setColor(daylight?0x301B314C:0xFF1E212B);
            bg.setStroke(Math.max(1,Math.round(0.8f*ddDensity)),0x1AFFFFFF);
        }
        tile.setBackground(bg);

        ImageView icon=new ImageView(host);
        android.graphics.Bitmap hw=ConsoleGlyphDrawable.hardwareBitmap(host,iconKey);
        if(hw!=null){
            icon.setImageBitmap(hw);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }else{
            icon.setImageDrawable(new ConsoleGlyphDrawable(iconKey,picked?0xFFF5F5F7:0xFFD4D7E0,ddDensity));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
        // Subtle matte plate keeps dark hardware silhouettes (PS2, PSP, Genesis, N64) evenly legible.
        FrameLayout iconPlate=new FrameLayout(host);
        android.graphics.drawable.GradientDrawable plateBg=new android.graphics.drawable.GradientDrawable();
        plateBg.setCornerRadius(dp(9));
        plateBg.setColor(daylight?0x18FFFFFF:0x14FFFFFF);
        iconPlate.setBackground(plateBg);
        iconPlate.setPadding(dp(4),dp(3),dp(4),dp(3));
        iconPlate.addView(icon,new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams ilp=new LinearLayout.LayoutParams(dp(40),dp(36));
        ilp.bottomMargin=dp(3);
        tile.addView(iconPlate,ilp);

        LinearLayout labelRow=new LinearLayout(host);
        labelRow.setOrientation(LinearLayout.HORIZONTAL);
        labelRow.setGravity(Gravity.CENTER);
        String shortName="PlayStation".equals(title)?"PS1":title;
        TextView nameTv=arcadeText(shortName,11,picked?0xFFFFFFFF:0xFFECEDF2);
        nameTv.setTypeface(CartridgeCover.TITLE_TYPEFACE);
        nameTv.setSingleLine(true);
        nameTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nameTv.setIncludeFontPadding(false);
        labelRow.addView(nameTv);
        if(count!=null&&!count.isEmpty()){
            TextView cTv=arcadeText(" · "+count,10,picked?0xFFE4E8F2:0xFFB0B7C6);
            cTv.setFontFeatureSettings("tnum");
            cTv.setSingleLine(true);
            cTv.setIncludeFontPadding(false);
            labelRow.addView(cTv);
        }
        tile.addView(labelRow,new LinearLayout.LayoutParams(-2,-2));
        tile.setContentDescription(shortName+(count!=null&&!count.isEmpty()?", "+count+" games":"")+(picked?", selected":""));

        tile.setClickable(true);
        tile.setOnClickListener(v->onTap.run());
        return tile;
    }

    private View buildMobileFilterCard(String iconKey,String title,String subtitle,String heroStat,boolean picked,int accent,boolean daylight,float ddDensity,boolean wide,Runnable onTap){
        final float cardR=dp(14);
        final boolean isAll=title.toLowerCase(Locale.ROOT).startsWith("all");
        final boolean isFav=title.toLowerCase(Locale.ROOT).contains("fav");

        LinearLayout card=new LinearLayout(host);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setMinimumHeight(dp(wide?62:70));
        card.setPadding(dp(wide?14:12),dp(10),dp(wide?14:12),dp(10));

        // Pure matte Analogue OS / Daijisho surface — zero rainbow borders, zero AI glow, zero watermarks!
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(cardR);
        if(picked){
            bg.setColor(daylight?0x482B4B72:0xFF23252D);
            bg.setStroke(Math.max(1,Math.round(1.5f*ddDensity)),0xFFF5F5F7);
        }else{
            bg.setColor(daylight?0x301B314C:0xFF1A1B21);
            bg.setStroke(Math.max(1,Math.round(0.8f*ddDensity)),daylight?0x22FFFFFF:0x16FFFFFF);
        }
        card.setBackground(bg);

        // Original authentic libretro hardware console PNG sitting clean on the matte tile!
        ImageView icon=new ImageView(host);
        android.graphics.Bitmap hw=ConsoleGlyphDrawable.hardwareBitmap(host,iconKey);
        int iconDim=dp(wide?(hw!=null?44:34):(hw!=null?48:34));
        if(hw!=null){
            icon.setImageBitmap(hw);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }else{
            int gCol=isFav?0xFFF5B942:(picked?0xFFF5F5F7:0xFFD4D7E0);
            icon.setImageDrawable(new ConsoleGlyphDrawable(iconKey,gCol,ddDensity));
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
        LinearLayout.LayoutParams iconLp=new LinearLayout.LayoutParams(iconDim,iconDim);
        iconLp.rightMargin=dp(wide?14:11);
        card.addView(icon,iconLp);

        LinearLayout textCol=new LinearLayout(host);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv=arcadeText(title,wide?15:13,picked?0xFFFFFFFF:0xFFECEDF2);
        titleTv.setTypeface(CartridgeCover.TITLE_TYPEFACE);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleTv.setIncludeFontPadding(false);
        textCol.addView(titleTv);
        if(subtitle!=null&&!subtitle.isEmpty()){
            TextView subTv=arcadeText(subtitle,11,picked?0xFFD2D5DF:0xFF8C919F);
            subTv.setFontFeatureSettings("tnum");
            subTv.setSingleLine(true);
            subTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            subTv.setIncludeFontPadding(false);
            LinearLayout.LayoutParams subLp=new LinearLayout.LayoutParams(-2,-2);
            subLp.topMargin=dp(2);
            textCol.addView(subTv,subLp);
        }
        card.addView(textCol,new LinearLayout.LayoutParams(0,-2,1f));

        if(heroStat!=null&&!heroStat.isEmpty()){
            TextView statTv=arcadeText(heroStat,isAll?18:14,picked?0xFFFFFFFF:0xFFD6D9E2);
            statTv.setTypeface(CartridgeCover.TITLE_TYPEFACE);
            statTv.setFontFeatureSettings("tnum");
            statTv.setIncludeFontPadding(false);
            LinearLayout.LayoutParams sLp=new LinearLayout.LayoutParams(-2,-2);
            sLp.rightMargin=picked?dp(8):dp(2);
            card.addView(statTv,sLp);
        }

        if(picked){
            TextView check=arcadeText("✓",11,0xFF0E0E11);
            check.setGravity(Gravity.CENTER);
            check.setIncludeFontPadding(false);
            android.graphics.drawable.GradientDrawable checkBg=new android.graphics.drawable.GradientDrawable();
            checkBg.setColor(0xFFF5F5F7);
            checkBg.setCornerRadius(dp(99));
            check.setBackground(checkBg);
            LinearLayout.LayoutParams cLp=new LinearLayout.LayoutParams(dp(20),dp(20));
            cLp.leftMargin=dp(4);
            card.addView(check,cLp);
        }

        card.setClickable(true);
        card.setOnClickListener(v->onTap.run());
        return card;
    }

    private void updateAmbientBackdrop(Bitmap bitmap){
        if(isTouchMobile()||ambientBackdrop==null)return;
        if(ambientBackdropPending!=null){ui.removeCallbacks(ambientBackdropPending);ambientBackdropPending=null;}
        if(bitmap==null){
            ambientBackdrop.animate().cancel();
            ambientBackdrop.setImageDrawable(null);
            ambientBackdrop.setAlpha(0f);
            if(terrainView!=null)terrainView.setVisibility(View.VISIBLE);
            return;
        }
        final ImageView targetView=ambientBackdrop;
        Runnable apply=() -> {
            ambientBackdropPending=null;
            if(ambientBackdrop!=targetView||closed||!resumed||bitmap.isRecycled())return;
            // Suppress themed radial orbs behind real box art so theme colors never tint the artwork.
            if(terrainView!=null)terrainView.setVisibility(View.INVISIBLE);
            targetView.animate().cancel();
            targetView.setAlpha(1f);
            android.graphics.drawable.Drawable current=targetView.getDrawable();
            if(current instanceof RoundedCoverDrawable){
                ((RoundedCoverDrawable)current).setBitmap(bitmap);
            }else{
                targetView.setImageDrawable(new RoundedCoverDrawable(bitmap,dp(18),255,true,true));
            }
        };
        if(dialog==null||!dialog.isShowing()){
            apply.run();
            return;
        }
        ambientBackdropPending=apply;
        ui.postDelayed(apply,120L);
    }

    private void refreshCoverEverywhere(RetroLibrary.Game g){
        if(g==null||closed)return;
        missingCovers.remove(g.id);
        art.remove(g.id);
        if(selectedCover!=null&&selectedGame!=null&&g.id.equals(selectedGame.id)){
            bindCover(selectedCover,selectedGame);
        }
        if(gameList!=null){
            for(int i=0;i<gameList.getChildCount();i++){
                View child=gameList.getChildAt(i);
                if(child!=null&&g.id.equals(child.getTag())){
                    bindCover(shelfCover(child),g);
                }
            }
        }
        if(activeGridView!=null){
            for(int i=0;i<activeGridView.getChildCount();i++){
                View child=activeGridView.getChildAt(i);
                if(child!=null&&g.id.equals(child.getTag())){
                    bindCover(shelfCover(child),g);
                }
            }
        }
        if(activeGridAdapter!=null){
            activeGridAdapter.notifyDataSetChanged();
        }
    }

    /** Quietly scrapes missing box art in the background (capped at 20 per open) without blocking UI. */
    private void startSilentCoverScraper(List<RetroLibrary.Game> all){
        if(autoArtScraping||closed||all==null||all.isEmpty())return;
        autoArtScraping=true;
        final List<RetroLibrary.Game> snapshot=new ArrayList<>(all);
        final CancellationSignal sig=cancel;
        Thread scraper=new Thread(()->{
            int done=0,found=0;
            try{
                final List<RetroLibrary.Game> missing=new ArrayList<>();
                for(RetroLibrary.Game g:snapshot){
                    if(closed||!resumed||sig.isCanceled())return;
                    if(g!=null&&RetroArtworkPolicy.onlineSystem(g.platform)!=null&&!RetroLibrary.hasCover(host,g)){
                        missing.add(g);
                        if(missing.size()>=20)break;
                    }
                }
                if(missing.isEmpty())return;
                final int total=missing.size();
                ui.post(()->{
                    if(autoArtPill!=null&&!closed){
                        autoArtPill.setText("Fetching "+0+"/"+total);
                        autoArtPill.setContentDescription("Fetching missing box art: 0 of "+total);
                        autoArtPill.setVisibility(View.VISIBLE);
                    }
                });
                for(RetroLibrary.Game g:missing){
                    if(closed||!resumed||sig.isCanceled())break;
                    try{
                        String out=downloadOnlineCover(g,sig,true,BOXART_CATALOG_CACHE);
                        String low=out==null?"":out.toLowerCase(Locale.ROOT);
                        if(low.contains("downloaded")||low.contains("saved as cover art")){
                            found++;
                            ui.post(()->refreshCoverEverywhere(g));
                        }
                    }catch(Exception ignored){}
                    done++;
                    final int d=done,f=found;
                    ui.post(()->{
                        if(autoArtPill!=null&&!closed){
                            autoArtPill.setText(f>0?"Fetching "+d+"/"+total+" · +"+f:"Fetching "+d+"/"+total);
                            autoArtPill.setContentDescription("Fetching missing box art: "+d+" of "+total+(f>0?", "+f+" found":""));
                            autoArtPill.setVisibility(View.VISIBLE);
                        }
                    });
                }
            }finally{
                autoArtScraping=false;
                ui.post(()->{
                    if(autoArtPill!=null&&!closed){
                        autoArtPill.setVisibility(View.GONE);
                    }
                });
            }
        },"Rudra-AutoArt");
        scraper.setDaemon(true);
        scraper.start();
    }

    private View makeDockDivider(){
        View div=new View(host);
        div.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(Math.max(1,dp(1)),dp(18));
        lp.leftMargin=dp(1);lp.rightMargin=dp(1);
        div.setLayoutParams(lp);
        return div;
    }

    private android.graphics.drawable.Drawable buildMobileDockBackground(int tone){
        int rgb=tone&0x00FFFFFF;
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{rgb|0x46000000,0xF515171D,0xFA0E0F13});
        bg.setCornerRadius(dp(18));
        bg.setStroke(Math.max(1,dp(1)),rgb|0x58000000);
        return bg;
    }

    private android.graphics.drawable.Drawable buildMobileDockChipBackground(){
        android.graphics.drawable.GradientDrawable idle=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x24FFFFFF,0x10FFFFFF});
        idle.setCornerRadius(dp(999));
        idle.setStroke(Math.max(1,dp(1)),0x26FFFFFF);
        android.graphics.drawable.GradientDrawable pressed=new android.graphics.drawable.GradientDrawable();
        pressed.setCornerRadius(dp(999));
        pressed.setColor(0x38FFFFFF);
        pressed.setStroke(Math.max(1,dp(1)),0x48FFFFFF);
        android.graphics.drawable.StateListDrawable sld=new android.graphics.drawable.StateListDrawable();
        sld.addState(new int[]{android.R.attr.state_pressed},pressed);
        sld.addState(new int[0],idle);
        return sld;
    }

    private static int blendToneBright(int c){
        int r=(c>>16)&0xFF,g=(c>>8)&0xFF,b=c&0xFF;
        r=Math.min(255,Math.round(r*0.72f+255*0.28f));
        g=Math.min(255,Math.round(g*0.72f+255*0.28f));
        b=Math.min(255,Math.round(b*0.72f+255*0.28f));
        return 0xFF000000|(r<<16)|(g<<8)|b;
    }

    private void applyMobileDockAtmosphere(int tone){
        if(selectedDetailSurface!=null)selectedDetailSurface.setBackground(buildMobileDockBackground(tone));
        if(selectedCoverFrame!=null&&selectedCoverFrame.getBackground() instanceof android.graphics.drawable.GradientDrawable){
            ((android.graphics.drawable.GradientDrawable)selectedCoverFrame.getBackground()).setStroke(Math.max(1,dp(1)),(tone&0x00FFFFFF)|0x7A000000);
        }
        if(selectedSystemBadge!=null){
            int bright=blendToneBright(tone);
            selectedSystemBadge.setTextColor(bright);
            android.graphics.drawable.GradientDrawable mb=new android.graphics.drawable.GradientDrawable();
            mb.setColor((tone&0x00FFFFFF)|0x2E000000);
            mb.setStroke(Math.max(1,dp(1)),(tone&0x00FFFFFF)|0x70000000);
            mb.setCornerRadius(dp(6));
            selectedSystemBadge.setBackground(mb);
        }
    }

    private void updateTopAmbientGlow(int accent){
        if(topAmbientGlow==null||accent==lastTopGlowAccent)return;
        lastTopGlowAccent=accent;
        int rgb=accent&0x00FFFFFF;
        android.graphics.drawable.GradientDrawable wash=new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{rgb|0x44000000,rgb|0x18000000,rgb|0x06000000,0x00000000});
        topAmbientGlow.setBackground(wash);
    }

    private static final class HeaderIconDrawable extends android.graphics.drawable.Drawable {
        static final int ICON_SEARCH=1,ICON_PAIR=2,ICON_SETTINGS=3,ICON_CLOSE=4,ICON_DICE=5,ICON_STAR=6;
        static final int ICON_PLAY=7,ICON_CHEATS=8,ICON_ART=9,ICON_MORE=10;
        private final int kind,color;
        private final boolean filled;
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path=new Path();
        private final RectF rf=new RectF();
        private final float d;
        HeaderIconDrawable(int kind,int color,boolean filled,float density){
            this.kind=kind;this.color=color;this.filled=filled;this.d=Math.max(0.5f,density);
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override public int getIntrinsicWidth(){return Math.round(20*d);}
        @Override public int getIntrinsicHeight(){return Math.round(20*d);}
        @Override public void draw(Canvas canvas){
            Rect b=getBounds();if(b.isEmpty())return;
            float u=Math.min(b.width(),b.height())/24f;
            float ox=b.exactCenterX()-12f*u,oy=b.exactCenterY()-12f*u;
            p.setColor(color);
            switch(kind){
                case ICON_SEARCH:
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.0f*u);
                    canvas.drawCircle(ox+10.5f*u,oy+10.5f*u,5.6f*u,p);
                    canvas.drawLine(ox+14.8f*u,oy+14.8f*u,ox+19.2f*u,oy+19.2f*u,p);
                    break;
                case ICON_PAIR:
                    // Crisp gamepad / phone pairing emblem
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.85f*u);
                    rf.set(ox+4.0f*u,oy+7.2f*u,ox+20.0f*u,oy+17.2f*u);
                    canvas.drawRoundRect(rf,4.6f*u,4.6f*u,p);
                    p.setStrokeWidth(1.7f*u);
                    canvas.drawLine(ox+7.0f*u,oy+12.2f*u,ox+10.6f*u,oy+12.2f*u,p);
                    canvas.drawLine(ox+8.8f*u,oy+10.4f*u,ox+8.8f*u,oy+14.0f*u,p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(ox+15.6f*u,oy+11.2f*u,1.1f*u,p);
                    canvas.drawCircle(ox+13.8f*u,oy+13.2f*u,1.1f*u,p);
                    break;
                case ICON_SETTINGS:
                    // Crisp 3-track slider icon
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.85f*u);
                    canvas.drawLine(ox+4.5f*u,oy+7.5f*u,ox+19.5f*u,oy+7.5f*u,p);
                    canvas.drawLine(ox+4.5f*u,oy+12.0f*u,ox+19.5f*u,oy+12.0f*u,p);
                    canvas.drawLine(ox+4.5f*u,oy+16.5f*u,ox+19.5f*u,oy+16.5f*u,p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(ox+14.5f*u,oy+7.5f*u,2.1f*u,p);
                    canvas.drawCircle(ox+8.8f*u,oy+12.0f*u,2.1f*u,p);
                    canvas.drawCircle(ox+13.2f*u,oy+16.5f*u,2.1f*u,p);
                    break;
                case ICON_CLOSE:
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(2.0f*u);
                    canvas.drawLine(ox+7.0f*u,oy+7.0f*u,ox+17.0f*u,oy+17.0f*u,p);
                    canvas.drawLine(ox+17.0f*u,oy+7.0f*u,ox+7.0f*u,oy+17.0f*u,p);
                    break;
                case ICON_DICE:
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.8f*u);
                    rf.set(ox+4.5f*u,oy+4.5f*u,ox+19.5f*u,oy+19.5f*u);
                    canvas.drawRoundRect(rf,3.5f*u,3.5f*u,p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(ox+8.6f*u,oy+8.6f*u,1.25f*u,p);
                    canvas.drawCircle(ox+15.4f*u,oy+8.6f*u,1.25f*u,p);
                    canvas.drawCircle(ox+12.0f*u,oy+12.0f*u,1.25f*u,p);
                    canvas.drawCircle(ox+8.6f*u,oy+15.4f*u,1.25f*u,p);
                    canvas.drawCircle(ox+15.4f*u,oy+15.4f*u,1.25f*u,p);
                    break;
                case ICON_STAR:
                    path.reset();
                    for(int i=0;i<10;i++){
                        double ang=Math.toRadians(-90+i*36);
                        float rad=(i%2==0?8.2f:3.7f)*u;
                        float px=ox+12f*u+(float)Math.cos(ang)*rad;
                        float py=oy+12.2f*u+(float)Math.sin(ang)*rad;
                        if(i==0)path.moveTo(px,py);else path.lineTo(px,py);
                    }
                    path.close();
                    if(filled){p.setStyle(Paint.Style.FILL);}else{p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.75f*u);}
                    canvas.drawPath(path,p);
                    break;
                case ICON_PLAY:
                    path.reset();
                    path.moveTo(ox+7.0f*u,oy+4.8f*u);
                    path.lineTo(ox+19.0f*u,oy+12.0f*u);
                    path.lineTo(ox+7.0f*u,oy+19.2f*u);
                    path.close();
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawPath(path,p);
                    break;
                case ICON_CHEATS:
                    // Minimal retro power-up bolt icon (replaces HTML </> code brackets)
                    path.reset();
                    path.moveTo(ox+13.2f*u,oy+3.8f*u);
                    path.lineTo(ox+6.4f*u,oy+13.0f*u);
                    path.lineTo(ox+11.5f*u,oy+13.0f*u);
                    path.lineTo(ox+10.8f*u,oy+20.2f*u);
                    path.lineTo(ox+17.6f*u,oy+11.0f*u);
                    path.lineTo(ox+12.5f*u,oy+11.0f*u);
                    path.close();
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.85f*u);
                    canvas.drawPath(path,p);
                    break;
                case ICON_ART:
                    // Minimal framed gallery icon
                    p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.85f*u);
                    rf.set(ox+4.0f*u,oy+5.0f*u,ox+20.0f*u,oy+19.0f*u);
                    canvas.drawRoundRect(rf,2.6f*u,2.6f*u,p);
                    canvas.drawLine(ox+6.5f*u,oy+16.0f*u,ox+10.5f*u,oy+11.5f*u,p);
                    canvas.drawLine(ox+10.5f*u,oy+11.5f*u,ox+13.8f*u,oy+14.5f*u,p);
                    canvas.drawLine(ox+13.8f*u,oy+14.5f*u,ox+17.5f*u,oy+10.8f*u,p);
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(ox+8.8f*u,oy+8.8f*u,1.2f*u,p);
                    break;
                case ICON_MORE:
                    p.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(ox+6.0f*u,oy+12.0f*u,1.9f*u,p);
                    canvas.drawCircle(ox+12.0f*u,oy+12.0f*u,1.9f*u,p);
                    canvas.drawCircle(ox+18.0f*u,oy+12.0f*u,1.9f*u,p);
                    break;
            }
        }
        @Override public void setAlpha(int a){p.setAlpha(a);invalidateSelf();}
        @Override public void setColorFilter(ColorFilter cf){p.setColorFilter(cf);invalidateSelf();}
        @Override @SuppressWarnings("deprecation") public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }

    static String cleanDisplayTitle(String raw){
        if(raw==null)return "";
        String s=raw.replaceAll("\\s*\\[[^]]*]","").replaceAll("\\s*\\((?:USA|US|U|Europe|EU|E|Japan|JP|J|World|W|Asia|A|M\\d+|En[^)]*|Rev\\s*\\w*|Proto|Beta|Demo|Unl)\\)","").replaceAll("\\s+"," ").trim();
        return s.isEmpty()?raw:s;
    }

    private static final class CartridgeCover extends android.graphics.drawable.Drawable {
        private static final Typeface BADGE_TYPEFACE=Typeface.create("monospace",Typeface.BOLD);
        static final Typeface TITLE_TYPEFACE=Typeface.create("sans-serif-medium",Typeface.BOLD);
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint titlePaint=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final String title,badge;
        private final int[] pal;
        private Shader backgroundShader;
        private float shaderWidth=-1f,shaderHeight=-1f,titleWidth=-1f;
        private String fittedTitle="";
        CartridgeCover(String platform,String title){this.title=title;this.pal=consolePalette(platform);this.badge=platformBadge(platform);}
        @Override public void draw(Canvas canvas){
            Rect bounds=getBounds();
            float width=bounds.width(),height=bounds.height();
            float left=bounds.left,top=bounds.top,right=bounds.right,bottom=bounds.bottom;
            if(backgroundShader==null||shaderWidth!=width||shaderHeight!=height){backgroundShader=new LinearGradient(left,top,right,bottom,pal[0],pal[1],Shader.TileMode.CLAMP);shaderWidth=width;shaderHeight=height;}
            paint.setShader(backgroundShader);canvas.drawRoundRect(left,top,right,bottom,Math.min(width,height)*.08f,Math.min(width,height)*.08f,paint);paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,height*.018f));paint.setColor(pal[2]);
            canvas.drawRoundRect(left+paint.getStrokeWidth(),top+paint.getStrokeWidth(),right-paint.getStrokeWidth(),bottom-paint.getStrokeWidth(),Math.min(width,height)*.08f,Math.min(width,height)*.08f,paint);paint.setStyle(Paint.Style.FILL);
            paint.setColor(pal[3]);
            canvas.drawRoundRect(left+width*.08f,top+height*.12f,right-width*.08f,top+height*.32f,height*.08f,height*.08f,paint);
            paint.setColor(pal[4]);
            paint.setTypeface(BADGE_TYPEFACE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Math.min(height*.14f,width*.12f));
            canvas.drawText(badge,left+width*.5f,top+height*.255f-(paint.ascent()+paint.descent())/2,paint);
            titlePaint.setColor(0xFFFFFBFF);titlePaint.setTypeface(TITLE_TYPEFACE);titlePaint.setTextAlign(Paint.Align.CENTER);titlePaint.setTextSize(Math.min(height*.16f,width*.105f));
            float availableTitleWidth=width*.82f;
            if(titleWidth!=availableTitleWidth){fittedTitle=android.text.TextUtils.ellipsize(cleanDisplayTitle(title),titlePaint,availableTitleWidth,android.text.TextUtils.TruncateAt.END).toString();titleWidth=availableTitleWidth;}
            canvas.drawText(fittedTitle,bounds.exactCenterX(),top+height*.66f-(titlePaint.ascent()+titlePaint.descent())/2,titlePaint);
            paint.setColor(pal[2]);
            canvas.drawRoundRect(left+width*.34f,bottom-height*.12f,right-width*.34f,bottom-height*.105f,height*.01f,height*.01f,paint);
        }
        @Override public void setAlpha(int alpha){paint.setAlpha(alpha);}
        @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        @Override public int getIntrinsicWidth(){return -1;}
        @Override public int getIntrinsicHeight(){return -1;}
    }
}

