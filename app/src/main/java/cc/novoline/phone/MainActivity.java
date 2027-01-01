package cc.novoline.phone;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;

/**
 * Shows the latest Radar / notification / HUD snapshot pushed by the PC client.
 */
public class MainActivity extends AppCompatActivity {

    private TextView tvStatus;
    private TextView tvLocalIp;
    private RadarView radarView;
    private TextView tvRadarCoords;
    private TextView tvNotifications;
    private TextView tvPotions;
    private TextView tvUserInfo;
    private TextView tvArmor;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            render();
            handler.postDelayed(this, 200L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvStatus = findViewById(R.id.tvStatus);
        tvLocalIp = findViewById(R.id.tvLocalIp);
        radarView = findViewById(R.id.radarView);
        tvRadarCoords = findViewById(R.id.tvRadarCoords);
        tvNotifications = findViewById(R.id.tvNotifications);
        tvPotions = findViewById(R.id.tvPotions);
        tvUserInfo = findViewById(R.id.tvUserInfo);
        tvArmor = findViewById(R.id.tvArmor);

        final Button start = findViewById(R.id.btnStart);
        start.setOnClickListener(v ->
                startService(new android.content.Intent(this, SyncService.class)));

        final Button stop = findViewById(R.id.btnStop);
        stop.setOnClickListener(v -> stopService(
                new android.content.Intent(this, SyncService.class)));

        tvLocalIp.setText("本机 IP: " + localIp());
        clearRenderedSnapshot();
    }

    /** Current Wi-Fi IPv4 address, shown so you can enter it in the client. */
    private String localIp() {
        try {
            final java.util.Enumeration<java.net.NetworkInterface> interfaces =
                    java.net.NetworkInterface.getNetworkInterfaces();
            final String wlanIp = firstIpv4(interfaces);

            if (wlanIp != null) {
                return wlanIp;
            }

            // fall back to any non-loopback IPv4
            final java.util.Enumeration<java.net.NetworkInterface> allInterfaces =
                    java.net.NetworkInterface.getNetworkInterfaces();

            if (allInterfaces != null) {
                while (allInterfaces.hasMoreElements()) {
                    final java.net.NetworkInterface intf = allInterfaces.nextElement();
                    final String ip = intfIpv4(intf);

                    if (ip != null) {
                        return ip;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        return "未知";
    }

    /** Prefers the wlan0 interface; otherwise null. */
    private String firstIpv4(java.util.Enumeration<java.net.NetworkInterface> interfaces) {
        if (interfaces == null) {
            return null;
        }

        while (interfaces.hasMoreElements()) {
            final java.net.NetworkInterface intf = interfaces.nextElement();

            if (intf.getName() != null && intf.getName().startsWith("wlan")) {
                final String ip = intfIpv4(intf);

                if (ip != null) {
                    return ip;
                }
            }
        }

        return null;
    }

    private String intfIpv4(java.net.NetworkInterface intf) {
        try {
            if (!intf.isUp() || intf.isLoopback()) {
                return null;
            }

            final java.util.Enumeration<java.net.InetAddress> addresses = intf.getInetAddresses();

            while (addresses.hasMoreElements()) {
                final java.net.InetAddress address = addresses.nextElement();

                if (!address.isLoopbackAddress()
                        && address instanceof java.net.Inet4Address) {
                    return address.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }

        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresh);
    }

    private void render() {
        final long now = System.currentTimeMillis();
        final JsonObject snapshot = SyncService.latest;

        if (!SyncService.isConnectionFresh(now) || snapshot == null) {
            SyncService.connected = false;
            tvStatus.setText("等待客户端连接...");
            clearRenderedSnapshot();
            return;
        }

        tvStatus.setText("已连接 · 实时同步中");
        renderRadar(objectValue(snapshot, "radar"));
        renderNotifications(arrayValue(snapshot, "notifications"));
        renderHud(objectValue(snapshot, "hud"));
    }

    private void renderHud(JsonObject hud) {
        tvUserInfo.setText(stringValue(hud, "userinfo", ""));
        renderPotions(arrayValue(hud, "potions"));
        renderArmor(arrayValue(hud, "armor"));
    }

    private void clearRenderedSnapshot() {
        radarView.setDots(null, 30.0, 0.0F);
        tvRadarCoords.setText("");
        tvNotifications.setText("");
        tvPotions.setText("");
        tvUserInfo.setText("");
        tvArmor.setText("");
    }

    private void renderRadar(JsonObject radar) {
        if (radar == null) {
            radarView.setDots(null, 30.0, 0.0F);
            tvRadarCoords.setText("");
            return;
        }

        final JsonArray players = arrayValue(radar, "players");
        final java.util.List<RadarView.Dot> dots = new java.util.ArrayList<>();
        final StringBuilder coords = new StringBuilder();

        if (players != null) {
            for (JsonElement element : players) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }

                final JsonObject player = element.getAsJsonObject();
                final Double dx = finiteNumber(player, "dx");
                final Double dz = finiteNumber(player, "dz");

                if (dx == null || dz == null) {
                    continue;
                }

                final String name = stringValue(player, "name", "");
                final String color = stringValue(player, "color", "");
                final double dy = numberValue(player, "dy", 0.0);

                dots.add(new RadarView.Dot(dx, dz, colorValue(color)));
                coords.append(name)
                        .append("  (")
                        .append(String.format(Locale.US, "%.1f, %.1f, %.1f", dx, dy, dz))
                        .append(")\n");
            }
        }

        final double range = numberValue(radar, "range", 30.0);
        final float yaw = (float) numberValue(radar, "yaw", 0.0);

        radarView.setDots(dots.toArray(new RadarView.Dot[0]), range, yaw);
        tvRadarCoords.setText(coords.toString());
    }

    /** Dot colours come from the client's tab list (team / prefix colour). */
    private int colorValue(String color) {
        if (color != null) {
            // New clients send "#RRGGBB".
            if (color.startsWith("#") && color.length() == 7) {
                try {
                    return 0xFF000000 | Integer.parseInt(color.substring(1), 16);
                } catch (NumberFormatException ignored) {
                    // fall through
                }
            }

            // Older clients sent a category name.
            switch (color) {
                case "target":
                    return 0xFFFF5555;
                case "friend":
                    return 0xFF55FFFF;
                case "team":
                    return 0xFF55FF55;
                default:
                    break;
            }
        }

        return 0xFFFFFFFF;
    }

    private void renderNotifications(JsonArray notifications) {
        final StringBuilder builder = new StringBuilder();

        if (notifications != null) {
            for (JsonElement element : notifications) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }

                final JsonObject notification = element.getAsJsonObject();
                builder.append('[').append(stringValue(notification, "type", ""))
                        .append("] ").append(stringValue(notification, "title", ""))
                        .append(": ").append(stringValue(notification, "message", ""))
                        .append('\n');
            }
        }

        tvNotifications.setText(builder.toString());
    }

    private void renderPotions(JsonArray potions) {
        final StringBuilder builder = new StringBuilder();

        if (potions != null) {
            for (JsonElement element : potions) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }

                final JsonObject potion = element.getAsJsonObject();
                final int duration = Math.max(0, intValue(potion, "duration", 0));
                final int seconds = duration / 20;
                builder.append(stringValue(potion, "name", ""))
                        .append(" x ").append(intValue(potion, "level", 0))
                        .append("  ").append(seconds / 60).append(':')
                        .append(String.format(Locale.US, "%02d", seconds % 60)).append('\n');
            }
        }

        tvPotions.setText(builder.toString());
    }

    private void renderArmor(JsonArray armor) {
        final StringBuilder builder = new StringBuilder();

        if (armor != null) {
            for (JsonElement element : armor) {
                if (element == null || !element.isJsonObject()) {
                    continue;
                }

                final JsonObject item = element.getAsJsonObject();
                builder.append(stringValue(item, "name", ""))
                        .append("  ").append(intValue(item, "damage", 0))
                        .append('/').append(intValue(item, "maxDamage", 0)).append('\n');
            }
        }

        tvArmor.setText(builder.toString());
    }

    private JsonObject objectValue(JsonObject object, String name) {
        if (object == null) {
            return null;
        }

        final JsonElement element = object.get(name);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }

    private JsonArray arrayValue(JsonObject object, String name) {
        if (object == null) {
            return null;
        }

        final JsonElement element = object.get(name);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }

    private String stringValue(JsonObject object, String name, String fallback) {
        if (object == null) {
            return fallback;
        }

        final JsonElement element = object.get(name);

        if (element == null || !element.isJsonPrimitive()) {
            return fallback;
        }

        try {
            return element.getAsString();
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    private double numberValue(JsonObject object, String name, double fallback) {
        final Double value = finiteNumber(object, name);
        return value == null ? fallback : value;
    }

    private Double finiteNumber(JsonObject object, String name) {
        if (object == null) {
            return null;
        }

        final JsonElement element = object.get(name);

        if (element == null || !element.isJsonPrimitive()) {
            return null;
        }

        try {
            final double value = element.getAsDouble();
            return Double.isFinite(value) ? value : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private int intValue(JsonObject object, String name, int fallback) {
        final Double value = finiteNumber(object, name);

        if (value == null || value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
            return fallback;
        }

        return value.intValue();
    }
}
