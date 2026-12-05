// Experimental AV1 PQ surface output. No SDR fallback.
#include <jni.h>
#include <android/native_window_jni.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <dav1d/dav1d.h>
#include <cerrno>
#include <cstring>
#include <cstdint>
#include <algorithm>
#ifndef EGL_GL_COLORSPACE_BT2020_PQ_EXT
#define EGL_GL_COLORSPACE_BT2020_PQ_EXT 0x3340
#endif
#define J(name) Java_com_google_android_exoplayer2_ext_av1_Av1Decoder_##name
struct State {
    Dav1dContext* decoder=nullptr;
    EGLDisplay display=EGL_NO_DISPLAY;
    EGLContext context=EGL_NO_CONTEXT;
    EGLSurface surface=EGL_NO_SURFACE;
    ANativeWindow* window=nullptr;
    GLuint program=0,tex[3]={},vao=0;
    int width=0,height=0;
};
static const char* vertex=R"(#version 300 es
out vec2 uv;
void main(){
 vec2 q=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));
 uv=vec2(q.x,1.0-q.y); gl_Position=vec4(q*2.0-1.0,0.0,1.0);
})";
static const char* fragment=R"(#version 300 es
precision highp float;
precision highp usampler2D;
in vec2 uv; out vec4 frag;
uniform usampler2D ytex,utex,vtex;
uniform int fullRange;
float sampleLinear(usampler2D t, vec2 coord){
 vec2 s=vec2(textureSize(t,0)); vec2 p=coord*s-0.5;
 ivec2 i=ivec2(floor(p)),hi=ivec2(s)-1;
 vec2 f=fract(p);
 float a=float(texelFetch(t,clamp(i,ivec2(0),hi),0).r);
 float b=float(texelFetch(t,clamp(i+ivec2(1,0),ivec2(0),hi),0).r);
 float c=float(texelFetch(t,clamp(i+ivec2(0,1),ivec2(0),hi),0).r);
 float d=float(texelFetch(t,clamp(i+ivec2(1,1),ivec2(0),hi),0).r);
 return mix(mix(a,b,f.x),mix(c,d,f.x),f.y);
}
void main(){
 float y=sampleLinear(ytex,uv);
 float u=sampleLinear(utex,uv)-512.0;
 float v=sampleLinear(vtex,uv)-512.0;
 if(fullRange==0){y=(y-64.0)/876.0;u/=896.0;v/=896.0;}
 else{y/=1023.0;u/=1023.0;v/=1023.0;}
 vec3 pq=vec3(y+1.4746*v,y-0.164553*u-0.571353*v,y+1.8814*u);
 frag=vec4(clamp(pq,0.0,1.0),1.0);
})";
static GLuint compile(GLenum type,const char* s){
 GLuint sh=glCreateShader(type);glShaderSource(sh,1,&s,nullptr);glCompileShader(sh);
 GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
 if(!ok){char log[512]={};glGetShaderInfoLog(sh,sizeof(log),nullptr,log);__android_log_print(ANDROID_LOG_ERROR,"ShieldAV1","Shader: %s",log);glDeleteShader(sh);return 0;}return sh;
}
static void clearEgl(State* s){
 if(s->display!=EGL_NO_DISPLAY){
  eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
  if(s->surface!=EGL_NO_SURFACE)eglDestroySurface(s->display,s->surface);
  if(s->context!=EGL_NO_CONTEXT)eglDestroyContext(s->display,s->context);
  eglTerminate(s->display);
 }
 if(s->window)ANativeWindow_release(s->window);
 s->window=nullptr;s->display=EGL_NO_DISPLAY;s->context=EGL_NO_CONTEXT;s->surface=EGL_NO_SURFACE;
 s->program=0;s->vao=0;memset(s->tex,0,sizeof(s->tex));s->width=s->height=0;
}
static bool setup(State* s, ANativeWindow* w){
 clearEgl(s);s->window=w;
 s->display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
 if(s->display==EGL_NO_DISPLAY||!eglInitialize(s->display,nullptr,nullptr))return false;
 const char* ext=eglQueryString(s->display,EGL_EXTENSIONS);
 if(!ext||!strstr(ext,"EGL_EXT_gl_colorspace_bt2020_pq"))return false;
 const EGLint cfg[]={EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,0x40,EGL_RED_SIZE,10,EGL_GREEN_SIZE,10,EGL_BLUE_SIZE,10,EGL_ALPHA_SIZE,2,EGL_NONE};
 EGLConfig config;EGLint count=0,r=0,g=0,b=0;
 if(!eglChooseConfig(s->display,cfg,&config,1,&count)||!count)return false;
 eglGetConfigAttrib(s->display,config,EGL_RED_SIZE,&r);eglGetConfigAttrib(s->display,config,EGL_GREEN_SIZE,&g);eglGetConfigAttrib(s->display,config,EGL_BLUE_SIZE,&b);
 if(r!=10||g!=10||b!=10)return false;
 if(!eglBindAPI(EGL_OPENGL_ES_API))return false;
 const EGLint ca[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
 s->context=eglCreateContext(s->display,config,EGL_NO_CONTEXT,ca);
 if(s->context==EGL_NO_CONTEXT)return false;
 const EGLint sa[]={EGL_GL_COLORSPACE_KHR,EGL_GL_COLORSPACE_BT2020_PQ_EXT,EGL_NONE};
 s->surface=eglCreateWindowSurface(s->display,config,w,sa);
 if(s->surface==EGL_NO_SURFACE||!eglMakeCurrent(s->display,s->surface,s->surface,s->context))return false;
 EGLint cs=0;if(!eglQuerySurface(s->display,s->surface,EGL_GL_COLORSPACE_KHR,&cs)||cs!=EGL_GL_COLORSPACE_BT2020_PQ_EXT)return false;
 GLuint vs=compile(GL_VERTEX_SHADER,vertex),fs=compile(GL_FRAGMENT_SHADER,fragment);
 if(!vs||!fs)return false;
 s->program=glCreateProgram();glAttachShader(s->program,vs);glAttachShader(s->program,fs);glLinkProgram(s->program);glDeleteShader(vs);glDeleteShader(fs);
 GLint linked=0;glGetProgramiv(s->program,GL_LINK_STATUS,&linked);if(!linked)return false;
 glGenVertexArrays(1,&s->vao);glGenTextures(3,s->tex);
 eglSwapInterval(s->display,1);
 __android_log_print(ANDROID_LOG_INFO,"ShieldAV1","RGB10 EGL BT.2020 PQ surface created");
 return true;
}
extern "C" JNIEXPORT jlong JNICALL J(open)(JNIEnv*,jclass,jint threads){
 State* s=new State();Dav1dSettings set;dav1d_default_settings(&set);
 set.n_threads=threads;set.max_frame_delay=1;
 if(dav1d_open(&s->decoder,&set)<0){delete s;return 0;}return reinterpret_cast<jlong>(s);
}
extern "C" JNIEXPORT jint JNICALL J(decodeNative)(JNIEnv* e,jclass,jlong ptr,jobject input,jint offset,jint size,jlong pts,jboolean reset,jboolean discard,jobject out){
 State* s=reinterpret_cast<State*>(ptr);
 if(reset)dav1d_flush(s->decoder);
 uint8_t* src=static_cast<uint8_t*>(e->GetDirectBufferAddress(input));
 if(!src||offset<0||size<0||static_cast<jlong>(offset)+size>e->GetDirectBufferCapacity(input))return -10;
 Dav1dData data{};uint8_t* dst=dav1d_data_create(&data,size);if(!dst)return -11;
 memcpy(dst,src+offset,size);data.m.timestamp=pts;
 Dav1dPicture p{};int have=0;int err=0;
 while(data.sz){
  int r=dav1d_send_data(s->decoder,&data);
  if(r<0&&r!=DAV1D_ERR(EAGAIN)){err=r;break;}
  Dav1dPicture next{};int q=dav1d_get_picture(s->decoder,&next);
  if(q==0){if(have)dav1d_picture_unref(&p);p=next;have=1;}
  else if(q!=DAV1D_ERR(EAGAIN)){err=q;break;}
  if(r==DAV1D_ERR(EAGAIN)&&q==DAV1D_ERR(EAGAIN)){err=-12;break;}
 }
 dav1d_data_unref(&data);
 if(err){if(have)dav1d_picture_unref(&p);return err;}
 if(!have)return 1;
 if(discard){dav1d_picture_unref(&p);return 1;}
 if(p.p.bpc!=10||p.p.layout!=DAV1D_PIXEL_LAYOUT_I420||!p.seq_hdr||
    p.seq_hdr->pri!=9||p.seq_hdr->trc!=16||p.seq_hdr->mtrx!=9){dav1d_picture_unref(&p);return -13;}
 int w=p.p.w,h=p.p.h,cw=(w+1)/2,ch=(h+1)/2;
 if(w<1||h<1||w>1920||h>1080){dav1d_picture_unref(&p);return -14;}
 jclass cl=e->GetObjectClass(out);
 jmethodID init=e->GetMethodID(cl,"initForYuvFrame","(IIIII)Z");
 if(!init||!e->CallBooleanMethod(out,init,w,h,w*2,cw*2,p.seq_hdr->color_range)){dav1d_picture_unref(&p);return -15;}
 jfieldID dataId=e->GetFieldID(cl,"data","Ljava/nio/ByteBuffer;");
 jfieldID timeId=e->GetFieldID(cl,"timeUs","J");
 jobject buffer=e->GetObjectField(out,dataId);
 uint8_t* d=static_cast<uint8_t*>(e->GetDirectBufferAddress(buffer));
 if(!d){dav1d_picture_unref(&p);return -16;}
 for(int plane=0;plane<3;plane++){
  int rows=plane?ch:h,bytes=(plane?cw:w)*2;
  const uint8_t* srcp=static_cast<const uint8_t*>(p.data[plane]);
  for(int y=0;y<rows;y++){memcpy(d,srcp+y*p.stride[plane?1:0],bytes);d+=bytes;}
 }
 e->SetLongField(out,timeId,p.m.timestamp);
 dav1d_picture_unref(&p);return 0;
}
extern "C" JNIEXPORT jboolean JNICALL J(renderNative)(JNIEnv* e,jclass,jlong ptr,jobject surf,jobject data,jint w,jint h,jint sy,jint suv,jint range){
 State* s=reinterpret_cast<State*>(ptr);ANativeWindow* win=ANativeWindow_fromSurface(e,surf);
 if(!win)return JNI_FALSE;
 if(win!=s->window||s->surface==EGL_NO_SURFACE||s->program==0){if(!setup(s,win)){clearEgl(s);return JNI_FALSE;}}
 else{ANativeWindow_release(win);if(!eglMakeCurrent(s->display,s->surface,s->surface,s->context))return JNI_FALSE;}
 auto* src=static_cast<uint8_t*>(e->GetDirectBufferAddress(data));if(!src)return JNI_FALSE;
 int cw=(w+1)/2,ch=(h+1)/2;
 glPixelStorei(GL_UNPACK_ALIGNMENT,1);glUseProgram(s->program);glBindVertexArray(s->vao);
 const char* names[]={"ytex","utex","vtex"};
 for(int i=0;i<3;i++){
  int pw=i?cw:w,ph=i?ch:h,stride=i?suv:sy;
  glActiveTexture(GL_TEXTURE0+i);glBindTexture(GL_TEXTURE_2D,s->tex[i]);
  glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
  glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
  glPixelStorei(GL_UNPACK_ROW_LENGTH,stride/2);
  if(s->width!=w||s->height!=h)glTexImage2D(GL_TEXTURE_2D,0,GL_R16UI,pw,ph,0,GL_RED_INTEGER,GL_UNSIGNED_SHORT,src);
  else glTexSubImage2D(GL_TEXTURE_2D,0,0,0,pw,ph,GL_RED_INTEGER,GL_UNSIGNED_SHORT,src);
  glUniform1i(glGetUniformLocation(s->program,names[i]),i);
  src+=stride*ph;
 }
 s->width=w;s->height=h;glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
 glUniform1i(glGetUniformLocation(s->program,"fullRange"),range);
 EGLint sw=0,sh=0;eglQuerySurface(s->display,s->surface,EGL_WIDTH,&sw);eglQuerySurface(s->display,s->surface,EGL_HEIGHT,&sh);
 glViewport(0,0,sw,sh);glDrawArrays(GL_TRIANGLES,0,3);
 bool ok=glGetError()==GL_NO_ERROR&&eglSwapBuffers(s->display,s->surface);
 eglMakeCurrent(s->display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
 return ok?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL J(close)(JNIEnv*,jclass,jlong ptr){
 State* s=reinterpret_cast<State*>(ptr);if(!s)return;
 clearEgl(s);dav1d_close(&s->decoder);delete s;
}
