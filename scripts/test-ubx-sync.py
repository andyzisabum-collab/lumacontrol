#!/usr/bin/env python3
"""
Zero-dependency JVM unit test runner for UbxPlayer action planning and dance-to-music sync.

Compiles the real UbxPlayer/UbxParser/UbxFile/VoiceStream/WalkSession/GaitProgram/GaitWalker/
ImprovedGaitWalker sources alongside lightweight Android SDK stubs in a temporary directory
and runs UbxSyncTest. Non-zero exit = failure.

Usage: python3 scripts/test-ubx-sync.py
"""
import pathlib
import shutil
import subprocess
import sys
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]

STUBS = {
    "android/util/Log.java": """
package android.util;
public final class Log {
    public static int d(String t, String m) { return 0; }
    public static int i(String t, String m) { return 0; }
    public static int w(String t, String m) { return 0; }
    public static int w(String t, String m, Throwable e) { return 0; }
    public static int e(String t, String m) { return 0; }
    public static int e(String t, String m, Throwable e) { return 0; }
}
""",
    "android/media/AudioManager.java": """
package android.media;
public final class AudioManager {
    public static final int STREAM_MUSIC = 3;
}
""",
    "android/media/AudioFormat.java": """
package android.media;
public final class AudioFormat {
    public static final int CHANNEL_OUT_MONO = 4;
    public static final int CHANNEL_OUT_STEREO = 12;
    public static final int ENCODING_PCM_16BIT = 2;
}
""",
    "android/media/AudioTrack.java": """
package android.media;
public class AudioTrack {
    public static final int MODE_STREAM = 1;
    public static final int STATE_INITIALIZED = 1;
    public AudioTrack(int s, int r, int c, int e, int b, int m) {}
    public static int getMinBufferSize(int r, int c, int e) { return 4096; }
    public int getState() { return STATE_INITIALIZED; }
    public int getAudioSessionId() { return 0; }
    public int getPlaybackHeadPosition() { return 0; }
    public void play() {}
    public int write(byte[] buf, int off, int len) { return len; }
    public int write(short[] buf, int off, int len) { return len; }
    public void pause() {}
    public void flush() {}
    public void stop() {}
    public void release() {}
}
""",
    "android/media/MediaPlayer.java": """
package android.media;
public class MediaPlayer {
    public interface OnCompletionListener { void onCompletion(MediaPlayer mp); }
    public void setAudioStreamType(int t) {}
    public void setDataSource(String p) throws java.io.IOException {}
    public void setOnCompletionListener(OnCompletionListener l) {}
    public void prepare() throws java.io.IOException {}
    public void start() {}
    public void stop() {}
    public void release() {}
    public boolean isPlaying() { return false; }
    public int getCurrentPosition() { return 0; }
    public int getDuration() { return 0; }
    public int getAudioSessionId() { return 0; }
}
""",
    "android/media/MediaFormat.java": """
package android.media;
public class MediaFormat {
    public static final String KEY_MIME = "mime";
    public static final String KEY_SAMPLE_RATE = "sample-rate";
    public static final String KEY_CHANNEL_COUNT = "channel-count";
    public static final String KEY_DURATION = "durationUs";
    public String getString(String k) { return ""; }
    public boolean containsKey(String k) { return false; }
    public int getInteger(String k) { return 0; }
    public long getLong(String k) { return 0L; }
}
""",
    "android/media/MediaExtractor.java": """
package android.media;
import java.nio.ByteBuffer;
public class MediaExtractor {
    public void setDataSource(String p) throws java.io.IOException {}
    public int getTrackCount() { return 0; }
    public MediaFormat getTrackFormat(int i) { return new MediaFormat(); }
    public void selectTrack(int i) {}
    public int readSampleData(ByteBuffer b, int off) { return -1; }
    public long getSampleTime() { return 0L; }
    public boolean advance() { return false; }
    public void release() {}
}
""",
    "android/media/MediaCodec.java": """
package android.media;
import java.nio.ByteBuffer;
public class MediaCodec {
    public static final int BUFFER_FLAG_END_OF_STREAM = 4;
    public static final int INFO_OUTPUT_BUFFERS_CHANGED = -3;
    public static final int INFO_OUTPUT_FORMAT_CHANGED = -2;
    public static final int INFO_TRY_AGAIN_LATER = -1;
    public static class BufferInfo {
        public int offset;
        public int size;
        public long presentationTimeUs;
        public int flags;
    }
    public static MediaCodec createDecoderByType(String mime) throws java.io.IOException { return new MediaCodec(); }
    public void configure(MediaFormat f, Object s, Object c, int flags) {}
    public void start() {}
    public ByteBuffer[] getInputBuffers() { return new ByteBuffer[0]; }
    public ByteBuffer[] getOutputBuffers() { return new ByteBuffer[0]; }
    public int dequeueInputBuffer(long t) { return -1; }
    public void queueInputBuffer(int i, int o, int s, long pts, int f) {}
    public int dequeueOutputBuffer(BufferInfo info, long t) { return -1; }
    public MediaFormat getOutputFormat() { return new MediaFormat(); }
    public void releaseOutputBuffer(int i, boolean r) {}
    public void stop() {}
    public void release() {}
}
""",
    "android/media/MediaMetadataRetriever.java": """
package android.media;
public class MediaMetadataRetriever {
    public static final int METADATA_KEY_DURATION = 9;
    public void setDataSource(String p) {}
    public String extractMetadata(int k) { return null; }
    public void release() {}
}
""",
    "com/ubtechinc/alpha/hardware/DirectChestController.java": """
package com.ubtechinc.alpha.hardware;
public class DirectChestController {
    public static void claimExternalMotion(long durationMs) {}
    public static boolean isExternalMotionActive() { return false; }
    public static long remainingIdleSettleMs() { return 0L; }
    public boolean isAvailable() { return true; }
    public boolean playAllServos(int[] angles, short timeMs) { return true; }
    public void setQuietTx(boolean q) {}
}
""",
}


def main() -> int:
    javac = shutil.which("javac")
    java = shutil.which("java")
    if not javac or not java:
        raise SystemExit("javac/java not found on PATH")

    base = ROOT / "sdk-module" / "hardware-direct" / "src"
    hw = base / "main" / "java" / "com" / "ubtechinc" / "alpha" / "hardware"
    ubx = hw / "ubx"
    test = base / "test" / "java" / "com" / "ubtechinc" / "alpha" / "hardware" / "ubx" / "UbxSyncTest.java"

    sources = [
        hw / "MotionLock.java",
        hw / "ServoPoseTracker.java",
        ubx / "WalkSession.java",
        ubx / "GaitProgram.java",
        ubx / "GaitWalker.java",
        ubx / "ImprovedGaitWalker.java",
        ubx / "UbxFile.java",
        ubx / "UbxParser.java",
        ubx / "VoiceStream.java",
        ubx / "UbxPlayer.java",
        test,
    ]
    for f in sources:
        assert f.exists(), f"Missing source: {f}"

    tmp = pathlib.Path(tempfile.mkdtemp(prefix="ubx-sync-test-"))
    try:
        stub_dir = tmp / "stubs"
        out_dir = tmp / "classes"
        out_dir.mkdir(parents=True, exist_ok=True)
        stub_files = []
        for rel, body in STUBS.items():
            p = stub_dir / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body.strip() + "\n", encoding="utf-8")
            stub_files.append(p)

        cmd = [javac, "-encoding", "UTF-8", "-nowarn", "-d", str(out_dir)] + [str(f) for f in stub_files + sources]
        r = subprocess.run(cmd, capture_output=True, text=True)
        if r.returncode != 0:
            print(r.stdout)
            print(r.stderr, file=sys.stderr)
            raise SystemExit("Compilation failed")

        run = subprocess.run(
            [java, "-cp", str(out_dir), "com.ubtechinc.alpha.hardware.ubx.UbxSyncTest"],
            capture_output=True, text=True,
        )
        print(run.stdout, end="")
        if run.stderr:
            print(run.stderr, end="", file=sys.stderr)
        print("PASS" if run.returncode == 0 else "FAIL")
        return run.returncode
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
