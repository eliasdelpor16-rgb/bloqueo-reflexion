package com.bloqueo.reflexion;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

/** Lo que las páginas (HTML) pueden pedirle a la app. En las páginas se usa como "Android". */
public class Puente {
    private final Activity act;
    private final Logica lg;

    Puente(Activity a) {
        act = a;
        lg = Nucleo.logica(a);
    }

    static void configurar(WebView w, Puente puente) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        w.setBackgroundColor(0xFF0D0C12);
        w.addJavascriptInterface(puente, "Android");
        w.setWebChromeClient(new WebChromeClient());
        w.setWebViewClient(new WebViewClient());
    }

    @JavascriptInterface
    public String api(String metodo, String url, String cuerpo) {
        return lg.api(metodo, url, cuerpo);
    }

    @JavascriptInterface
    public String mediaDir() {
        return lg.carpetaMedia().getAbsolutePath();
    }

    @JavascriptInterface
    public void elegirArchivos() {
        if (act instanceof MainActivity) ((MainActivity) act).elegirArchivos();
    }

    @JavascriptInterface
    public void cerrarBloqueo(String destino) {
        if (act instanceof LockActivity) ((LockActivity) act).cerrar(destino);
    }

    @JavascriptInterface
    public String permisos() {
        JSONObject o = new JSONObject();
        try {
            NotificationManager nm = (NotificationManager) act.getSystemService(Context.NOTIFICATION_SERVICE);
            o.put("overlay", Settings.canDrawOverlays(act));
            o.put("notif", nm.areNotificationsEnabled());
            boolean pantalla = true;
            if (Build.VERSION.SDK_INT >= 34) {
                pantalla = (Boolean) NotificationManager.class.getMethod("canUseFullScreenIntent").invoke(nm);
            }
            o.put("pantalla", pantalla);
            PowerManager pm = (PowerManager) act.getSystemService(Context.POWER_SERVICE);
            o.put("bateria", pm.isIgnoringBatteryOptimizations(act.getPackageName()));
        } catch (Exception e) {
            // se devuelve lo que se alcanzó a leer
        }
        return o.toString();
    }

    @JavascriptInterface
    public void abrirAjuste(String cual) {
        String pk = act.getPackageName();
        Intent i;
        if ("overlay".equals(cual)) {
            i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + pk));
        } else if ("notif".equals(cual)) {
            i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pk);
        } else if ("pantalla".equals(cual)) {
            i = new Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT", Uri.parse("package:" + pk));
        } else {
            i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
        }
        try {
            act.startActivity(i);
        } catch (Exception e) {
            try {
                act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pk)));
            } catch (Exception x) {
                // sin pantalla de ajustes disponible
            }
        }
    }
}
