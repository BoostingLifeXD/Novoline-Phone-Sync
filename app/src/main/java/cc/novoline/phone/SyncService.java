package cc.novoline.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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
    public static final long CONNECTION_TIMEOUT_MS = 5000L;

    private static final int MAX_HEADER_BYTES = 16 * 1024;
    private static final int MAX_BODY_BYTES = 512 * 1024;
    private static final int SOCKET_TIMEOUT_MS = 5000;
    private static final int REQUEST_THREADS = 4;
    private static final int REQUEST_QUEUE_CAPACITY = 32;

    /** Latest snapshot received from the client (null until the first POST). */
    public static volatile JsonObject latest;
    /** True while a client is connected (last POST was recent). */
    public static volatile boolean connected;
    public static volatile long lastSyncAt;

    private final Set<Socket> activeSockets = ConcurrentHashMap.newKeySet();
    private volatile ServerSocket serverSocket;
    private volatile Thread acceptThread;
    private volatile ExecutorService requestExecutor;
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
        running = false;

        final ServerSocket listeningSocket = serverSocket;
        serverSocket = null;

        if (listeningSocket != null) {
            try {
                listeningSocket.close();
            } catch (IOException ignored) {
            }
        }

        final Thread thread = acceptThread;

        if (thread != null) {
            thread.interrupt();
        }

        stopRequestExecutor();
        clearConnectionState();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static boolean isConnectionFresh(long now) {
        final long last = lastSyncAt;
        return connected && last > 0L && now >= last && now - last <= CONNECTION_TIMEOUT_MS;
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
        if (acceptThread != null && acceptThread.isAlive()) {
            return;
        }

        requestExecutor = new ThreadPoolExecutor(
                REQUEST_THREADS,
                REQUEST_THREADS,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(REQUEST_QUEUE_CAPACITY),
                new RequestThreadFactory(),
                new ThreadPoolExecutor.AbortPolicy());

        acceptThread = new Thread(this::runServer, "novoline-sync-server");
        acceptThread.setDaemon(true);
        acceptThread.start();
    }

    private void runServer() {
        try (ServerSocket listeningSocket = new ServerSocket()) {
            listeningSocket.setReuseAddress(true);
            listeningSocket.bind(new InetSocketAddress(PORT));
            serverSocket = listeningSocket;
            Log.i(TAG, "listening on " + PORT);

            while (running) {
                final Socket socket = listeningSocket.accept();
                socket.setSoTimeout(SOCKET_TIMEOUT_MS);

                final ExecutorService executor = requestExecutor;

                if (!running || !(executor instanceof ThreadPoolExecutor)
                        || executor.isShutdown()) {
                    closeQuietly(socket);
                    continue;
                }

                try {
                    executor.execute(new RequestTask(socket));
                } catch (RejectedExecutionException e) {
                    respondAndClose(socket, 503, "{}");
                }
            }
        } catch (IOException e) {
            if (running) {
                Log.e(TAG, "server error", e);
            }
        } finally {
            serverSocket = null;

            if (running) {
                running = false;
                clearConnectionState();
            }

            stopRequestExecutor();
        }
    }

    private void handle(Socket socket) {
        try (Socket s = socket) {
            final HttpRequestParser.Request request;

            try {
                request = HttpRequestParser.readRequest(s.getInputStream(),
                        MAX_HEADER_BYTES, MAX_BODY_BYTES);
            } catch (HttpRequestParser.ProtocolException e) {
                respond(s, e.statusCode, "{}");
                return;
            } catch (SocketTimeoutException e) {
                respond(s, 408, "{}");
                return;
            }

            if (!request.isSyncPost()) {
                respond(s, 404, "{}");
                return;
            }

            final JsonObject json;

            try {
                final JsonElement parsed = JsonParser.parseString(
                        new String(request.body, StandardCharsets.UTF_8));

                if (!parsed.isJsonObject()) {
                    throw new IllegalStateException("sync payload is not an object");
                }

                json = parsed.getAsJsonObject();
            } catch (Exception e) {
                Log.w(TAG, "invalid sync payload");
                respond(s, 400, "{}");
                return;
            }

            if (!(json.has("hide") && json.size() == 1)) {
                latest = json;
            }

            lastSyncAt = System.currentTimeMillis();
            connected = true;
            respond(s, 200, "{\"ok\":true}");
        } catch (SocketTimeoutException e) {
            if (running) {
                Log.w(TAG, "sync socket timed out");
            }
        } catch (IOException e) {
            if (running) {
                Log.w(TAG, "sync request failed");
            }
        } finally {
            activeSockets.remove(socket);
        }
    }

    private void stopRequestExecutor() {
        final ExecutorService executor = requestExecutor;
        requestExecutor = null;

        if (executor instanceof ThreadPoolExecutor) {
            final List<Runnable> pending = executor.shutdownNow();

            for (Runnable task : pending) {
                if (task instanceof RequestTask) {
                    closeQuietly(((RequestTask) task).socket);
                }
            }
        } else if (executor != null) {
            executor.shutdownNow();
        }

        for (Socket socket : activeSockets) {
            closeQuietly(socket);
        }
    }

    private void clearConnectionState() {
        latest = null;
        lastSyncAt = 0L;
        connected = false;
    }

    private void respondAndClose(Socket socket, int code, String body) {
        try (Socket s = socket) {
            respond(s, code, body);
        } catch (IOException ignored) {
        }
    }

    private void respond(Socket socket, int code, String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        final String headers = "HTTP/1.1 " + code + " " + reasonPhrase(code) + "\r\n"
                + "Content-Type: application/json\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        final OutputStream out = socket.getOutputStream();
        out.write(headers.getBytes(StandardCharsets.UTF_8));
        out.write(bytes);
        out.flush();
    }

    private static String reasonPhrase(int code) {
        switch (code) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 404:
                return "Not Found";
            case 408:
                return "Request Timeout";
            case 413:
                return "Payload Too Large";
            case 503:
                return "Service Unavailable";
            default:
                return "Internal Server Error";
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    private final class RequestTask implements Runnable {
        private final Socket socket;

        private RequestTask(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            activeSockets.add(socket);
            handle(socket);
        }
    }

    private static final class RequestThreadFactory implements ThreadFactory {
        private int nextId;

        @Override
        public synchronized Thread newThread(Runnable runnable) {
            final Thread thread = new Thread(runnable, "novoline-sync-request-" + (++nextId));
            thread.setDaemon(true);
            return thread;
        }
    }
}
