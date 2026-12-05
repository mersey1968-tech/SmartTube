package com.google.android.exoplayer2;

import com.google.android.exoplayer2.source.SampleStream;
import com.google.android.exoplayer2.util.MediaClock;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** One logical video renderer preserves SmartTube's video/audio/text indexes. */
public final class SwitchingVideoRenderer implements Renderer, RendererCapabilities {
    private final Renderer hardware, software;
    private Renderer active;
    private RendererConfiguration configuration;
    private long positionUs;
    private float rate = 1f;
    private final Map<Integer,Object> messages = new LinkedHashMap<>();

    public SwitchingVideoRenderer(Renderer hardware, Renderer software) {
        this.hardware = hardware; this.software = software; active = hardware;
    }
    private boolean usesSoftware(Format format) throws ExoPlaybackException {
        return (software.getCapabilities().supportsFormat(format) & FORMAT_SUPPORT_MASK) == FORMAT_HANDLED;
    }
    private Renderer choose(Format[] formats) throws ExoPlaybackException {
        if (formats.length == 0) return hardware;
        for (Format f : formats) if (!usesSoftware(f)) return hardware;
        return software;
    }
    @Override public int getTrackType() { return C.TRACK_TYPE_VIDEO; }
    @Override public RendererCapabilities getCapabilities() { return this; }
    @Override public int supportsFormat(Format format) throws ExoPlaybackException {
        if (usesSoftware(format)) return FORMAT_HANDLED | ADAPTIVE_NOT_SUPPORTED;
        return hardware.getCapabilities().supportsFormat(format);
    }
    @Override public int supportsMixedMimeTypeAdaptation() { return ADAPTIVE_NOT_SUPPORTED; }
    @Override public void setIndex(int index) { hardware.setIndex(index); software.setIndex(index); }
    @Override public MediaClock getMediaClock() { return active.getMediaClock(); }
    @Override public int getState() { return active.getState(); }
    @Override public void enable(RendererConfiguration config, Format[] formats, SampleStream stream,
        long position, boolean joining, long offset) throws ExoPlaybackException {
        configuration = config; positionUs = position; active = choose(formats);
        replayMessages(active);
        active.enable(config, formats, stream, position, joining, offset);
        active.setOperatingRate(rate);
    }
    private void replayMessages(Renderer target) throws ExoPlaybackException {
        for (Map.Entry<Integer,Object> m : messages.entrySet()) target.handleMessage(m.getKey(),m.getValue());
    }
    @Override public void start() throws ExoPlaybackException { active.start(); }
    @Override public void replaceStream(Format[] formats, SampleStream stream, long offset) throws ExoPlaybackException {
        Renderer next = choose(formats);
        if (next == active) { active.replaceStream(formats,stream,offset); return; }
        boolean started = active.getState() == STATE_STARTED;
        if (started) active.stop();
        active.disable();
        active.reset();
        active = next;
        replayMessages(active);
        active.enable(configuration, formats, stream, positionUs, false, offset);
        active.setOperatingRate(rate);
        if(started) active.start();
    }
    @Override public SampleStream getStream() { return active.getStream(); }
    @Override public boolean hasReadStreamToEnd() { return active.hasReadStreamToEnd(); }
    @Override public long getReadingPositionUs() { return active.getReadingPositionUs(); }
    @Override public void setCurrentStreamFinal() { active.setCurrentStreamFinal(); }
    @Override public boolean isCurrentStreamFinal() { return active.isCurrentStreamFinal(); }
    @Override public void maybeThrowStreamError() throws IOException { active.maybeThrowStreamError(); }
    @Override public void resetPosition(long position) throws ExoPlaybackException { positionUs=position; active.resetPosition(position); }
    @Override public void setOperatingRate(float r) throws ExoPlaybackException { rate=r; active.setOperatingRate(r); }
    @Override public void render(long position,long elapsed) throws ExoPlaybackException { positionUs=position; active.render(position,elapsed); }
    @Override public boolean isReady() { return active.isReady(); }
    @Override public boolean isEnded() { return active.isEnded(); }
    @Override public void stop() throws ExoPlaybackException { active.stop(); }
    @Override public void disable() { active.disable(); }
    @Override public void reset() { hardware.reset(); software.reset(); }
    @Override public void handleMessage(int type,Object message) throws ExoPlaybackException {
        messages.put(type,message);
        active.handleMessage(type,message);
    }
}
