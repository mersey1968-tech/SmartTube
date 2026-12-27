# Modern TV Home feed experiment

Base: SmartTube Shining HDR alpha4 (`bc3a4598e42e2c7097f4c458366e42b0fe4383e7`). MediaServiceCore stays pinned at `87efb0a6f763fa60caf8ee9db11c98b486608305`.

- Home uses the modern TV client and preserves returned row order. Home-only content hiding preferences (including Shorts, watched/upcoming videos and mixes) are deliberately bypassed for this comparison. Other sections and account selection are unchanged.
- Repeated continuation keys and duplicate content pages stop pagination; Home loads at most 50 pages per refresh. No changes to streaming, audio, HDR, rendering or decoder code. The existing parser and supported video item types remain in use.
- This is not guaranteed to reproduce the signed-in official app feed exactly; YouTube ranks per device/client/session and may return different experiments. Compare the first Home rows against the official Shield YouTube app under the same account/profile, then test playback.

For a local build, start with a clean recursive checkout, confirm the MediaServiceCore HEAD, and run:

```sh
git -C MediaServiceCore apply --check ../experimental/official-home/MediaServiceCore.patch
git -C MediaServiceCore apply ../experimental/official-home/MediaServiceCore.patch
./gradlew :smarttubetv:assembleStbetaDebug --no-daemon
```

CI applies the patch before Gradle. The working `shining-sdr-hdr` branch remains unchanged.
