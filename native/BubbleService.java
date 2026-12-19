package com.escutaai.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mantém a bolinha flutuante por cima dos outros apps (TikTok, Instagram...).
 * Ao tocar nela, grava pelo microfone e tenta reconhecer a música em 2s, 3,5s, 5,5s, 8s e 11s.
 */
public class BubbleService extends Service {
    public static final String ACTION_STOP = "com.escutaai.app.STOP_BUBBLE";
    public static volatile boolean running = false;

    private static final int RATE = 16000;
    private static final int[] TRIES = {2000, 3500, 5500, 8000, 11000};
    private static final String CHANNEL = "bolinha";

    private WindowManager wm;
    private BubbleView bubble;
    private WindowManager.LayoutParams bp;
    private View card, closeTarget;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newCachedThreadPool();

    private volatile boolean recording = false;
    private boolean busy = false, found = false;
    private int session = 0;
    private AudioRecord rec;
    private final ByteArrayOutputStream pcm = new ByteArrayOutputStream();

    private float dp(float v) { return v * getResources().getDisplayMetrics().density; }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        goForeground();
        running = true;
        if (bubble == null) addBubble();
        return START_NOT_STICKY;
    }

    // ---------- notificação obrigatória do Android ----------
    private void goForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Bolinha flutuante", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Mostra que a bolinha do Escuta Aí está ativa");
            nm.createNotificationChannel(ch);
        }
        int pf = Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0;
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, BubbleService.class).setAction(ACTION_STOP), pf);
        PendingIntent open = PendingIntent.getActivity(this, 2,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), pf);
        Notification n = new NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Escuta Aí está pronto")
                .setContentText("Toque na bolinha para descobrir a música")
                .setContentIntent(open)
                .addAction(0, "Desligar bolinha", stop)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(1, n);
        }
    }

    private int overlayType() {
        return Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
    }

    // ---------- a bolinha ----------
    private void addBubble() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        bubble = new BubbleView(this);
        int size = (int) dp(104);
        bp = new WindowManager.LayoutParams(size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        bp.gravity = Gravity.TOP | Gravity.START;
        DisplayMetrics dm = getResources().getDisplayMetrics();
        bp.x = dm.widthPixels - size + (int) dp(14);
        bp.y = (int) (dm.heightPixels * 0.35);
        bubble.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX(); sy = e.getRawY(); ox = bp.x; oy = bp.y; moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                        if (!moved && Math.hypot(dx, dy) > dp(10)) { moved = true; showCloseTarget(true); }
                        if (moved) {
                            bp.x = ox + (int) dx; bp.y = oy + (int) dy;
                            try { wm.updateViewLayout(bubble, bp); } catch (Exception ignored) {}
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (moved) {
                            boolean close = nearCloseTarget();
                            showCloseTarget(false);
                            if (close) { stopSelf(); return true; }
                            snapToEdge();
                        } else {
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                            onTap();
                        }
                        return true;
                }
                return false;
            }
        });
        wm.addView(bubble, bp);
    }

    private void snapToEdge() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int size = bp.width;
        int center = bp.x + size / 2;
        bp.x = center < dm.widthPixels / 2 ? -(int) dp(14) : dm.widthPixels - size + (int) dp(14);
        try { wm.updateViewLayout(bubble, bp); } catch (Exception ignored) {}
    }

    // alvo "✕" na parte de baixo para fechar arrastando
    private void showCloseTarget(boolean show) {
        if (show && closeTarget == null) {
            TextView t = new TextView(this);
            t.setText("✕");
            t.setTextColor(0xFFFFFFFF);
            t.setTextSize(22);
            t.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xCC120A24);
            g.setStroke((int) dp(2), 0xFFFFFFFF);
            t.setBackground(g);
            int s = (int) dp(64);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(s, s, overlayType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                    PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            p.y = (int) dp(60);
            closeTarget = t;
            try { wm.addView(t, p); } catch (Exception ignored) { closeTarget = null; }
        } else if (!show && closeTarget != null) {
            try { wm.removeView(closeTarget); } catch (Exception ignored) {}
            closeTarget = null;
        }
    }

    private boolean nearCloseTarget() {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float bx = bp.x + bp.width / 2f, by = bp.y + bp.height / 2f;
        float tx = dm.widthPixels / 2f, ty = dm.heightPixels - dp(60) - dp(32);
        return Math.hypot(bx - tx, by - ty) < dp(110);
    }

    // ---------- ouvir ----------
    private void onTap() {
        if (busy) { cancel("Cancelado"); return; }
        removeCard();
        startListening();
    }

    private void startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Abra o Escuta Aí e permita o microfone");
            return;
        }
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE * 2));
            rec.startRecording();
        } catch (Exception e) {
            toast("Não consegui abrir o microfone");
            releaseRec();
            return;
        }
        synchronized (pcm) { pcm.reset(); }
        busy = true; found = false; recording = true;
        final int sess = ++session;
        bubble.setListening(true);

        final AudioRecord r = rec;
        pool.execute(() -> {
            byte[] buf = new byte[4096];
            while (recording && session == sess) {
                int n = r.read(buf, 0, buf.length);
                if (n > 0) synchronized (pcm) { pcm.write(buf, 0, n); }
            }
        });

        for (int i = 0; i < TRIES.length; i++) {
            final boolean last = i == TRIES.length - 1;
            ui.postDelayed(() -> attempt(sess, last), TRIES[i]);
        }
    }

    private void attempt(int sess, boolean last) {
        if (sess != session || !busy || found) return;
        if (last) { recording = false; releaseRec(); }
        final byte[] data;
        synchronized (pcm) { data = pcm.toByteArray(); }
        if (data.length < RATE) { if (last) finishNotFound(sess); return; }
        pool.execute(() -> {
            JSONObject res = null; String err = null;
            try { res = query(wav(data)); } catch (Exception e) { err = "offline"; }
            final JSONObject fr = res; final String fe = err;
            ui.post(() -> handle(sess, last, fr, fe));
        });
    }

    private void handle(int sess, boolean last, JSONObject res, String err) {
        if (sess != session || !busy || found) return;
        try {
            if (err == null && res != null) {
                if ("error".equals(res.optString("status"))) {
                    JSONObject e = res.optJSONObject("error");
                    String msg = e != null ? e.optString("error_message", "erro") : "erro";
                    stopListening();
                    toast(msg.toLowerCase().contains("token") || msg.toLowerCase().contains("limit")
                            ? "Problema com a chave da API. Abra o app para conferir."
                            : "Erro: " + msg);
                    return;
                }
                JSONObject song = res.optJSONObject("result");
                if (song != null) {
                    found = true;
                    stopListening();
                    bubble.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    JSONObject item = pack(song);
                    save(item);
                    showCard(item);
                    return;
                }
            }
            if (last) {
                if (err != null) { stopListening(); toast("Sem internet. Tente de novo."); }
                else finishNotFound(sess);
            }
        } catch (Exception e) {
            stopListening();
            toast("Algo deu errado. Tente de novo.");
        }
    }

    private void finishNotFound(int sess) {
        if (sess != session) return;
        stopListening();
        toast("Não reconheci. Aumente o volume e tente de novo.");
    }

    private void cancel(String msg) {
        session++;
        stopListening();
        toast(msg);
    }

    private void stopListening() {
        busy = false; recording = false;
        releaseRec();
        if (bubble != null) bubble.setListening(false);
    }

    private void releaseRec() {
        AudioRecord r = rec; rec = null;
        if (r != null) {
            try { r.stop(); } catch (Exception ignored) {}
            try { r.release(); } catch (Exception ignored) {}
        }
    }

    // ---------- AudD ----------
    private static byte[] wav(byte[] data) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(data.length + 44);
        int byteRate = RATE * 2;
        writeStr(o, "RIFF"); writeInt(o, 36 + data.length); writeStr(o, "WAVE");
        writeStr(o, "fmt "); writeInt(o, 16); writeShort(o, 1); writeShort(o, 1);
        writeInt(o, RATE); writeInt(o, byteRate); writeShort(o, 2); writeShort(o, 16);
        writeStr(o, "data"); writeInt(o, data.length);
        o.write(data, 0, data.length);
        return o.toByteArray();
    }
    private static void writeStr(ByteArrayOutputStream o, String s) { byte[] b = s.getBytes(StandardCharsets.US_ASCII); o.write(b, 0, b.length); }
    private static void writeInt(ByteArrayOutputStream o, int v) { o.write(v & 0xff); o.write((v >> 8) & 0xff); o.write((v >> 16) & 0xff); o.write((v >> 24) & 0xff); }
    private static void writeShort(ByteArrayOutputStream o, int v) { o.write(v & 0xff); o.write((v >> 8) & 0xff); }

    private JSONObject query(byte[] audio) throws Exception {
        String key = prefs().getString("key", "");
        String b = "----EscutaAi" + System.nanoTime();
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.audd.io/").openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(20000);
        c.setDoOutput(true); c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + b);
        try (DataOutputStream out = new DataOutputStream(c.getOutputStream())) {
            if (!key.isEmpty()) field(out, b, "api_token", key);
            field(out, b, "return", "apple_music,spotify,deezer");
            out.writeBytes("--" + b + "\r\n");
            out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"gravacao.wav\"\r\n");
            out.writeBytes("Content-Type: audio/wav\r\n\r\n");
            out.write(audio);
            out.writeBytes("\r\n--" + b + "--\r\n");
        }
        InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        byte[] buf = new byte[4096]; int n;
        while ((n = in.read(buf)) > 0) body.write(buf, 0, n);
        in.close(); c.disconnect();
        return new JSONObject(body.toString("UTF-8"));
    }
    private static void field(DataOutputStream out, String b, String name, String value) throws Exception {
        out.writeBytes("--" + b + "\r\n");
        out.writeBytes("Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n");
        out.write(value.getBytes(StandardCharsets.UTF_8));
        out.writeBytes("\r\n");
    }

    // ---------- resultado ----------
    private JSONObject pack(JSONObject s) throws Exception {
        JSONObject x = new JSONObject();
        x.put("t", s.optString("title"));
        x.put("a", s.optString("artist"));
        x.put("al", s.optString("album"));
        String rd = s.optString("release_date");
        x.put("y", rd.length() >= 4 ? rd.substring(0, 4) : "");
        String img = "";
        JSONObject am = s.optJSONObject("apple_music");
        if (am != null && am.optJSONObject("artwork") != null) {
            img = am.optJSONObject("artwork").optString("url").replace("{w}", "300").replace("{h}", "300");
        }
        JSONObject sp = s.optJSONObject("spotify");
        if (img.isEmpty() && sp != null && sp.optJSONObject("album") != null) {
            JSONArray imgs = sp.optJSONObject("album").optJSONArray("images");
            if (imgs != null && imgs.length() > 0) img = imgs.optJSONObject(0).optString("url");
        }
        x.put("img", img);
        x.put("sp", sp != null && sp.optJSONObject("external_urls") != null ? sp.optJSONObject("external_urls").optString("spotify") : "");
        x.put("am", am != null ? am.optString("url") : "");
        JSONObject dz = s.optJSONObject("deezer");
        x.put("dz", dz != null ? dz.optString("link") : "");
        x.put("sl", s.optString("song_link"));
        x.put("d", System.currentTimeMillis());
        return x;
    }

    private SharedPreferences prefs() { return getSharedPreferences("escutaai", Context.MODE_PRIVATE); }

    // guarda para o histórico do app
    private void save(JSONObject item) {
        try {
            JSONArray arr = new JSONArray(prefs().getString("results", "[]"));
            arr.put(item);
            prefs().edit().putString("results", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private void showCard(JSONObject x) {
        removeCard();
        final String title = x.optString("t"), artist = x.optString("a");
        final String q = enc(artist + " " + title);
        final String spotify = x.optString("sp").isEmpty() ? "https://open.spotify.com/search/" + q : x.optString("sp");
        final String youtube = "https://www.youtube.com/results?search_query=" + q;
        final String share = !x.optString("sl").isEmpty() ? x.optString("sl") : spotify;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) dp(14);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF21F1438);
        bg.setCornerRadius(dp(20));
        box.setBackground(bg);
        box.setElevation(dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        final ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable cbg = new GradientDrawable();
        cbg.setColor(0xFF2C1F4E); cbg.setCornerRadius(dp(10));
        cover.setBackground(cbg);
        cover.setClipToOutline(true);
        int cs = (int) dp(60);
        top.addView(cover, new LinearLayout.LayoutParams(cs, cs));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding((int) dp(12), 0, (int) dp(4), 0);
        TextView found = new TextView(this);
        found.setText("🎶 Música encontrada");
        found.setTextColor(0xFFFFB03A); found.setTextSize(12);
        TextView t = new TextView(this);
        t.setText(title); t.setTextColor(0xFFFFFFFF); t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD); t.setMaxLines(2);
        TextView a = new TextView(this);
        a.setText(artist); a.setTextColor(0xFFB9ACD9); a.setTextSize(14); a.setMaxLines(1);
        texts.addView(found); texts.addView(t); texts.addView(a);
        top.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(this);
        close.setText("✕"); close.setTextColor(0xFFFFFFFF); close.setTextSize(18);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> removeCard());
        int closeSize = (int) dp(40);
        top.addView(close, new LinearLayout.LayoutParams(closeSize, closeSize));
        box.addView(top);

        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, (int) dp(12), 0, 0);
        row.addView(button("Spotify", 0xFF1DB954, 0xFFFFFFFF, v -> open(spotify)), weight());
        row.addView(button("YouTube", 0xFFFF0033, 0xFFFFFFFF, v -> open(youtube)), weight());
        row.addView(button("Outro app", 0xFFFFFFFF, 0xFF120A24, v -> shareTo(title, artist, share)), weight());
        box.addView(row);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                dm.widthPixels - (int) dp(24), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        p.y = (int) dp(48);
        card = box;
        try { wm.addView(box, p); } catch (Exception e) { card = null; }

        final String img = x.optString("img");
        if (!img.isEmpty()) {
            pool.execute(() -> {
                try {
                    HttpURLConnection c = (HttpURLConnection) new URL(img).openConnection();
                    c.setConnectTimeout(8000); c.setReadTimeout(8000);
                    final Bitmap bmp = BitmapFactory.decodeStream(c.getInputStream());
                    c.disconnect();
                    if (bmp != null) ui.post(() -> cover.setImageBitmap(bmp));
                } catch (Exception ignored) {}
            });
        }
        // some sozinho depois de 25 segundos
        final View shown = box;
        ui.postDelayed(() -> { if (card == shown) removeCard(); }, 25000);
    }

    private LinearLayout.LayoutParams weight() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) dp(44), 1f);
        lp.setMargins((int) dp(3), 0, (int) dp(3), 0);
        return lp;
    }

    private TextView button(String text, int bgColor, int fg, View.OnClickListener l) {
        TextView b = new TextView(this);
        b.setText(text); b.setTextColor(fg); b.setTextSize(14);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bgColor); g.setCornerRadius(dp(22));
        b.setBackground(g);
        b.setOnClickListener(l);
        return b;
    }

    private void open(String url) {
        removeCard();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) { toast("Não encontrei um app para abrir"); }
    }

    private void shareTo(String title, String artist, String link) {
        removeCard();
        try { startActivity(musicChooser(this, title, artist)); }
        catch (Exception e) { toast("Não consegui abrir a lista de apps"); }
    }

    /**
     * Lista de apps de música para abrir a faixa:
     * 1) apps que abrem links do YouTube Music (YouTube Music, InnerTune, Metrolist...)
     * 2) apps que aceitam o pedido padrão do Android "tocar esta música" (Spotify, Deezer...)
     * 3) por último, compartilhar o nome + link em qualquer app.
     */
    static Intent musicChooser(Context ctx, String title, String artist) {
        String q = enc(artist + " " + title);
        String ytm = "https://music.youtube.com/search?q=" + q;

        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(ytm));

        Intent play = new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        play.putExtra(android.app.SearchManager.QUERY, artist + " " + title);
        play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio");
        play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_ARTIST, artist);
        play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE, title);

        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_TEXT, title + " — " + artist + " " + ytm);

        Intent chooser = Intent.createChooser(view, "Abrir \"" + title + "\" com");
        java.util.List<Intent> extra = new java.util.ArrayList<>();
        // um item por app que aceita "tocar esta música"
        for (android.content.pm.ResolveInfo ri : ctx.getPackageManager().queryIntentActivities(play, 0)) {
            Intent i = new Intent(play);
            i.setClassName(ri.activityInfo.packageName, ri.activityInfo.name);
            extra.add(i);
        }
        extra.add(send);
        chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extra.toArray(new Intent[0]));
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return chooser;
    }

    private void removeCard() {
        if (card != null) {
            try { wm.removeView(card); } catch (Exception ignored) {}
            card = null;
        }
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    @Override
    public void onDestroy() {
        running = false;
        session++;
        stopListening();
        removeCard();
        showCloseTarget(false);
        if (bubble != null) { try { wm.removeView(bubble); } catch (Exception ignored) {} bubble = null; }
        pool.shutdownNow();
        super.onDestroy();
    }
}
