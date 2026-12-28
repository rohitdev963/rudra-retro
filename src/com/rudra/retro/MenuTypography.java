package com.rudra.retro;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

/** Shared menu-only text styling. No preference writes, timers or retained Activity references. */
final class MenuTypography {
 private static final Map<String,Typeface> FONTS=new HashMap<>();
 private static final WeakHashMap<TextView,Style> TEXT=new WeakHashMap<>();
 private static final WeakHashMap<TextView,Float> SCALED_BASES=new WeakHashMap<>();
 private static final WeakHashMap<android.widget.AbsListView,Boolean> LAZY_LISTS=new WeakHashMap<>();
 private static int wallpaperAccent=0xFF48F0C8;
 private static Integer previewScalePercent;
 private static final class Style {
  float basePx;boolean heading;int shaderWidth=-1;boolean rainbow;
  Style(float size,boolean heading){basePx=size;this.heading=heading;}
 }
 static int rememberWallpaperAccent(int color){wallpaperAccent=color;return color;}
 static void setPreviewScalePercent(Integer percent){previewScalePercent=percent;}
 private static Activity owner(Context context){
  for(int i=0;i<12;i++){
   if(context instanceof Activity)return (Activity)context;
   if(!(context instanceof ContextWrapper))break;
   Context next=((ContextWrapper)context).getBaseContext();if(next==context)break;context=next;
  }
  return null;
 }
 private static SharedPreferences prefs(Context context){return context.getSharedPreferences("config",0);}
 private static float scale(Context context){
  int pct=previewScalePercent!=null?previewScalePercent:prefs(context).getInt("fontScalePercent",100);
  return MenuTextPolicy.scale(pct);
 }
 static synchronized Typeface typeface(Context context,String key,int weight){
  String asset=MenuTextPolicy.fontAsset(key);
  if(asset==null)return Typeface.create("sans-serif",weight);
  String id=key+":"+weight;Typeface font=FONTS.get(id);if(font!=null)return font;
  try{
   // Use real variable-font weight axes on API 26+ (fixes SpaceGrotesk stuck at Light 300 & JetBrainsMono bold smear).
   if(Build.VERSION.SDK_INT>=26&&MenuTextPolicy.hasVariableWeightAxis(key)){
    int wght=weight==Typeface.BOLD?700:400;
    try{
     Typeface built=new Typeface.Builder(context.getApplicationContext().getAssets(),asset)
             .setFontVariationSettings("'wght' "+wght).build();
     if(built!=null){FONTS.put(id,built);return built;}
    }catch(Throwable ignored){}
   }
   Typeface base=FONTS.get(key);
   if(base==null){base=Typeface.createFromAsset(context.getApplicationContext().getAssets(),asset);FONTS.put(key,base);}
   font=Typeface.create(base,weight);FONTS.put(id,font);return font;
  }catch(RuntimeException missing){return Typeface.create("sans-serif",weight);}
 }
 private static String fontKey(Context context){return prefs(context).getString("font","jakarta");}
 private static int requestedColor(Context context){return prefs(context).getInt("fontColor",0xFFFFFFFF);}
 private static int accent(Context context){return wallpaperAccent;}
 static boolean managed(TextView view){return TEXT.containsKey(view);}
 /** Record Main's factory sizing without opting Home/utility labels into menu styling. */
 static void recordScaledText(TextView view,float basePx){SCALED_BASES.put(view,basePx);}
 /** Explicit unscaled pixel size; repeated application cannot compound font scaling. */
 static void set(TextView view,boolean heading,float basePx){
  Style style=TEXT.get(view);
  if(style==null){
   style=new Style(basePx,heading);TEXT.put(view,style);
   // The callback uses its argument, not a captured View/Activity. Recompute only on width changes.
   view.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{if(r-l!=or-ol)paint((TextView)v);});
  }else{style.basePx=basePx;style.heading=heading;}
  refresh(view);
 }
 /** Main's existing text factory has already applied fontScalePercent. */
 static void adoptScaled(TextView view,boolean heading){
  Style style=TEXT.get(view);if(style==null)set(view,heading,view.getTextSize()/scale(view.getContext()));
  else{style.heading=heading;refresh(view);}
 }
 static void adopt(TextView view){
  if(!managed(view)){Float base=SCALED_BASES.get(view);set(view,false,base==null?view.getTextSize():base);}
  else refresh(view);
 }
 static void refresh(TextView view){
  if(skipped(view))return;
  Style style=TEXT.get(view);if(style==null)return;
  view.setTextSize(TypedValue.COMPLEX_UNIT_PX,style.basePx*scale(view.getContext()));
  view.setTypeface(typeface(view.getContext(),fontKey(view.getContext()),style.heading?Typeface.BOLD:Typeface.NORMAL));
  view.getPaint().setFakeBoldText(false);view.setIncludeFontPadding(false);
  view.setLetterSpacing(style.heading?.018f:0f);paint(view);
 }
 private static void paint(TextView view){
  Style style=TEXT.get(view);if(style==null)return;
  int request=requestedColor(view.getContext()),ink=MenuTextPolicy.ink(request,request==MenuTextPolicy.WALLPAPER?accent(view.getContext()):wallpaperAccent);
  view.setTextColor(ink);
  if(view instanceof android.widget.EditText)((android.widget.EditText)view).setHintTextColor((ink&0x00FFFFFF)|0x99000000);
  float density=view.getResources().getDisplayMetrics().density;
  view.setShadowLayer(2*density,0,density,MenuTextPolicy.shadow(ink));
  int width=Math.max(1,view.getWidth()-view.getPaddingLeft()-view.getPaddingRight());
  if(request==MenuTextPolicy.RAINBOW){
   if(!style.rainbow||style.shaderWidth!=width||view.getPaint().getShader()==null){view.getPaint().setShader(new LinearGradient(0,0,width,0,MenuTextPolicy.RAINBOW_COLORS,null,Shader.TileMode.CLAMP));style.shaderWidth=width;}
   style.rainbow=true;
  }else{view.getPaint().setShader(null);style.rainbow=false;style.shaderWidth=-1;}
 }
 private static final int TAG_SKIP_TYPO=0x4D544E43;
 static void skip(View view){if(view!=null)view.setTag(TAG_SKIP_TYPO,Boolean.TRUE);}
 static boolean skipped(View view){return view!=null&&Boolean.TRUE.equals(view.getTag(TAG_SKIP_TYPO));}
 static void tree(View root){tree(root,false);}
 static void tree(View root,boolean scaledFactory){
  if(skipped(root))return;
  if(root instanceof TextView){TextView text=(TextView)root;if(managed(text))refresh(text);else if(scaledFactory)adoptScaled(text,false);else adopt(text);}
  if(root instanceof android.widget.AbsListView){
   android.widget.AbsListView list=(android.widget.AbsListView)root;
   if(!LAZY_LISTS.containsKey(list)){
    LAZY_LISTS.put(list,true);
    list.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener(){
     @Override public void onChildViewAdded(View parent,View child){tree(child);}
     @Override public void onChildViewRemoved(View parent,View child){}
    });
   }
  }
  if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++)tree(group.getChildAt(i),scaledFactory);}
 }
 static void refresh(Activity host){
  for(TextView view:new ArrayList<>(TEXT.keySet()))if(view!=null&&owner(view.getContext())==host)refresh(view);
 }
 private MenuTypography(){}
}
