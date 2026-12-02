package github.ryf5584.wxruntime.core;

public final class WadGate {
    public static native String gS(byte[] core, byte[] guard, String directory, int version);
    public static native void gScrub(String path);
}
