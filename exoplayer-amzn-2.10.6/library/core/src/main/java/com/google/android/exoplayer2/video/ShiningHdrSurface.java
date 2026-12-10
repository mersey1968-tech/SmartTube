/*
 * SPDX-License-Identifier: Apache-2.0
 * Experimental SDR to BT.2020/PQ surface processor.
 */
package com.google.android.exoplayer2.video;

import android.annotation.TargetApi;
import android.graphics.SurfaceTexture;
import android.opengl.EGL14;
import android.opengl.EGLExt;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;
import com.google.android.exoplayer2.C;
import com.google.android.exoplayer2.Format;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@TargetApi(24)
public final class ShiningHdrSurface {
  private static final String TAG = "ShiningHDR";
  private static final int EGL_GL_COLORSPACE_KHR = 0x309D;
  private static final int EGL_GL_COLORSPACE_BT2020_PQ_EXT = 0x3340;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_RX_EXT = 0x3341;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_RY_EXT = 0x3342;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_GX_EXT = 0x3343;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_GY_EXT = 0x3344;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_BX_EXT = 0x3345;
  private static final int EGL_SMPTE2086_DISPLAY_PRIMARY_BY_EXT = 0x3346;
  private static final int EGL_SMPTE2086_WHITE_POINT_X_EXT = 0x3347;
  private static final int EGL_SMPTE2086_WHITE_POINT_Y_EXT = 0x3348;
  private static final int EGL_SMPTE2086_MAX_LUMINANCE_EXT = 0x3349;
  private static final int EGL_SMPTE2086_MIN_LUMINANCE_EXT = 0x334A;

  // BT.1886-style display-referred SDR, Rec.709 to Rec.2020,
  // monotonic neutral-axis highlight expansion, and absolute ST 2084.
  // These are experimental parameters, not measured Shining mastering data.
  private static final String VS =
      "attribute vec2 a; varying vec2 uv; uniform mat4 m;" +
      "void main(){gl_Position=vec4(a,0.,1.);uv=(m*vec4(a*.5+.5,0.,1.)).xy;}";
  private static final String FS =
      "#extension GL_OES_EGL_image_external : require\n" +
      "precision highp float; varying vec2 uv; uniform samplerExternalOES t;" +
      "vec3 pq(vec3 n){vec3 p=pow(clamp(n/10000.,0.,1.),vec3(0.1593017578125));" +
      "return pow((0.8359375+18.8515625*p)/(1.+18.6875*p),vec3(78.84375));}" +
      "void main(){vec3 c=pow(clamp(texture2D(t,uv).rgb,0.,1.),vec3(2.4));" +
      "vec3 w=vec3(dot(c,vec3(.627404,.329283,.043313))," +
      "dot(c,vec3(.069097,.919540,.011362)),dot(c,vec3(.016391,.088013,.895595)));" +
      "float y=dot(w,vec3(.2627,.6780,.0593));" +
      "float gain=203.+147.*smoothstep(.65,1.,y);" +
      "gl_FragColor=vec4(pq(w*gain),1.);}";

  private final HandlerThread thread = new HandlerThread("ShiningHDR-GL");
  private final float[] transform = new float[16];
  private final int[] size = new int[2];
  private final FloatBuffer quad = ByteBuffer.allocateDirect(8*4)
      .order(ByteOrder.nativeOrder()).asFloatBuffer();
  private Handler handler;
  private android.content.Context appContext;
  private boolean firstFrame;
  private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
  private EGLContext context = EGL14.EGL_NO_CONTEXT;
  private EGLSurface window = EGL14.EGL_NO_SURFACE;
  private SurfaceTexture texture;
  private Surface input;
  private int program, tex, attr, matrix;
  private volatile boolean closing, failed;

  private static final String PREFS = "shining_hdr";
  private static final String ENABLED = "enabled";
  private static volatile String status = "Not tested";
  public static String status() { return status; }
  static void report(android.content.Context context, String message) {
    if (message.equals(status)) return;
    status = message;
    Log.i(TAG, message);
    new Handler(android.os.Looper.getMainLooper()).post(() ->
        android.widget.Toast.makeText(context.getApplicationContext(), message, android.widget.Toast.LENGTH_LONG).show());
  }
  public static boolean isEnabled(android.content.Context context) {
    return context.getApplicationContext().getSharedPreferences(PREFS, 0)
        .getBoolean(ENABLED, false);
  }
  public static void setEnabled(android.content.Context context, boolean enabled) {
    context.getApplicationContext().getSharedPreferences(PREFS, 0)
        .edit().putBoolean(ENABLED, enabled).apply();
    status = enabled ? "Waiting for SDR decoder" : "Off — native playback";
  }
  public static boolean shield() {
    return Build.VERSION.SDK_INT >= 24 && "NVIDIA".equalsIgnoreCase(Build.MANUFACTURER)
        && (Build.MODEL.toLowerCase(java.util.Locale.US).contains("shield")
            || Build.DEVICE.toLowerCase(java.util.Locale.US).contains("darcy")
            || Build.DEVICE.toLowerCase(java.util.Locale.US).contains("foster")
            || Build.DEVICE.toLowerCase(java.util.Locale.US).contains("mdarcy"));
  }

  static boolean eligible(Format f) {
    if (!shield() || f == null || f.drmInitData != null) return false;
    String mime = f.sampleMimeType;
    if (!"video/avc".equals(mime) && !"video/x-vnd.on2.vp9".equals(mime)) return false;
    ColorInfo ci = f.colorInfo;
    if (ci != null && (ci.hdrStaticInfo != null || ci.colorSpace == C.COLOR_SPACE_BT2020
        || (ci.colorTransfer != C.COLOR_TRANSFER_SDR && ci.colorTransfer != Format.NO_VALUE))) return false;
    // VP9 profile 2/3 and YouTube HDR itags: do not reinterpret as SDR.
    String codec = f.codecs;
    if (codec != null && (codec.startsWith("vp09.02") || codec.startsWith("vp09.03")
        || codec.startsWith("vp9.2") || codec.startsWith("vp9.3"))) return false;
    if (f.id != null) {
      try {
        int id = Integer.parseInt(f.id);
        if ((id >= 330 && id <= 337) || (id >= 694 && id <= 701)) return false;
      } catch (NumberFormatException ignored) {}
    }
    return true;
  }

  static ShiningHdrSurface create(android.content.Context ctx, Surface output, int width, int height) {
    ShiningHdrSurface s = new ShiningHdrSurface();
    s.appContext = ctx.getApplicationContext();
    s.thread.start();
    s.handler = new Handler(s.thread.getLooper());
    CountDownLatch ready = new CountDownLatch(1);
    s.handler.post(() -> {
      try { s.init(output, width, height); }
      catch (RuntimeException e) {
        s.failed = true;
        Log.w(TAG, "PQ initialization failed; using native SDR", e);
        report(s.appContext, "HDR fallback: " + e.getMessage());
        s.destroy();
      } finally { ready.countDown(); }
    });
    try {
      if (!ready.await(2, TimeUnit.SECONDS) || s.failed || s.input == null) {
        if (!s.failed) report(s.appContext, "HDR fallback: EGL startup timed out");
        s.release();
        return null;
      }
      return s;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      s.release();
      return null;
    }
  }

  Surface input() { return input; }
  boolean failed() { return failed; }

  private void init(Surface output, int width, int height) {
    quad.put(new float[]{-1,-1, 1,-1, -1,1, 1,1}).position(0);
    display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
    require(display != EGL14.EGL_NO_DISPLAY, "display");
    require(EGL14.eglInitialize(display, new int[2],0,new int[2],0), "initialize");
    String ext = EGL14.eglQueryString(display,EGL14.EGL_EXTENSIONS);
    require(ext != null && ext.contains("EGL_EXT_gl_colorspace_bt2020_pq"), "PQ colorspace unavailable");
    require(ext.contains("EGL_EXT_pixel_format_float"), "FP16 EGL unsupported");
    // Match the original Reflite GLES3 floating-point PQ surface configuration.
    int[] cfg = {0x3040,0x40,0x3033,4,0x3339,0x333B,
        EGL14.EGL_RED_SIZE,16,EGL14.EGL_GREEN_SIZE,16,EGL14.EGL_BLUE_SIZE,16,
        EGL14.EGL_ALPHA_SIZE,16,EGL14.EGL_NONE};
    int[] count = new int[1];
    require(EGL14.eglChooseConfig(display,cfg,0,null,0,0,count,0) && count[0]>0,"FP16 config");
    EGLConfig[] configs = new EGLConfig[count[0]];
    require(EGL14.eglChooseConfig(display,cfg,0,configs,0,configs.length,count,0),"FP16 query");
    EGLConfig selected = null;
    int[] bits = new int[1];
    for (int i=0;i<count[0];i++) {
      if(EGL14.eglGetConfigAttrib(display,configs[i],0x3339,bits,0) && bits[0]==0x333B) {
        selected=configs[i]; break;
      }
    }
    require(selected!=null,"FP16 component type");
    context = EGL14.eglCreateContext(display,selected,EGL14.EGL_NO_CONTEXT,
        new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE},0);
    require(context != EGL14.EGL_NO_CONTEXT,"context");
    window = EGL14.eglCreateWindowSurface(display,selected,output,
        new int[]{EGL_GL_COLORSPACE_KHR,EGL_GL_COLORSPACE_BT2020_PQ_EXT,EGL14.EGL_NONE},0);
    require(window != EGL14.EGL_NO_SURFACE,"PQ window");
    require(EGL14.eglMakeCurrent(display,window,window,context),"make current");
    // No fake HDR fallback: never put PQ values on an untagged SDR surface.
    if (ext.contains("EGL_EXT_surface_SMPTE2086_metadata")) {
      int[] keys={EGL_SMPTE2086_DISPLAY_PRIMARY_RX_EXT,EGL_SMPTE2086_DISPLAY_PRIMARY_RY_EXT,
          EGL_SMPTE2086_DISPLAY_PRIMARY_GX_EXT,EGL_SMPTE2086_DISPLAY_PRIMARY_GY_EXT,
          EGL_SMPTE2086_DISPLAY_PRIMARY_BX_EXT,EGL_SMPTE2086_DISPLAY_PRIMARY_BY_EXT,
          EGL_SMPTE2086_WHITE_POINT_X_EXT,EGL_SMPTE2086_WHITE_POINT_Y_EXT,
          EGL_SMPTE2086_MAX_LUMINANCE_EXT,EGL_SMPTE2086_MIN_LUMINANCE_EXT};
      int[] values={35400,14600,8500,39850,6550,2300,15635,16450,17500000,5};
      for(int i=0;i<keys.length;i++) EGL14.eglSurfaceAttrib(display,window,keys[i],values[i]);
    }
    EGL14.eglSwapInterval(display,1);
    int v=shader(GLES20.GL_VERTEX_SHADER,VS), f=shader(GLES20.GL_FRAGMENT_SHADER,FS);
    program=GLES20.glCreateProgram();
    GLES20.glAttachShader(program,v); GLES20.glAttachShader(program,f); GLES20.glLinkProgram(program);
    GLES20.glDeleteShader(v); GLES20.glDeleteShader(f);
    GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,count,0);
    require(count[0]==1,"link: "+GLES20.glGetProgramInfoLog(program));
    attr=GLES20.glGetAttribLocation(program,"a"); matrix=GLES20.glGetUniformLocation(program,"m");
    GLES20.glGenTextures(1,count,0); tex=count[0];
    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
    GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
    GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
    GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
    GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
    texture=new SurfaceTexture(tex);
    texture.setDefaultBufferSize(Math.max(1,width),Math.max(1,height));
    texture.setOnFrameAvailableListener(ignored -> draw(),handler);
    input=new Surface(texture);
    Log.i(TAG,"FP16 BT2020/PQ surface initialized");
  }

  private static int shader(int type,String source) {
    int s=GLES20.glCreateShader(type); GLES20.glShaderSource(s,source); GLES20.glCompileShader(s);
    int[] ok=new int[1]; GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);
    require(ok[0]==1,"shader: "+GLES20.glGetShaderInfoLog(s));
    return s;
  }

  private void draw() {
    if (closing || failed || texture==null) return;
    try {
      texture.updateTexImage();
      texture.getTransformMatrix(transform);
      EGL14.eglQuerySurface(display,window,EGL14.EGL_WIDTH,size,0);
      EGL14.eglQuerySurface(display,window,EGL14.EGL_HEIGHT,size,1);
      GLES20.glViewport(0,0,size[0],size[1]);
      GLES20.glUseProgram(program);
      GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
      GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
      GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"t"),0);
      GLES20.glUniformMatrix4fv(matrix,1,false,transform,0);
      GLES20.glEnableVertexAttribArray(attr);
      quad.position(0); GLES20.glVertexAttribPointer(attr,2,GLES20.GL_FLOAT,false,0,quad);
      GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
      GLES20.glDisableVertexAttribArray(attr);
      require(GLES20.glGetError()==GLES20.GL_NO_ERROR,"draw");
      // MediaCodec timed-release timestamp is monotonic. Preserve it, but
      // never forward a media-relative PTS or a timestamp far in the future.
      long ts=texture.getTimestamp(), now=System.nanoTime();
      if (ts>0 && Math.abs(ts-now)<1000000000L) EGLExt.eglPresentationTimeANDROID(display,window,Math.max(ts,now));
      require(EGL14.eglSwapBuffers(display,window),"swap");
      if (!firstFrame) { firstFrame = true; report(appContext, "HDR: FP16 PQ frame submitted"); }
    } catch (RuntimeException e) {
      failed=true;
      Log.e(TAG,"PQ rendering failed",e);
      report(appContext,"HDR fallback: " + e.getMessage());
    }
  }

  void release() {
    closing=true;
    if(handler==null) return;
    CountDownLatch done=new CountDownLatch(1);
    handler.post(() -> {try {destroy();} finally {done.countDown();thread.quitSafely();}});
    try {done.await(2,TimeUnit.SECONDS);} catch(InterruptedException e){Thread.currentThread().interrupt();}
  }

  private void destroy() {
    if(input!=null){input.release();input=null;}
    if(texture!=null){texture.release();texture=null;}
    if(display!=EGL14.EGL_NO_DISPLAY){
      if(program!=0) GLES20.glDeleteProgram(program);
      if(tex!=0) GLES20.glDeleteTextures(1,new int[]{tex},0);
      EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
      if(window!=EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display,window);
      if(context!=EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display,context);
      EGL14.eglReleaseThread(); EGL14.eglTerminate(display);
      display=EGL14.EGL_NO_DISPLAY;window=EGL14.EGL_NO_SURFACE;context=EGL14.EGL_NO_CONTEXT;
    }
  }

  private static void require(boolean ok,String what) {
    if(!ok) throw new IllegalStateException(what+" EGL=0x"+Integer.toHexString(EGL14.eglGetError()));
  }
}
