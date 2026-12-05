package com.google.android.exoplayer2.ext.av1;
final class Av1Library {
    private static final boolean AVAILABLE;
    static {
        boolean loaded = false;
        try { System.loadLibrary("shieldav1"); loaded = true; }
        catch (UnsatisfiedLinkError e) { android.util.Log.e("ShieldAV1", "Native decoder missing", e); }
        AVAILABLE = loaded;
    }
    static boolean isAvailable() { return AVAILABLE; }
}
