package com.fnmusic.car;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import android.util.DisplayMetrics;
import java.io.BufferedReader;
import java.io.FileReader;
import java.util.Locale;

final class DeviceInfo {
    static String describe(Context context) {
        String model = "未知";
        String neon = "未知";
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/cpuinfo"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                int colon = line.indexOf(':');
                if (colon < 0) continue;
                String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if ("hardware".equals(key) || "model name".equals(key)) model = value;
                if ("features".equals(key)) {
                    String features = " " + value.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ") + " ";
                    neon = features.contains(" neon ") || features.contains(" asimd ") ? "支持" : "未报告";
                }
            }
        } catch (Exception ignored) {
            // Some vendor builds restrict access to CPU information.
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(memory);
        DisplayMetrics display = context.getResources().getDisplayMetrics();
        String version = "未知";
        try { version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        return "系统\n厂商  " + Build.MANUFACTURER + "\n型号  " + Build.MODEL +
                "\nAndroid  " + Build.VERSION.RELEASE + "  API " + Build.VERSION.SDK_INT +
                "\n构建号  " + Build.DISPLAY + "\n内核  " + known(System.getProperty("os.version")) +
                "\n\nCPU 与架构\nCPU  " + known(model) +
                "\n可用核心  " + Runtime.getRuntime().availableProcessors() +
                "\n主 ABI  " + known(Build.CPU_ABI) + "\n备用 ABI  " + known(Build.CPU_ABI2) +
                "\nARM NEON  " + (Build.CPU_ABI.startsWith("arm") ? neon : "不适用") +
                "\n\n运行环境\n总内存  " + memory.totalMem / 1048576 + " MiB" +
                "\n可用内存  " + memory.availMem / 1048576 + " MiB" +
                "\n屏幕  " + display.widthPixels + " × " + display.heightPixels +
                "  " + display.densityDpi + " dpi\n应用版本  " + known(version);
    }

    private static String known(String value) {
        return value == null || value.trim().isEmpty() ? "未知" : value;
    }
}
