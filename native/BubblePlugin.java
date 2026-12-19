package com.escutaai.app;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/** Ponte entre o app (JavaScript) e a bolinha flutuante. */
@CapacitorPlugin(
    name = "Bubble",
    permissions = {
        @Permission(strings = { Manifest.permission.RECORD_AUDIO }, alias = "microphone"),
        @Permission(strings = { "android.permission.POST_NOTIFICATIONS" }, alias = "notifications")
    }
)
public class BubblePlugin extends Plugin {

    private boolean canOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(getContext());
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject r = new JSObject();
        r.put("overlay", canOverlay());
        r.put("running", BubbleService.running);
        call.resolve(r);
    }

    @PluginMethod
    public void openOverlaySettings(PluginCall call) {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getContext().getPackageName()));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        getContext().startActivity(i);
        call.resolve();
    }

    @PluginMethod
    public void setKey(PluginCall call) {
        getContext().getSharedPreferences("escutaai", Context.MODE_PRIVATE)
                .edit().putString("key", call.getString("key", "")).apply();
        call.resolve();
    }

    @PluginMethod
    public void start(PluginCall call) {
        if (getPermissionState("microphone") != PermissionState.GRANTED) {
            requestPermissionForAlias("microphone", call, "micCallback");
            return;
        }
        askNotificationsThenStart(call);
    }

    @PermissionCallback
    private void micCallback(PluginCall call) {
        if (getPermissionState("microphone") == PermissionState.GRANTED) {
            askNotificationsThenStart(call);
        } else {
            call.reject("Preciso da permissão do microfone para a bolinha funcionar.");
        }
    }

    private void askNotificationsThenStart(PluginCall call) {
        if (Build.VERSION.SDK_INT >= 33 && getPermissionState("notifications") != PermissionState.GRANTED) {
            requestPermissionForAlias("notifications", call, "notifCallback");
            return;
        }
        launch(call);
    }

    @PermissionCallback
    private void notifCallback(PluginCall call) {
        launch(call); // funciona mesmo sem a notificação liberada
    }

    private void launch(PluginCall call) {
        if (!canOverlay()) {
            call.reject("Falta permitir \"Sobrepor a outros apps\".");
            return;
        }
        try {
            ContextCompat.startForegroundService(getContext(), new Intent(getContext(), BubbleService.class));
            call.resolve();
        } catch (Exception e) {
            call.reject("Não consegui ligar a bolinha: " + e.getMessage());
        }
    }

    @PluginMethod
    public void stop(PluginCall call) {
        getContext().stopService(new Intent(getContext(), BubbleService.class));
        call.resolve();
    }

    /** Abre a lista "Abrir com" do Escuta Aí. */
    @PluginMethod
    public void openWith(PluginCall call) {
        final String t = call.getString("title", ""), a = call.getString("artist", "");
        final String sl = call.getString("songLink", ""), sp = call.getString("spotify", "");
        getActivity().runOnUiThread(() -> AppPicker.show(getActivity(), false, t, a, sl, sp));
        call.resolve();
    }

    @PluginMethod
    public void getFavorite(PluginCall call) {
        JSObject r = new JSObject();
        r.put("label", AppPicker.favoriteLabel(getContext()));
        call.resolve(r);
    }

    @PluginMethod
    public void clearFavorite(PluginCall call) {
        AppPicker.clearFavorite(getContext());
        call.resolve();
    }

    @PluginMethod
    public void openFavorite(PluginCall call) {
        final String t = call.getString("title", ""), a = call.getString("artist", "");
        final String sl = call.getString("songLink", ""), sp = call.getString("spotify", "");
        getActivity().runOnUiThread(() -> AppPicker.openFavorite(getActivity(), false, t, a, sl, sp));
        call.resolve();
    }

    /** Devolve as músicas achadas pela bolinha (para o histórico) e limpa a lista. */
    @PluginMethod
    public void takeResults(PluginCall call) {
        android.content.SharedPreferences p = getContext().getSharedPreferences("escutaai", Context.MODE_PRIVATE);
        String items = p.getString("results", "[]");
        int used;
        synchronized (BubbleService.class) {
            used = p.getInt("used", 0);
            p.edit().putString("results", "[]").putInt("used", 0).apply();
        }
        JSObject r = new JSObject();
        r.put("items", items);
        r.put("used", used);
        call.resolve(r);
    }
}
