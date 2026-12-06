package com.fnmusic.car;

import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.CellSignalStrength;
import android.telephony.PhoneStateListener;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.text.TextUtils;
import android.util.Patterns;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class NetworkDiagnostics {
    private NetworkDiagnostics() {}

    static String publicIp(boolean ipv6) throws IOException {
        Request request = new Request.Builder()
                .url(ipv6 ? "https://api-ipv6.ip.sb/ip" : "https://api-ipv4.ip.sb/ip")
                .header("User-Agent", "FnMusic")
                .build();
        try (Response response = HttpClients.get().apiClient().newBuilder()
                .callTimeout(6, TimeUnit.SECONDS)
                .build().newCall(request).execute()) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body == null || body.source().request(65)) {
                throw new IOException("Invalid IP lookup response");
            }
            String address = body.string().trim();
            boolean valid = ipv6
                    ? address.contains(":") && address.matches("[0-9a-fA-F:.]+")
                            && InetAddress.getByName(address) instanceof Inet6Address
                    : Patterns.IP_ADDRESS.matcher(address).matches();
            if (!valid) throw new IOException("Invalid IP address");
            return address;
        }
    }

    @SuppressWarnings("deprecation")
    static Runnable readMobileSignal(Context context, TextViewResult result) {
        TelephonyManager phone = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
        if (phone == null || !context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            result.show("设备不支持移动网络");
            return () -> {};
        }
        try {
            String operator = phone.getNetworkOperatorName();
            String prefix = TextUtils.isEmpty(operator) ? "" : operator + " · ";
            if (Build.VERSION.SDK_INT >= 28) {
                result.show(prefix + formatSignal(phone.getSignalStrength()));
                return () -> {};
            }
            PhoneStateListener listener = new PhoneStateListener() {
                @Override public void onSignalStrengthsChanged(SignalStrength strength) {
                    result.show(prefix + formatSignal(strength));
                }
            };
            phone.listen(listener, PhoneStateListener.LISTEN_SIGNAL_STRENGTHS);
            return () -> phone.listen(listener, PhoneStateListener.LISTEN_NONE);
        } catch (SecurityException | UnsupportedOperationException unavailable) {
            result.show("系统未提供移动信号信息");
            return () -> {};
        }
    }

    interface TextViewResult {
        void show(String value);
    }

    private static String formatSignal(SignalStrength strength) {
        if (strength == null) return "暂无信号数据";
        if (Build.VERSION.SDK_INT >= 29) return formatModernSignal(strength);
        if (Build.VERSION.SDK_INT >= 23) return strength.getLevel() + " / 4 格";
        if (strength.isGsm()) {
            int asu = strength.getGsmSignalStrength();
            return asu >= 0 && asu <= 31 ? asu + " ASU" : "暂无信号数据";
        }
        int dbm = strength.getCdmaDbm();
        return dbm < 0 && dbm != -120 ? dbm + " dBm" : "暂无信号数据";
    }

    @TargetApi(29)
    private static String formatModernSignal(SignalStrength strength) {
        List<String> readings = new ArrayList<>();
        for (CellSignalStrength cell : strength.getCellSignalStrengths()) {
            if (cell.getDbm() != Integer.MAX_VALUE) readings.add(cell.getDbm() + " dBm");
        }
        String level = strength.getLevel() + " / 4 格";
        return readings.isEmpty() ? level : level + "（" + TextUtils.join("、", readings) + "）";
    }
}
