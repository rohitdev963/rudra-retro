package com.rudra.retro;

/** Private JNI bridge for the bundled libretro cores. */
final class RetroNativeBridge {
    static {
        System.loadLibrary("rudraretro");
    }

    static native double nativeStart(String corePath, String romPath, String systemDirectory, String saveDirectory,
            String[] optionKeys, String[] optionValues);
    static native void nativeSetCheats(String[] codes, boolean[] enabled);
    static native double nativeCurrentFps();
    static native int nativeAudioSampleRate();
    static native byte[] nativeReadMemoryCard();
    static native boolean nativeWriteMemoryCard(byte[] card);
    static native byte[] nativeReadSaveRam();
    static native boolean nativeWriteSaveRam(byte[] data);
    static native byte[] nativeReadSystemRam(int maxBytes);
    static native int nativeRunFrame(int playerOne, int playerTwo, android.graphics.Bitmap frame);
    static native void nativeSetAnalog(int port, int leftX, int leftY, int rightX, int rightY);
    static native void nativeSetPointer(boolean pressed, int x, int y);
    static native int nativeReadAudio(short[] samples);
    static native byte[] nativeSaveState();
    static native boolean nativeLoadState(byte[] state);
    static native void nativeSetMuted(boolean muted);
    static native void nativeSetAudioSuppressed(boolean suppressed);
    static native void nativeSetFastForward(boolean active);
    static native long nativeSerializeSize();
    static native void nativeFlushAudio();
    static native void nativeReleaseHwContext();
    static native void nativeStop();
    static native int nativeGetRotation();
    static native int nativeGetDiskCount();
    static native int nativeGetDiskIndex();
    static native boolean nativeSwapDisk(int index);

    private RetroNativeBridge() { }
}
