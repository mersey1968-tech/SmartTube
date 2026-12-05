package com.google.android.exoplayer2.ext.av1;
import android.view.Surface;
import androidx.annotation.Nullable;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.decoder.SimpleDecoder;
import com.google.android.exoplayer2.drm.ExoMediaCrypto;
import java.nio.ByteBuffer;
final class Av1Decoder extends SimpleDecoder<Av1InputBuffer, Av1OutputBuffer, Av1DecoderException> {
    static final int OUTPUT_MODE_NONE=-1, OUTPUT_MODE_YUV=0, OUTPUT_MODE_SURFACE_YUV=1;
    private final long ctx;
    private volatile int mode=OUTPUT_MODE_NONE;
    Av1Decoder(int in, int out, int initial, ExoMediaCrypto crypto, boolean noLoop, boolean row, int threads) throws Av1DecoderException {
        super(new Av1InputBuffer[in], new Av1OutputBuffer[out]);
        ctx = Av1Library.isAvailable() && crypto == null ? open(Math.max(1, Math.min(4, threads))) : 0;
        if (ctx == 0) { super.release(); throw new Av1DecoderException("Cannot initialize dav1d"); }
        setInitialInputBufferSize(initial);
    }
    @Override public String getName() { return "dav1d ARM64 HDR"; }
    void setOutputMode(int m) { mode=m; }
    @Override protected Av1InputBuffer createInputBuffer() { return new Av1InputBuffer(); }
    @Override protected Av1OutputBuffer createOutputBuffer() { return new Av1OutputBuffer(this); }
    @Override protected Av1DecoderException createUnexpectedDecodeException(Throwable e) { return new Av1DecoderException("AV1 decode error",e); }
    @Override @Nullable protected Av1DecoderException decode(Av1InputBuffer in, Av1OutputBuffer out, boolean reset) {
        if (in.isEncrypted()) return new Av1DecoderException("Encrypted AV1 unsupported");
        out.init(in.timeUs, mode);
        out.colorInfo=in.colorInfo;
        int result=decodeNative(ctx,in.data,in.data.position(),in.data.remaining(),in.timeUs,reset,in.isDecodeOnly(),out);
        if(result==1) out.addFlag(C.BUFFER_FLAG_DECODE_ONLY);
        else if(result!=0) return new Av1DecoderException("dav1d frame error "+result);
        return null;
    }
    void renderToSurface(Av1OutputBuffer out, Surface surface) throws Av1DecoderException {
        if(!renderNative(ctx,surface,out.data,out.width,out.height,out.yuvStrides[0],out.yuvStrides[1],out.colorspace))
            throw new Av1DecoderException("10-bit BT.2020 PQ EGL output unavailable or failed");
    }
    @Override protected void releaseOutputBuffer(Av1OutputBuffer out) { super.releaseOutputBuffer(out); }
    @Override public void release() { super.release(); close(ctx); }
    private static native long open(int threads);
    private static native int decodeNative(long ctx, ByteBuffer data,int offset,int size,long pts,boolean reset,boolean discard,Av1OutputBuffer out);
    private static native boolean renderNative(long ctx,Surface surface,ByteBuffer data,int width,int height,int strideY,int strideUV,int range);
    private static native void close(long ctx);
}
