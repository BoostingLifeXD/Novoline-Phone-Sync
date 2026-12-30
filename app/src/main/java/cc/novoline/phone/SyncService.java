package cc.novoline.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Local HTTP server the PC client reaches through
 * {@code adb forward tcp:18877 tcp:18877}.
 *
 * <p>POST /sync receives a JSON snapshot of the client's Radar, notification
 * feed and HUD (PotionHUD / UserInfo / ArmorHUD). The latest snapshot is kept
 * in {@link #latest} so {@link MainActivity} can render it.</p>
 */
public class SyncService extends Service {

    private static final String TAG = "NovolinePhone";
    public static final int PORT = 18877;

    /** Latest snapshot received from the client (null until the first POST). */
    public static volatile JsonObject latest;
    /** True while a client is connected (last POST was recent). */
    public static volatile boolean connected;
    public static volatile long lastSyncAt;

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(1, buildNotification());
        running = true;
        startServer();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!running) {
            running = true;
            startServer();
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running = false;

        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }

        connected = false;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        final String channelId = "novoline_phone_sync";

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            final NotificationChannel channel = new NotificationChannel(
                    channelId, "Novoline Phone Sync", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        return new Notification.Builder(this, channelId)
                .setContentTitle("Novoline Phone Sync")
                .setContentText("Listening on port " + PORT)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .build();
    }

    private void startServer() {
        acceptThread = new Thread(() -> {
            try {
                serverSocket = new ServerSocket(PORT);
                Log.i(TAG, "listening on " + PORT);

                while (running) {
                    final Socket socket = serverSocket.accept();
                    new Thread(() -> handle(socket), "novoline-sync-request").start();
                }
            } catch (IOException e) {
                if (running) {
                    Log.e(TAG, "server error", e);
                }
            }
        }, "novoline-sync-server");

        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void handle(Socket socket) {
        try (Socket s = socket) {
            final java.io.InputStream raw = s.getInputStream();

            // Read the header block as bytes up to "\r\n\r\n" ourselves. Using a
            // BufferedReader would pre-read part of the body into its buffer, and
            // mixing that with direct reads of the same stream loses bytes.
            final java.io.ByteArrayOutputStream headerBytes = new java.io.ByteArrayOutputStream();
            int b;

            while ((b = raw.read()) >= 0) {
                headerBytes.write(b);

                final byte[] hb = headerBytes.toByteArray();

                if (hb.length >= 4 && hb[hb.length - 4] == '\r' && hb[hb.length - 3] == '\n'
                        && hb[hb.length - 2] == '\r' && hb[hb.length - 1] == '\n') {
                    break;
                }
            }

            final String headerText = new String(headerBytes.toByteArray(), StandardCharsets.UTF_8);
            final String[] headerLines = headerText.split("\r\n");

            if (headerLines.length == 0 || headerLines[0].isEmpty()) {
                return;
            }

            final String requestLine = headerLines[0];
            int contentLength = 0;

            for (int i = 1; i < headerLines.length; i++) {
                final String h = headerLines[i];

                if (h.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    contentLength = Integer.parseInt(h.substring(15).trim());
                }
            }

            // Content-Length is a BYTE count, so read the body as bytes.
            final byte[] body = new byte[contentLength];
            int read = 0;

            while (read < contentLength) {
                final int n = raw.read(body, read, contentLength - read);

                if (n < 0) {
                    break;
                }

                read += n;
            }

            if (requestLine.startsWith("POST /sync")) {
                final String text = new String(body, 0, read, StandardCharsets.UTF_8);
                final JsonObject json;

                try {
                    json = JsonParser.parseString(text).getAsJsonObject();
                } catch (Exception e) {
                    Log.e(TAG, "bad json: " + text.substring(0, Math.min(200, text.length())));
                    respond(s, 400, "{}");
                    return;
                }

                // "hide" only messages toggle the connection, they don't carry a snapshot.
                if (json.has("hide") && json.size() == 1) {
                    // keep the previous snapshot; just acknowledge
                } else {
                    latest = json;
                    lastSyncAt = System.currentTimeMillis();
                    connected = true;
                }

                respond(s, 200, "{\"ok\":true}");
            } else {
                respond(s, 404, "{}");
            }
        } catch (Exception e) {
            Log.e(TAG, "handle failed", e);
        }
    }

    private void respond(Socket socket, int code, String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        final String headers = "HTTP/1.1 " + code + " " + (code == 200 ? "OK" : "Not Found") + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        final OutputStream out = socket.getOutputStream();
        out.write(headers.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }
}
