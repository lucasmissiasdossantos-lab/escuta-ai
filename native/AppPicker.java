package com.escutaai.app;

import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lista "Abrir com" do Escuta Aí: mostra TODOS os apps do celular que conseguem abrir a música
 * (apps de YouTube/YouTube Music, Spotify, players e, no fim, apps para enviar o nome da música).
 */
public class AppPicker {

    static class Entry {
        CharSequence label;
        Drawable icon;
        Intent intent;
        String kind;
    }

    /** overlay = true quando chamado pela bolinha (por cima de outros apps). */
    public static void show(final Context ctx, final boolean overlay, final String title, final String artist,
                            final String songLink, final String spotify) {
        final Handler ui = new Handler(Looper.getMainLooper());
        Toast.makeText(ctx, "Procurando apps para abrir…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final String yt = findYoutubeId(songLink);
            final List<Entry> list = entries(ctx, title, artist, yt, spotify);
            ui.post(() -> dialog(ctx, overlay, title, list));
        }).start();
    }

    private static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    /** Procura o vídeo da música no YouTube a partir da página de links que o AudD devolve. */
    static String findYoutubeId(String songLink) {
        if (songLink == null || songLink.isEmpty()) return null;
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(songLink).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(5000);
            c.setReadTimeout(5000);
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Mobile Safari/537.36");
            InputStream in = c.getInputStream();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0 && body.size() < 2_000_000) body.write(buf, 0, n);
            in.close();
            c.disconnect();
            Matcher m = Pattern.compile("(?:youtube\\.com/watch\\?v=|youtu\\.be/|youtube\\.com/embed/)([A-Za-z0-9_-]{11})")
                    .matcher(body.toString("UTF-8"));
            return m.find() ? m.group(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Monta o pedido para abrir a música num tipo de app (YouTube Music, YouTube, Spotify...). */
    static Intent build(String kind, String title, String artist, String yt, String spotify) {
        String q = enc(artist + " " + title);
        String ytm = yt != null ? "https://music.youtube.com/watch?v=" + yt : "https://music.youtube.com/search?q=" + q;
        String ytv = yt != null ? "https://www.youtube.com/watch?v=" + yt : "https://www.youtube.com/results?search_query=" + q;
        String sp = spotify != null && !spotify.isEmpty() ? spotify : "https://open.spotify.com/search/" + q;
        switch (kind) {
            case "ytm": return new Intent(Intent.ACTION_VIEW, Uri.parse(ytm));
            case "ytv": return new Intent(Intent.ACTION_VIEW, Uri.parse(ytv));
            case "sp": return new Intent(Intent.ACTION_VIEW, Uri.parse(sp));
            case "dz": return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.deezer.com/search/" + q));
            case "play": {
                Intent play = new Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
                play.putExtra(android.app.SearchManager.QUERY, artist + " " + title);
                play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/audio");
                play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_ARTIST, artist);
                play.putExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE, title);
                return play;
            }
            default: {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, title + " — " + artist + "\n" + ytv);
                return send;
            }
        }
    }

    static List<Entry> entries(Context ctx, String title, String artist, String yt, String spotify) {
        PackageManager pm = ctx.getPackageManager();
        // navegadores aparecem só se nada mais abrir o link
        Set<String> browsers = new HashSet<>();
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/")), PackageManager.MATCH_DEFAULT_ONLY)) {
            browsers.add(ri.activityInfo.packageName);
        }
        LinkedHashMap<String, Entry> map = new LinkedHashMap<>();
        for (String k : new String[]{"ytm", "ytv", "sp", "dz"}) add(ctx, pm, map, build(k, title, artist, yt, spotify), k, browsers);
        add(ctx, pm, map, build("play", title, artist, yt, spotify), "play", null);
        add(ctx, pm, map, build("send", title, artist, yt, spotify), "send", null);
        return new ArrayList<>(map.values());
    }

    private static void add(Context ctx, PackageManager pm, LinkedHashMap<String, Entry> map, Intent base, String kind, Set<String> skip) {
        List<ResolveInfo> list;
        try { list = pm.queryIntentActivities(base, PackageManager.MATCH_DEFAULT_ONLY); }
        catch (Exception e) { return; }
        for (ResolveInfo ri : list) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(ctx.getPackageName()) || map.containsKey(pkg)) continue;
            if (skip != null && skip.contains(pkg)) continue;
            Entry e = new Entry();
            e.label = ri.loadLabel(pm);
            e.icon = ri.loadIcon(pm);
            e.intent = new Intent(base);
            e.intent.setClassName(pkg, ri.activityInfo.name);
            e.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            e.kind = kind;
            map.put(pkg, e);
        }
    }


    // ---------- app padrão ----------
    private static android.content.SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences("escutaai", Context.MODE_PRIVATE);
    }

    /** Nome do app padrão, ou "" se não tiver. */
    public static String favoriteLabel(Context ctx) {
        android.content.SharedPreferences p = prefs(ctx);
        String pkg = p.getString("fav_pkg", "");
        if (pkg.isEmpty()) return "";
        try { ctx.getPackageManager().getPackageInfo(pkg, 0); }
        catch (Exception e) { clearFavorite(ctx); return ""; }  // app foi desinstalado
        return p.getString("fav_label", "");
    }

    public static void clearFavorite(Context ctx) {
        prefs(ctx).edit().remove("fav_pkg").remove("fav_cls").remove("fav_kind").remove("fav_label").apply();
    }

    private static void saveFavorite(Context ctx, Entry e) {
        prefs(ctx).edit()
                .putString("fav_pkg", e.intent.getComponent().getPackageName())
                .putString("fav_cls", e.intent.getComponent().getClassName())
                .putString("fav_kind", e.kind)
                .putString("fav_label", e.label.toString())
                .apply();
    }

    /** Abre a música direto no app padrão. */
    public static void openFavorite(final Context ctx, final boolean overlay, final String title, final String artist,
                                    final String songLink, final String spotify) {
        android.content.SharedPreferences p = prefs(ctx);
        final String pkg = p.getString("fav_pkg", ""), cls = p.getString("fav_cls", ""), kind = p.getString("fav_kind", "send");
        if (pkg.isEmpty()) { show(ctx, overlay, title, artist, songLink, spotify); return; }
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            String yt = (kind.equals("ytm") || kind.equals("ytv") || kind.equals("send")) ? findYoutubeId(songLink) : null;
            final Intent i = build(kind, title, artist, yt, spotify);
            i.setClassName(pkg, cls);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ui.post(() -> {
                try { ctx.startActivity(i); }
                catch (Exception e) { clearFavorite(ctx); Toast.makeText(ctx, "Não consegui abrir o app padrão. Escolha outro.", Toast.LENGTH_SHORT).show(); }
            });
        }).start();
    }

    private static void dialog(final Context ctx, boolean overlay, String title, final List<Entry> list) {
        if (list.isEmpty()) {
            Toast.makeText(ctx, "Nenhum app encontrado para abrir a música", Toast.LENGTH_SHORT).show();
            return;
        }
        final float d = ctx.getResources().getDisplayMetrics().density;
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return list.size(); }
            @Override public Object getItem(int i) { return list.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View convert, ViewGroup parent) {
                LinearLayout row = new LinearLayout(ctx);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding((int) (20 * d), (int) (10 * d), (int) (20 * d), (int) (10 * d));
                ImageView icon = new ImageView(ctx);
                icon.setImageDrawable(list.get(i).icon);
                row.addView(icon, new LinearLayout.LayoutParams((int) (40 * d), (int) (40 * d)));
                TextView label = new TextView(ctx);
                label.setText(list.get(i).label);
                label.setTextSize(16);
                label.setPadding((int) (16 * d), 0, 0, 0);
                row.addView(label);
                return row;
            }
        };
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.VERTICAL);
        final android.widget.ListView lv = new android.widget.ListView(ctx);
        lv.setAdapter(adapter);
        // altura da lista: até 7 apps, no máximo 60% da tela
        int maxH = (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.6);
        int listH = Math.min(maxH, (int) (Math.min(list.size(), 7) * 62 * d));
        wrap.addView(lv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, listH));
        final android.widget.CheckBox always = new android.widget.CheckBox(ctx);
        always.setText("Sempre usar este app");
        always.setTextSize(15);
        always.setChecked(true);
        always.setPadding((int) (8 * d), (int) (12 * d), 0, (int) (12 * d));
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cbp.setMargins((int) (16 * d), 0, (int) (16 * d), 0);
        wrap.addView(always, cbp);

        final AlertDialog dlg = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Abrir \"" + title + "\" com")
                .setView(wrap)
                .setNegativeButton("Cancelar", null)
                .create();
        lv.setOnItemClickListener((parent, view, which, id) -> {
            Entry e = list.get(which);
            if (always.isChecked()) {
                saveFavorite(ctx, e);
                Toast.makeText(ctx, e.label + " virou o seu app padrão", Toast.LENGTH_SHORT).show();
            }
            dlg.dismiss();
            try { ctx.startActivity(e.intent); }
            catch (Exception ex) { Toast.makeText(ctx, "Não consegui abrir esse app", Toast.LENGTH_SHORT).show(); }
        });
        if (overlay && dlg.getWindow() != null) {
            dlg.getWindow().setType(Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE);
        }
        dlg.show();
    }
}
