package com.rudra.retro;

/** Shared motion timing. Exact endpoints avoid tiny residual offsets after a transition. */
final class TvMotionPolicy {
    static boolean motionAllowed(boolean gamingMotion, boolean hasPreset, int preset,
            int legacyMode, boolean platformAllowsAnimations) {
        int mode;
        if (hasPreset) {
            int p = Math.max(0, Math.min(3, preset));
            mode = p == 3 ? 2 : p == 2 ? 1 : 0;
        } else {
            mode = Math.max(0, Math.min(2, legacyMode));
        }
        return gamingMotion
                && mode != 2
                && platformAllowsAnimations;
    }

    static float progress(float time){float t=Math.max(0,Math.min(1,time));return 1-(float)Math.pow(1-t,4);}
    static float settle(float time){float t=Math.max(0,Math.min(1,time));if(t==0||t==1)return t;float end=1-9*(float)Math.exp(-8);return (1-(1+8*t)*(float)Math.exp(-8*t))/end;}
    static boolean shouldFinishPanelEntrance(float targetAlpha){return targetAlpha>0f;}
    static long focusDuration(long sincePrevious,boolean calm){return sincePrevious>=0&&sincePrevious<140?130:calm?190:230;}
    static float focusScale(float requested,boolean calm,boolean reduced){return reduced?1:1+(Math.min(1.065f,Math.max(1,requested))-1)*(calm?.55f:1);}
    static long welcomeDuration(int preset, boolean calm, boolean reduced) {
        if (reduced || preset <= 0) return 0;
        if (calm) return 130;
        return preset >= 2 ? 420 : 180;
    }

    // 0 = steady, 1 = one pulse, 2 = breathing.
    static int glowMode(int preset, boolean motion, boolean enabled) {
        if (!motion || !enabled || preset <= 0) return 0;
        return preset >= 2 ? 2 : 1;
    }
}
