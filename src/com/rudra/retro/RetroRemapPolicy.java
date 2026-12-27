package com.rudra.retro;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.KeyEvent;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Per-platform physical controller button remapping persisted in detox_retro preferences. */
final class RetroRemapPolicy {
    static final class Action {
        final int retroId;
        final String label;

        Action(int retroId, String label) {
            this.retroId = retroId;
            this.label = label;
        }
    }

    private static final String PREFS = "detox_retro";
    private static final String KEY_PREFIX = "remap_";

    private RetroRemapPolicy() {}

    static List<Action> actionsForPlatform(String platform) {
        List<Action> list = new ArrayList<>();
        boolean ps = "PlayStation".equals(platform);
        boolean nes = "NES".equals(platform);
        boolean genesis = "Genesis".equals(platform) || "Sega CD".equals(platform);
        boolean arcade = RetroEmulators.isArcadePlatform(platform);
        boolean triggers = ps;
        boolean extended = triggers || "SNES".equals(platform)
                || "GBA".equals(platform) || genesis || arcade;
        if (nes) {
            list.add(new Action(0, "A (East)"));
            list.add(new Action(1, "B (South)"));
        } else if (genesis) {
            list.add(new Action(0, "B"));
            list.add(new Action(1, "C"));
            list.add(new Action(8, "A"));
            list.add(new Action(9, "Y"));
            list.add(new Action(10, "X"));
            list.add(new Action(11, "Z"));
        } else if (arcade) {
            list.add(new Action(0, "LK (Shot 1)"));
            list.add(new Action(1, "MK (Shot 2)"));
            list.add(new Action(8, "LP (Punch 1)"));
            list.add(new Action(9, "MP (Punch 2)"));
            list.add(new Action(10, "HP (Punch 3)"));
            list.add(new Action(11, "HK (Kick 3)"));
        } else {
            list.add(new Action(0, ps ? "Cross (South)" : "B (South)"));
            list.add(new Action(1, ps ? "Circle (East)" : "A (East)"));
            if (extended) {
                list.add(new Action(8, ps ? "Square (West)" : "Y (West)"));
                list.add(new Action(9, ps ? "Triangle (North)" : "X (North)"));
                list.add(new Action(10, "L1 / L"));
                list.add(new Action(11, "R1 / R"));
            }
            if (triggers) {
                list.add(new Action(12, "L2 / Z"));
                list.add(new Action(13, "R2"));
            }
        }
        list.add(new Action(2, arcade ? "Coin / Select" : "Select"));
        list.add(new Action(3, "Start"));
        return list;
    }

    static Map<Integer, Integer> loadKeyToRetroMap(Context context, String platform) {
        Map<Integer, Integer> map = new HashMap<>();
        if (context == null || platform == null) return map;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String raw = prefs.getString(KEY_PREFIX + platform, "");
        if (raw == null || raw.isEmpty()) return map;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                String k = it.next();
                int keyCode = Integer.parseInt(k);
                int retroId = obj.getInt(k);
                map.put(keyCode, retroId);
            }
        } catch (Exception ignored) { }
        return map;
    }

    static void setMapping(Context context, String platform, int retroId, int keyCode) {
        if (context == null || platform == null || !isRemappableKey(keyCode)) return;
        Map<Integer, Integer> map = loadKeyToRetroMap(context, platform);
        Iterator<Map.Entry<Integer, Integer>> it = map.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, Integer> e = it.next();
            if (e.getValue() == retroId || e.getKey() == keyCode) it.remove();
        }
        map.put(keyCode, retroId);
        save(context, platform, map);
    }

    private static boolean isRemappableKey(int keyCode) {
        if (keyCode <= 0) return false;
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_HOME:
            case KeyEvent.KEYCODE_APP_SWITCH:
            case KeyEvent.KEYCODE_POWER:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_MENU:
                return false;
            default:
                return true;
        }
    }

    static void clearMappings(Context context, String platform) {
        if (context == null || platform == null) return;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_PREFIX + platform).apply();
    }

    private static void save(Context context, String platform, Map<Integer, Integer> map) {
        JSONObject obj = new JSONObject();
        try {
            for (Map.Entry<Integer, Integer> e : map.entrySet()) {
                obj.put(String.valueOf(e.getKey()), e.getValue());
            }
        } catch (Exception ignored) { }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PREFIX + platform, obj.toString()).apply();
    }

    static int findMappedKeyForRetro(Map<Integer, Integer> customMap, int retroId) {
        if (customMap == null) return 0;
        for (Map.Entry<Integer, Integer> e : customMap.entrySet()) {
            if (e.getValue() == retroId) return e.getKey();
        }
        return 0;
    }

    static int resolveButton(String platform, int keyCode, boolean swapFaceButtons, Map<Integer, Integer> customMap) {
        if (customMap != null) {
            Integer mapped = customMap.get(keyCode);
            if (mapped != null) return mapped;
        }
        return defaultButton(platform, keyCode, swapFaceButtons);
    }

    static int defaultButton(String platform, int code, boolean swapFaceButtons) {
        boolean nes = "NES".equals(platform);
        boolean triggers = "PlayStation".equals(platform);
        boolean extended = triggers || "SNES".equals(platform)
                || "GBA".equals(platform) || "Genesis".equals(platform)
                || "Sega CD".equals(platform) || RetroEmulators.isArcadePlatform(platform);
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                return swapFaceButtons ? 1 : 0;
            case KeyEvent.KEYCODE_BUTTON_A:
            case KeyEvent.KEYCODE_BUTTON_1:
                return (nes ^ swapFaceButtons) ? 1 : 0;
            case KeyEvent.KEYCODE_BUTTON_B:
            case KeyEvent.KEYCODE_BUTTON_C:
            case KeyEvent.KEYCODE_BUTTON_2:
                return (nes ^ swapFaceButtons) ? 0 : 1;
            case KeyEvent.KEYCODE_BUTTON_X:
            case KeyEvent.KEYCODE_BUTTON_3:
                return extended ? (swapFaceButtons ? 9 : 8) : -1;
            case KeyEvent.KEYCODE_BUTTON_Y:
            case KeyEvent.KEYCODE_BUTTON_4:
                return extended ? (swapFaceButtons ? 8 : 9) : -1;
            case KeyEvent.KEYCODE_BUTTON_L1:
            case KeyEvent.KEYCODE_BUTTON_5:
                return extended ? 10 : -1;
            case KeyEvent.KEYCODE_BUTTON_R1:
            case KeyEvent.KEYCODE_BUTTON_Z:
            case KeyEvent.KEYCODE_BUTTON_6:
                return extended ? 11 : -1;
            case KeyEvent.KEYCODE_BUTTON_L2:
            case KeyEvent.KEYCODE_BUTTON_7:
                return triggers ? 12 : -1;
            case KeyEvent.KEYCODE_BUTTON_R2:
            case KeyEvent.KEYCODE_BUTTON_8:
                return triggers ? 13 : -1;
            case KeyEvent.KEYCODE_BUTTON_SELECT:
            case KeyEvent.KEYCODE_BUTTON_9:
                return 2;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_BUTTON_START:
            case KeyEvent.KEYCODE_BUTTON_10:
                return 3;
            case KeyEvent.KEYCODE_DPAD_UP:
                return 4;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return 5;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                return 6;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                return 7;
            default:
                return -1;
        }
    }

    static String keyLabel(int keyCode) {
        if (keyCode == 0) return "Default";
        String name = KeyEvent.keyCodeToString(keyCode);
        if (name.startsWith("KEYCODE_")) name = name.substring(8);
        return name.replace("BUTTON_", "").replace('_', ' ');
    }
}
