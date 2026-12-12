package com.bainamigo.panelbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Talks to the PanelBox desktop agent over plain HTTP (LAN or USB via adb reverse). */
final class Api {
    interface Listener {
        void onState(JSONObject state);

        void onFail(String why);
    }

    String host = "";
    int port = 8765;
    String token = "";

    private final SharedPreferences prefs;
    private final ExecutorService pollEx = Executors.newSingleThreadExecutor();
    private final ExecutorService actEx = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    Api(Context c) {
        prefs = c.getSharedPreferences("panelbox", Context.MODE_PRIVATE);
        host = prefs.getString("host", "");
        port = prefs.getInt("port", 8765);
        token = prefs.getString("token", "");
    }

    void save(String h, int p, String t) {
        host = h.trim();
        port = p;
        token = t.trim();
        prefs.edit().putString("host", host).putInt("port", port).putString("token", token).apply();
    }

    boolean configured() {
        return !host.isEmpty() && !token.isEmpty();
    }

    void poll(final Listener l) {
        if (!configured()) {
            main.post(new Runnable() {
                @Override
                public void run() {
                    l.onFail("Tap \u2699 to set up");
                }
            });
            return;
        }
        pollEx.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final JSONObject o = new JSONObject(request("GET", "/api/state", null));
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            l.onState(o);
                        }
                    });
                } catch (final Exception e) {
                    final String why = explain(e);
                    main.post(new Runnable() {
                        @Override
                        public void run() {
                            l.onFail(why);
                        }
                    });
                }
            }
        });
    }

    void action(final JSONObject body) {
        if (!configured()) return;
        actEx.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    request("POST", "/api/action", body.toString());
                } catch (Exception ignored) {
                    // button presses are best-effort
                }
            }
        });
    }

    private static String explain(Exception e) {
        if (e instanceof SecurityException) return "Wrong token";
        if (e instanceof ConnectException || e instanceof SocketTimeoutException
                || e instanceof UnknownHostException) return "Can't reach the PC";
        return String.valueOf(e.getMessage());
    }

    private String request(String method, String path, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + port + path).openConnection();
        try {
            c.setConnectTimeout(2000);
            c.setReadTimeout(3000);
            c.setRequestMethod(method);
            c.setRequestProperty("X-Token", token);
            if (body != null) {
                byte[] b = body.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                OutputStream o = c.getOutputStream();
                o.write(b);
                o.close();
            }
            int code = c.getResponseCode();
            if (code == 401) throw new SecurityException("Wrong token");
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (in != null) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
            }
            if (code >= 400) throw new IOException("HTTP " + code);
            return out.toString("UTF-8");
        } finally {
            c.disconnect();
        }
    }
}
