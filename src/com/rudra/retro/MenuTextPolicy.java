package com.rudra.retro;

/** Existing typography preferences and menu hierarchy, independent of Android views. */
final class MenuTextPolicy {
 static final int RAINBOW=1,WALLPAPER=2;
 static final int[] RAINBOW_COLORS={0xFFFF4D6D,0xFFFFB84D,0xFFFFF052,0xFF58D68D,0xFF40C4FF,0xFF7B61FF,0xFFE056FD,0xFFFF4D6D};
 static String fontAsset(String key){
  if("jetbrains".equals(key))return "fonts/JetBrainsMono-Regular.ttf";
  if("geist".equals(key)||"inter".equals(key))return "fonts/Geist-Regular.ttf";
  if("jakarta".equals(key)||"ibmplex".equals(key)||"nunito".equals(key))return "fonts/PlusJakartaSans-SemiBold.ttf";
  if("outfit".equals(key)||"poppins".equals(key)||"sora".equals(key)||"manrope".equals(key))return "fonts/Outfit-Regular.ttf";
  if("sourcesans".equals(key))return "fonts/SourceSans3-Regular.ttf";
  if("instrument".equals(key)||"fraunces".equals(key))return "fonts/InstrumentSerif-Regular.ttf";
  if("silkscreen".equals(key))return "fonts/Silkscreen-Regular.ttf";
  if("geistmono".equals(key)||"sharetech".equals(key))return "fonts/GeistMono-Regular.ttf";
  if("spacegrotesk".equals(key))return "fonts/SpaceGrotesk-Regular.ttf";
  if("oxanium".equals(key)||"syne".equals(key))return "fonts/Oxanium-Regular.ttf";
  if("barlow".equals(key)||"robotoflex".equals(key))return "fonts/BarlowCondensed-Bold.ttf";
  return null;
 }
 static boolean hasVariableWeightAxis(String key){
  return "jetbrains".equals(key)||"spacegrotesk".equals(key);
 }
 static float scale(int percent){return Math.max(80,Math.min(140,percent))/100f;}
 static int ink(int requested,int wallpaper){return requested==WALLPAPER?wallpaper:requested==RAINBOW?0xFFFFFFFF:requested;}
 static int shadow(int ink){int luminance=((ink>>16&255)*299+(ink>>8&255)*587+(ink&255)*114)/1000;return luminance<110?0xC0FFFFFF:0xD9000000;}
 static float headingSize(float body){return body*4f/3f;}
 private MenuTextPolicy(){}
}
