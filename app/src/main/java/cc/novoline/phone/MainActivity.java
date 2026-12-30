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

/**
 * Shows the latest Radar / notification / HUD snapshot pushed by the PC client.
 */
public class MainActivity extends AppCompatActivity {

    private TextView tvStatus;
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
        final JsonObject snapshot = SyncService.latest;

        if (snapshot == null || System.currentTimeMillis() - SyncService.lastSyncAt > 5000L) {
            tvStatus.setText("等待客户端连接...");
            return;
        }

        tvStatus.setText("已连接 · 实时同步中");

        renderRadar(snapshot.getAsJsonObject("radar"));
        renderNotifications(snapshot.getAsJsonArray("notifications"));

        final JsonObject hud = snapshot.getAsJsonObject("hud");

        if (hud != null) {
            final JsonElement userinfo = hud.get("userinfo");
            tvUserInfo.setText(userinfo == null ? "" : userinfo.getAsString());
            renderPotions(hud.getAsJsonArray("potions"));
            renderArmor(hud.getAsJsonArray("armor"));
        }
    }

    private void renderRadar(JsonObject radar) {
        if (radar == null) {
            radarView.setDots(null, 30.0, 0.0F);
            tvRadarCoords.setText("");
            return;
        }

        final JsonArray players = radar.getAsJsonArray("players");
        final java.util.List<RadarView.Dot> dots = new java.util.ArrayList<>();
        final StringBuilder coords = new StringBuilder();

        if (players != null) {
            for (JsonElement element : players) {
                final JsonObject player = element.getAsJsonObject();
                final String name = player.get("name").getAsString();
                final String color = player.get("color").getAsString();
                final double dx = player.get("dx").getAsDouble();
                final double dy = player.has("dy") ? player.get("dy").getAsDouble() : 0.0;
                final double dz = player.get("dz").getAsDouble();

                dots.add(new RadarView.Dot(dx, dz, colorValue(color)));

                coords.append(name)
                        .append("  (")
                        .append(String.format("%.1f, %.1f, %.1f", dx, dy, dz))
                        .append(")\n");
            }
        }

        final double range = radar.has("range") ? radar.get("range").getAsDouble() : 30.0;
        final float yaw = radar.has("yaw") ? radar.get("yaw").getAsFloat() : 0.0F;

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
            }
        }

        return 0xFFFFFFFF;
    }

    private void renderNotifications(JsonArray notifications) {
        final StringBuilder builder = new StringBuilder();

        if (notifications != null) {
            for (JsonElement element : notifications) {
                final JsonObject n = element.getAsJsonObject();
                builder.append('[').append(n.get("type").getAsString()).append("] ")
                        .append(n.get("title").getAsString()).append(": ")
                        .append(n.get("message").getAsString()).append('\n');
            }
        }

        tvNotifications.setText(builder.toString());
    }

    private void renderPotions(JsonArray potions) {
        final StringBuilder builder = new StringBuilder();

        if (potions != null) {
            for (JsonElement element : potions) {
                final JsonObject p = element.getAsJsonObject();
                final int seconds = p.get("duration").getAsInt() / 20;
                builder.append(p.get("name").getAsString())
                        .append(" x ").append(p.get("level").getAsInt())
                        .append("  ").append(seconds / 60).append(':')
                        .append(String.format("%02d", seconds % 60)).append('\n');
            }
        }

        tvPotions.setText(builder.toString());
    }

    private void renderArmor(JsonArray armor) {
        final StringBuilder builder = new StringBuilder();

        if (armor != null) {
            for (JsonElement element : armor) {
                final JsonObject a = element.getAsJsonObject();
                builder.append(a.get("name").getAsString())
                        .append("  ").append(a.get("damage").getAsInt())
                        .append('/').append(a.get("maxDamage").getAsInt()).append('\n');
            }
        }

        tvArmor.setText(builder.toString());
    }
}
