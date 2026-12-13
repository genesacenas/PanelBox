package com.bainamigo.panelbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioManager;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.media.session.MediaController;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MainActivity extends Activity {

    /** name, url, glyph. Edit freely: tap opens on the phone, long-press opens on the PC. */
    private static final String[][] PLATFORMS = {
            {"Muse", "https://muse.ai", "\u2727"},
            {"Claude", "https://claude.ai", "\u2733"},
            {"ChatGPT", "https://chatgpt.com", "\u25CE"},
            {"Gemini", "https://gemini.google.com", "\u2726"},
            {"Copilot", "https://copilot.microsoft.com", "\u25C8"},
            {"Grok", "https://grok.com", "\u2715"},
            {"Perplexity", "https://www.perplexity.ai", "\u2734"},
            {"DeepSeek", "https://chat.deepseek.com", "\u25C6"},
            {"Mistral", "https://chat.mistral.ai", "\u25A6"},
            {"Qwen", "https://chat.qwen.ai", "\u25D0"},
            {"Meta AI", "https://www.meta.ai", "\u221E"},
            {"Kimi", "https://www.kimi.com", "\u263E"},
            {"Poe", "https://poe.com", "\u25B2"},
    };

    private final Handler h = new Handler(Looper.getMainLooper());
    private Api api;
    private boolean running;
    private boolean pollBusy;

    // chrome
    private TextView clock, date, status, gear;
    private FrameLayout pages;
    private final List<View> pageViews = new ArrayList<>();
    private final List<TextView> tabViews = new ArrayList<>();

    // dashboard
    private Tile cpu, gpu, ram, net, disk;
    private TextView aiSummary;

    // media
    private TextView mediaTitle, mediaArtist, playBtn, volLabel, mediaHint;
    private SeekBar vol;
    private boolean seeking;

    // deck
    private GridLayout deckGrid;
    private String deckSig = "";

    // ai
    private LinearLayout aiList;
    private final Map<String, TextView[]> aiRows = new LinkedHashMap<>();

    private final Runnable clockR = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
            date.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(new Date()));
            h.postDelayed(this, 1000);
        }
    };

    private final Api.Listener listener = new Api.Listener() {
        @Override
        public void onState(JSONObject s) {
            pollBusy = false;
            applyState(s);
            if (running) h.postDelayed(pollR, 1000);
        }

        @Override
        public void onFail(String why) {
            pollBusy = false;
            setStatus(false, why);
            if (running) h.postDelayed(pollR, 2000);
        }
    };

    private final Runnable pollR = new Runnable() {
        @Override
        public void run() {
            if (!running || pollBusy) return;
            pollBusy = true;
            api.poll(listener);
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        api = new Api(this);
        buildUi();
        selectTab(0);
        if (!api.configured()) showSettings();
    }

    @Override
    protected void onResume() {
        super.onResume();
        immersive();
        running = true;
        h.post(clockR);
        h.post(pollR);
    }

    @Override
    protected void onPause() {
        running = false;
        h.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) immersive();
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    // ------------------------------------------------------------------ UI shell

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 14);
        top.setPadding(p, Ui.dp(this, 8), p, 0);

        LinearLayout clockCol = new LinearLayout(this);
        clockCol.setOrientation(LinearLayout.VERTICAL);
        clock = Ui.label(this, "--:--", 34, Ui.TEXT, true);
        date = Ui.label(this, "", 12, Ui.DIM, false);
        clockCol.addView(clock);
        clockCol.addView(date);
        top.addView(clockCol);

        View spacer = new View(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        status = Ui.label(this, "Connecting\u2026", 12, Ui.DIM, false);
        top.addView(status);
        gear = Ui.label(this, "\u2699", 24, Ui.TEXT, false);
        gear.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        gear.setOnClickListener(v -> showSettings());
        top.addView(gear);
        root.addView(top);

        // pages
        pages = new FrameLayout(this);
        pageViews.add(buildDashboard());
        pageViews.add(buildMedia());
        pageViews.add(buildDeck());
        pageViews.add(buildAi());
        for (View v : pageViews) pages.addView(v, new FrameLayout.LayoutParams(-1, -1));
        root.addView(pages, new LinearLayout.LayoutParams(-1, 0, 1f));

        // tab bar
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackgroundColor(Ui.CARD);
        String[] names = {"\u25A6  Dashboard", "\u266B  Media", "\u2328  Deck", "\u2733  AI"};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView t = Ui.label(this, names[i], 13, Ui.DIM, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 12));
            t.setOnClickListener(v -> selectTab(idx));
            tabViews.add(t);
            tabs.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        root.addView(tabs);
        setContentView(root);
    }

    private void selectTab(int idx) {
        for (int i = 0; i < pageViews.size(); i++) {
            pageViews.get(i).setVisibility(i == idx ? View.VISIBLE : View.GONE);
            tabViews.get(i).setTextColor(i == idx ? Ui.CYAN : Ui.DIM);
            tabViews.get(i).setBackgroundColor(i == idx ? Ui.CARD2 : Ui.CARD);
        }
    }

    private void setStatus(boolean ok, String text) {
        status.setText((ok ? "\u25CF " : "\u25CB ") + text);
        status.setTextColor(ok ? Ui.GREEN : Ui.RED);
    }

    // ------------------------------------------------------------------ small builders

    private GridLayout grid(int cols) {
        GridLayout g = new GridLayout(this);
        g.setColumnCount(cols);
        return g;
    }

    private void cell(GridLayout g, View v, int heightDp) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f));
        lp.width = 0;
        lp.height = Ui.dp(this, heightDp);
        int m = Ui.dp(this, 5);
        lp.setMargins(m, m, m, m);
        g.addView(v, lp);
    }

    private ScrollView scroller(View content) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        int p = Ui.dp(this, 9);
        content.setPadding(p, p, p, p);
        sv.addView(content);
        return sv;
    }

    private TextView circleBtn(String glyph, float sp, int bg, int sizeDp, View.OnClickListener l) {
        TextView t = Ui.label(this, glyph, sp, Ui.TEXT, false);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.box(this, bg, sizeDp / 2f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Ui.dp(this, sizeDp), Ui.dp(this, sizeDp));
        int m = Ui.dp(this, 8);
        lp.setMargins(m, m, m, m);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            l.onClick(v);
        });
        return t;
    }

    private void act(String type, String key, Object val) {
        try {
            api.action(new JSONObject().put("type", type).put(key, val));
        } catch (JSONException ignored) {
            // cannot happen with plain values
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ------------------------------------------------------------------ pages

    private View buildDashboard() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        GridLayout g = grid(3);
        cpu = new Tile(this, "CPU", Ui.CYAN, false);
        gpu = new Tile(this, "GPU", Ui.GREEN, false);
        ram = new Tile(this, "RAM", Ui.PURPLE, false);
        net = new Tile(this, "NETWORK", Ui.ORANGE, true);
        disk = new Tile(this, "DISK", Ui.PINK, false);

        LinearLayout aiCard = new LinearLayout(this);
        aiCard.setOrientation(LinearLayout.VERTICAL);
        aiCard.setBackground(Ui.box(this, Ui.CARD, 16));
        int p = Ui.dp(this, 12);
        aiCard.setPadding(p, p, p, p);
        TextView aiTitle = Ui.label(this, "AI ACTIVITY", 11, Ui.YELLOW, true);
        aiTitle.setLetterSpacing(0.12f);
        aiSummary = Ui.label(this, "Waiting for PC\u2026", 13, Ui.TEXT, false);
        aiSummary.setPadding(0, Ui.dp(this, 6), 0, 0);
        aiCard.addView(aiTitle);
        aiCard.addView(aiSummary);

        cell(g, cpu, 130);
        cell(g, gpu, 130);
        cell(g, ram, 130);
        cell(g, net, 130);
        cell(g, disk, 130);
        cell(g, aiCard, 130);
        col.addView(g);
        return scroller(col);
    }

    private View buildMedia() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER);

        mediaTitle = Ui.label(this, "Nothing playing", 24, Ui.TEXT, true);
        mediaTitle.setSingleLine(true);
        mediaTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        mediaTitle.setMarqueeRepeatLimit(-1);
        mediaTitle.setSelected(true);
        mediaTitle.setGravity(Gravity.CENTER);
        mediaArtist = Ui.label(this, "", 15, Ui.DIM, false);
        mediaArtist.setSingleLine(true);
        mediaArtist.setGravity(Gravity.CENTER);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        row.addView(circleBtn("\u23EE", 26, Ui.CARD2, 64, v -> mediaCmd("prev")));
        playBtn = circleBtn("\u25B6", 30, Ui.CYAN, 80, v -> mediaCmd("playpause"));
        playBtn.setTextColor(Ui.BG);
        row.addView(playBtn);
        row.addView(circleBtn("\u23ED", 26, Ui.CARD2, 64, v -> mediaCmd("next")));

        LinearLayout volRow = new LinearLayout(this);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.addView(circleBtn("\uD83D\uDD07", 18, Ui.CARD2, 44, v -> mediaCmd("mute")));
        vol = new SeekBar(this);
        vol.setMax(100);
        volRow.addView(vol, new LinearLayout.LayoutParams(0, -2, 1f));
        volLabel = Ui.label(this, "--", 14, Ui.DIM, false);
        volLabel.setMinWidth(Ui.dp(this, 44));
        volLabel.setGravity(Gravity.CENTER);
        volRow.addView(volLabel);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int value, boolean fromUser) {
                volLabel.setText(value + "%");
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
                seeking = true;
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                if (MediaHub.active(MainActivity.this) != null) {
                    AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    am.setStreamVolume(AudioManager.STREAM_MUSIC,
                            Math.round(s.getProgress() * max / 100f), 0);
                } else {
                    try {
                        api.action(new JSONObject().put("type", "media").put("cmd", "vol").put("value", s.getProgress()));
                    } catch (JSONException ignored) {
                        // plain values
                    }
                }
            }
        });

        int pad = Ui.dp(this, 24);
        col.setPadding(pad, pad / 2, pad, pad / 2);
        col.addView(mediaTitle, new LinearLayout.LayoutParams(-1, -2));
        col.addView(mediaArtist, new LinearLayout.LayoutParams(-1, -2));
        col.addView(row);
        col.addView(volRow, new LinearLayout.LayoutParams(-1, -2));
        mediaHint = Ui.label(this, "", 13, Ui.DIM, false);
        mediaHint.setGravity(Gravity.CENTER);
        mediaHint.setPadding(0, Ui.dp(this, 14), 0, 0);
        mediaHint.setOnClickListener(v -> {
            try {
                startActivity(new Intent(
                        "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            } catch (ActivityNotFoundException ignored) {
                // settings door missing on this device
            }
        });
        col.addView(mediaHint);
        return scroller(col);
    }

    private View buildDeck() {
        deckGrid = grid(4);
        return scroller(deckGrid);
    }

    private View buildAi() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        col.addView(sectionTitle("ON THIS PC"));
        aiList = new LinearLayout(this);
        aiList.setOrientation(LinearLayout.VERTICAL);
        col.addView(aiList);

        col.addView(sectionTitle("AI PLATFORMS  \u00B7  tap: open here  \u00B7  hold: open on PC"));
        GridLayout g = grid(4);
        for (int i = 0; i < PLATFORMS.length; i++) {
            final String name = PLATFORMS[i][0];
            final String url = PLATFORMS[i][1];
            int color = Ui.PALETTE[i % Ui.PALETTE.length];

            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.box(this, Ui.CARD, 14));
            b.addView(centered(Ui.label(this, PLATFORMS[i][2], 26, color, true)));
            b.addView(centered(Ui.label(this, name, 12, Ui.TEXT, false)));
            b.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                if ("Muse".equals(name)) openMuseApp(url); else openHere(url);
            });
            b.setOnLongClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                act("openurl", "url", url);
                toast("Opening " + name + " on PC");
                return true;
            });
            cell(g, b, 76);
        }
        col.addView(g);
        return scroller(col);
    }

    private TextView sectionTitle(String s) {
        TextView t = Ui.label(this, s, 11, Ui.DIM, true);
        t.setLetterSpacing(0.1f);
        t.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), 0, Ui.dp(this, 6));
        return t;
    }

    private TextView centered(TextView t) {
        t.setGravity(Gravity.CENTER);
        return t;
    }

    /** Muse tile opens the installed Muse app (our conversation), web as fallback. */
    private void openMuseApp(String fallbackUrl) {
        Intent i = getPackageManager().getLaunchIntentForPackage("com.facebook.aura");
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } else {
            openHere(fallbackUrl);
        }
    }

    private void openHere(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast("No app can open " + url);
        }
    }

    // ------------------------------------------------------------------ state -> UI

    private void applyState(JSONObject s) {
        setStatus(true, s.optString("host") + "  \u00B7  " + s.optString("os"));

        JSONObject c = s.optJSONObject("cpu");
        if (c != null) {
            int pct = c.optInt("pct");
            int temp = c.optInt("temp");
            cpu.set(pct + "%", temp > 0 ? temp + "\u00B0C" : "", pct);
        } else {
            cpu.off("\u2014");
        }

        JSONObject g = s.optJSONObject("gpu");
        if (g != null) {
            int pct = g.optInt("pct");
            int temp = g.optInt("temp");
            double w = g.optDouble("watts", 0);
            String cap = (temp > 0 ? temp + "\u00B0C" : "") + (w > 0 ? "  \u00B7  " + Math.round(w) + " W" : "");
            gpu.set(pct + "%", cap, pct);
        } else {
            gpu.off("n/a");
        }

        JSONObject r = s.optJSONObject("ram");
        if (r != null) {
            int pct = r.optInt("pct");
            ram.set(pct + "%", String.format(Locale.US, "%.1f / %.1f GB",
                    r.optDouble("usedGb"), r.optDouble("totalGb")), pct);
        } else {
            ram.off("\u2014");
        }

        JSONObject n = s.optJSONObject("net");
        if (n != null) {
            double down = n.optDouble("downMBps");
            double up = n.optDouble("upMBps");
            net.set(String.format(Locale.US, "%.1f MB/s", down),
                    String.format(Locale.US, "\u2191 %.1f MB/s", up), (float) down);
        } else {
            net.off("\u2014");
        }

        JSONObject d = s.optJSONObject("disk");
        if (d != null) {
            int pct = d.optInt("pct");
            disk.set(pct + "%", "system drive", pct);
        } else {
            disk.off("\u2014");
        }

        applyMedia(s.optJSONObject("media"));
        applyDeck(s.optJSONArray("shortcuts"));
        applyAi(s.optJSONArray("ai"));
    }

    /** Phone-native Deck doors: torch and vibrate need no agent, no Termux:API. */
    private boolean nativeShortcut(String id) {
        try {
            if ("torch-on".equals(id) || "torch-off".equals(id)) {
                CameraManager cm = (CameraManager) getSystemService(CAMERA_SERVICE);
                for (String cid : cm.getCameraIdList()) {
                    Boolean flash = cm.getCameraCharacteristics(cid)
                            .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                    if (flash != null && flash) {
                        cm.setTorchMode(cid, "torch-on".equals(id));
                        return true;
                    }
                }
                toast("No flashlight on this device");
                return true;
            }
            if ("github".equals(id)) { openHere("https://github.com/genesacenas"); return true; }
        if ("facebook".equals(id)) { openHere("https://www.facebook.com"); return true; }
        if ("youtube".equals(id)) { openHere("https://www.youtube.com"); return true; }
        if ("vibrate".equals(id)) {
                Vibrator vib = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vib != null) {
                    vib.vibrate(VibrationEffect.createOneShot(
                            400, VibrationEffect.DEFAULT_AMPLITUDE));
                }
                return true;
            }
        } catch (Exception e) {
            toast("Shortcut failed: " + e.getMessage());
            return true;
        }
        return false;
    }

    private void mediaCmd(String cmd) {
        MediaController mc = MediaHub.active(this);
        if (mc == null) {
            act("media", "cmd", cmd);
            return;
        }
        MediaController.TransportControls tc = mc.getTransportControls();
        if ("playpause".equals(cmd)) {
            if (MediaHub.playing(mc)) tc.pause(); else tc.play();
        } else if ("next".equals(cmd)) {
            tc.skipToNext();
        } else if ("prev".equals(cmd)) {
            tc.skipToPrevious();
        } else if ("mute".equals(cmd)) {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_TOGGLE_MUTE, 0);
        }
        h.postDelayed(() -> applyMedia(null), 350);
    }

    private void applyMedia(JSONObject m) {
        MediaController mc = MediaHub.active(this);
        if (mediaHint != null) {
            mediaHint.setText(MediaHub.accessGranted(this) ? ""
                    : "Tap here to allow notification access \u2014 "
                    + "PanelBox then shows music playing on this phone.");
        }
        if (mc != null) {
            String t = MediaHub.title(mc);
            mediaTitle.setText(t.isEmpty() ? "Nothing playing" : t);
            mediaArtist.setText(MediaHub.artist(mc));
            playBtn.setText(MediaHub.playing(mc) ? "\u23F8" : "\u25B6");
            if (!seeking) {
                AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                if (max > 0) vol.setProgress(Math.round(cur * 100f / max));
            }
            return;
        }
        if (m == null) return;
        String title = m.optString("title", "");
        mediaTitle.setText(title.isEmpty() ? "Nothing playing" : title);
        mediaArtist.setText(m.optString("artist", ""));
        playBtn.setText(m.optBoolean("playing", false) ? "\u23F8" : "\u25B6");
        int v = m.optInt("volume", -1);
        if (v >= 0 && !seeking) vol.setProgress(v);
    }

    private void applyDeck(JSONArray arr) {
        if (arr == null) return;
        String sig = arr.toString();
        if (sig.equals(deckSig)) return;
        deckSig = sig;
        deckGrid.removeAllViews();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final String id = o.optString("id");
            LinearLayout b = new LinearLayout(this);
            b.setOrientation(LinearLayout.VERTICAL);
            b.setGravity(Gravity.CENTER);
            b.setBackground(Ui.box(this, Ui.CARD, 16));
            b.addView(centered(Ui.label(this, o.optString("icon", "\u25A3"), 28, Ui.PALETTE[i % Ui.PALETTE.length], false)));
            TextView name = centered(Ui.label(this, o.optString("label", id), 12, Ui.TEXT, false));
            name.setSingleLine(true);
            b.addView(name);
            b.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                v.setAlpha(0.4f);
                v.animate().alpha(1f).setDuration(220).start();
                if (!nativeShortcut(id)) act("shortcut", "id", id);
            });
            cell(deckGrid, b, 90);
        }
        if (arr.length() == 0) {
            TextView t = Ui.label(this, "No shortcuts yet. Edit ~/.panelbox/config.json on the PC.", 13, Ui.DIM, false);
            deckGrid.addView(t);
        }
    }

    private void applyAi(JSONArray arr) {
        if (arr == null) return;
        StringBuilder summary = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            String name = o.optString("name", id);
            boolean isRunning = o.optBoolean("running");
            long ago = o.optLong("activeAgo", -1);
            int sessions = o.optInt("sessions24h", 0);
            long tokens = o.optLong("tokens24h", 0);
            boolean active = ago >= 0 && ago < 60;

            TextView[] row = aiRows.get(id);
            if (row == null) {
                row = makeAiRow();
                aiRows.put(id, row);
            }
            row[0].setTextColor(active ? Ui.GREEN : (isRunning ? Ui.YELLOW : Ui.DIM));
            row[1].setText(name);
            List<String> bits = new ArrayList<>();
            bits.add(active ? "active now" : (isRunning ? "running" : "idle"));
            if (!active && ago >= 0) bits.add("last " + Ui.ago(ago));
            if (sessions > 0) bits.add(sessions + " sessions/24h");
            if (tokens > 0) bits.add(Ui.compact(tokens) + " tokens/24h");
            row[2].setText(TextUtils.join("  \u00B7  ", bits));

            if (active || isRunning) {
                summary.append(active ? "\u25CF " : "\u25D0 ").append(name)
                        .append(active ? "  active" : "  running").append('\n');
            }
        }
        aiSummary.setText(summary.length() == 0 ? "No AI tools running" : summary.toString().trim());
    }

    private TextView[] makeAiRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(Ui.box(this, Ui.CARD, 12));
        int p = Ui.dp(this, 12);
        row.setPadding(p, p, p, p);

        TextView dot = Ui.label(this, "\u25CF", 16, Ui.DIM, false);
        dot.setPadding(0, 0, Ui.dp(this, 10), 0);
        TextView name = Ui.label(this, "", 15, Ui.TEXT, true);
        TextView detail = Ui.label(this, "", 12, Ui.DIM, false);
        detail.setGravity(Gravity.END);

        row.addView(dot);
        row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(detail);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(Ui.dp(this, 5), Ui.dp(this, 3), Ui.dp(this, 5), Ui.dp(this, 3));
        aiList.addView(row, lp);
        return new TextView[]{dot, name, detail};
    }

    // ------------------------------------------------------------------ settings

    private EditText field(LinearLayout parent, String hint, String value, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(inputType);
        e.setSingleLine(true);
        parent.addView(e);
        return e;
    }

    private void showSettings() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 20);
        l.setPadding(p, p / 2, p, 0);

        final EditText eh = field(l, "PC address (192.168.x.x or 127.0.0.1)", api.host,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        final EditText ep = field(l, "Port", String.valueOf(api.port), InputType.TYPE_CLASS_NUMBER);
        final EditText et = field(l, "Token (printed by the PC agent)", api.token,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);

        TextView hint = Ui.label(this, "USB: run the agent with --usb, then use 127.0.0.1 here.", 12, Ui.DIM, false);
        hint.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 4));
        l.addView(hint);

        new AlertDialog.Builder(this)
                .setTitle("Connect to PC")
                .setView(l)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (dlg, which) -> {
                    int port = 8765;
                    try {
                        port = Integer.parseInt(ep.getText().toString().trim());
                    } catch (NumberFormatException ignored) {
                        // keep default
                    }
                    api.save(eh.getText().toString(), port, et.getText().toString());
                    setStatus(false, "Connecting\u2026");
                    h.removeCallbacks(pollR);
                    h.post(pollR);
                })
                .show();
    }
}
