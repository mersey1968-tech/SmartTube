# SmartTube Shining HDR alpha 1

Shield ARM64 test, based on stock SmartTube 32.89. No AV1 changes.
Package: org.smarttube.shininghdr. The debug APK is not signed with the official SmartTube key.

The converter uses the existing MediaCodec hardware decoder with an EGL external texture, a single fragment pass and a 10-bit BT.2020/PQ window. It does not substitute a software decoder or fabricate HDR signaling if EGL rejects the requested colorspace. Original HDR, DRM, non-Shield devices and tunneled video bypass processing. For SDR conversion on Shield, disable tunneled playback if enabled. Hardware HDR signaling, cadence and color are unverified until tested on a device.

The new display-referred curve is provisional: 203-nit scale with neutral-axis highlight expansion to 350 nits. It is not the exact previously tested Reflite Shining shader. The external texture uses driver YUV-to-RGB conversion; this is not a native-YUV processing path.

Test 1080p SDR AVC/VP9, 720p50, 1080p60, 4K SDR and genuine HDR. Verify Sony HDR indication, normal colors, black level, seeking, video change, and frame cadence. Inspect logcat for ShiningHDR and verify native HDR remains unmodified.
