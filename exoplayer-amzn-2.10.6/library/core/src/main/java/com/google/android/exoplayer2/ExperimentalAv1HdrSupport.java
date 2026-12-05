package com.google.android.exoplayer2;

import com.google.android.exoplayer2.util.MimeTypes;
import com.google.android.exoplayer2.video.ColorInfo;

/** Shared capability predicate: player and track menu must agree. */
public final class ExperimentalAv1HdrSupport {
    private static final boolean AVAILABLE;
    static {
        boolean loaded = false;
        try { System.loadLibrary("shieldav1"); loaded = true; }
        catch (LinkageError e) { android.util.Log.w("ShieldAV1", "Decoder unavailable", e); }
        AVAILABLE = loaded;
    }
    private ExperimentalAv1HdrSupport() {}
    public static boolean isAvailable() { return AVAILABLE; }
    public static boolean supports(Format f) {
        if (!AVAILABLE || f == null || f.drmInitData != null ||
            !MimeTypes.VIDEO_AV1.equalsIgnoreCase(f.sampleMimeType) ||
            f.width > 1920 || f.height > 1080 || f.frameRate > 60.1f) return false;
        ColorInfo c = f.colorInfo;
        if (c != null && c.colorTransfer == C.COLOR_TRANSFER_HLG) return false;
        if (c != null && c.colorTransfer == C.COLOR_TRANSFER_ST2084 &&
            c.colorSpace == C.COLOR_SPACE_BT2020) return true;
        String codec = f.codecs;
        if (codec != null && codec.startsWith("av01.")) {
            String[] fields = codec.split("\\.");
            // AV1 codec string: av01.P.LLT.DD.M.CCC.cp.tc.mc.F
            if (fields.length >= 9) {
                return "10".equals(fields[3]) && "09".equals(fields[6]) &&
                    "16".equals(fields[7]) && "09".equals(fields[8]);
            }
            if (fields.length >= 4 && !"10".equals(fields[3])) return false;
        }
        // YouTube AV1 HDR itags; metadata may be missing in the generated MPD.
        // Native decoder independently verifies 10-bit BT.2020 PQ before display.
        try {
            int itag = Integer.parseInt(f.id);
            return itag >= 694 && itag <= 701;
        } catch (NumberFormatException e) { return false; }
    }
}
