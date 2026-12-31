package com.tinydroid.alas;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;

public final class BridgeTest {
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void main(String[] args) throws Exception {
        try (java.net.ServerSocket busy = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            int chosen = AlasAdb.availablePort(busy.getLocalPort());
            check(chosen > 0 && chosen != busy.getLocalPort(), "busy port");
            check(AlasAdb.availablePort(chosen) == chosen, "reuse available port");
        }
        check(AlasAdb.managedSerial("127.0.0.1:5566", ""), "migrate default");
        check(AlasAdb.managedSerial("127.0.0.1:32010", "127.0.0.1:32010"), "migrate previous");
        check(!AlasAdb.managedSerial("127.0.0.1:7777", "127.0.0.1:32010"), "preserve custom");
        check(AlasAdb.isTinyDroid("device::ro.product.name=tinydroid;ro.product.device=tinydroid;features=a"), "ADB banner");
        check(AlasAdb.isTinyDroid("device::ro.product.device=tinydroid\0"), "legacy banner");
        check(!AlasAdb.isTinyDroid("device::ro.product.device=tinydroid-other;"), "foreign device");
        check(!AlasAdb.isTinyDroid("device::ro.product.name=tinydroid;"), "missing device");
        byte[] frame = ByteBuffer.allocate(56).putInt(0x46423032).putInt(1280).putInt(720)
                .putInt(3).putInt(5120).putInt(0).putLong(0x100000001L).array();
        check(FrameProtocol.sequence(frame) == 0x100000001L, "FB02 sequence");
        for (int offset : new int[]{0,4,8,12,16,20}) {
            frame[offset] ^= 1;
            try { FrameProtocol.sequence(frame); throw new AssertionError("invalid field " + offset); }
            catch (IOException expected) {}
            frame[offset] ^= 1;
        }
        check(Arrays.equals(FrameProtocol.input(1,1279,719,0),
                new byte[]{1,0,4,-1,2,-49,0,0}), "INP1 touch");
        check(Arrays.equals(FrameProtocol.input(6,0,0,4), new byte[]{6,0,0,0,0,0,0,4}), "INP1 key");
        check(Arrays.equals(FrameProtocol.text("中"), new byte[]{12,0,0,0,0,0,0,3,-28,-72,-83}), "TXT1 UTF-8");
        for (String bad : new String[]{"", "a\0b", "中".repeat(1366)}) {
            try { FrameProtocol.text(bad); throw new AssertionError("invalid text"); }
            catch (IllegalArgumentException expected) {}
        }
        var v = new FrameProtocol.Viewport(2400,1080);
        check(v.left == 240 && v.width == 1920 && !v.contains(239,400), "side bars");
        check(v.x(1200) == 640 && v.y(540) == 360 && v.x(2400) == 1279 && v.y(-1) == 0, "mapping");
        v = new FrameProtocol.Viewport(1280,960);
        check(v.top == 120 && !v.contains(600,840) && v.y(120) == 0, "top/bottom bars");
        System.out.println("FB02, INP1, TXT1 and viewport OK");
        if (args.length == 0) return;

        try (AlasAdb adb = AlasAdb.connect("127.0.0.1", Integer.parseInt(args[0]), 5000)) {
            adb.checkBoot();
            check("tinydroid".equals(adb.shellTrim("getprop ro.product.device")), "device");
            check("1".equals(adb.shellTrim("getprop sys.boot_completed")), "boot");
            check("0".equals(adb.shellTrim("id -u")), "guest adb uid");
            System.out.println("TinyDroid ADB ready");
            byte[] png = adb.screenshot();
            var image = ImageIO.read(new ByteArrayInputStream(png));
            check(image != null && image.getWidth() == 1280 && image.getHeight() == 720, "ADB screenshot");
            System.out.println("PNG 1280x720 OK, bytes=" + png.length);
        }
    }
}
