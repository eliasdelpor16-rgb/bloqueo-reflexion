package com.bloqueo.reflexion;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

/** Se muestra encima de una app bloqueada durante una sesión de concentración. Siempre permite volver o terminar. */
public class AppBloqueadaActivity extends Activity {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView tiempo, mensaje;
    private long fin;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        if (android.os.Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setGravity(Gravity.CENTER);
        raiz.setBackgroundColor(0xFF0D0C12);
        int p = (int) (28 * getResources().getDisplayMetrics().density);
        raiz.setPadding(p, p, p, p);

        TextView titulo = texto("Aplicación bloqueada", 26, true);
        mensaje = texto("", 16, false);
        tiempo = texto("", 44, true);
        tiempo.setContentDescription("Tiempo restante de la sesión");
        raiz.addView(titulo);
        raiz.addView(mensaje);
        raiz.addView(tiempo);

        Button volver = boton("Volver al inicio", true);
        volver.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { inicio(); }
        });
        Button terminar = boton("Terminar la sesión", false);
        terminar.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { terminarSesion(); }
        });
        raiz.addView(volver);
        raiz.addView(terminar);
        setContentView(raiz);
        leer(getIntent());
    }

    private TextView texto(String t, int sp, boolean negrita) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(Color.WHITE);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        v.setGravity(Gravity.CENTER);
        if (negrita) v.setTypeface(v.getTypeface(), android.graphics.Typeface.BOLD);
        v.setPadding(0, 0, 0, (int) (14 * getResources().getDisplayMetrics().density));
        return v;
    }

    private Button boton(String t, boolean principal) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setMinHeight((int) (52 * getResources().getDisplayMetrics().density));
        b.setTextColor(principal ? 0xFF000000 : 0xFFFFFFFF);
        b.setBackgroundColor(principal ? 0xFFFFFFFF : 0xFF2C2C2E);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (12 * getResources().getDisplayMetrics().density);
        b.setLayoutParams(lp);
        return b;
    }

    private void leer(Intent i) {
        String app = i.getStringExtra("app"), objetivo = i.getStringExtra("objetivo");
        fin = i.getLongExtra("fin", 0);
        mensaje.setText((app == null ? "Esta app" : app) + " está bloqueada durante tu sesión"
                + (objetivo == null || objetivo.isEmpty() ? "." : ": «" + objetivo + "»."));
        h.removeCallbacks(reloj);
        h.post(reloj);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        leer(intent);
    }

    private final Runnable reloj = new Runnable() {
        @Override
        public void run() {
            long r = Math.max(0, (fin - System.currentTimeMillis()) / 1000);
            tiempo.setText(String.format("%d:%02d", r / 60, r % 60));
            if (r == 0) { finish(); return; }
            h.postDelayed(this, 1000);
        }
    };

    private void inicio() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(i);
        finish();
    }

    private void terminarSesion() {
        try {
            JSONObject r = new JSONObject(Nucleo.logica(this).api("POST", "/api/foco/terminar", "{}"));
            if (!r.optBoolean("ok", true)) {
                mensaje.setText(r.optString("error", "No se pudo terminar la sesión."));
                return;
            }
        } catch (Exception e) {
            // se vuelve al inicio de todos modos
        }
        inicio();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        inicio(); // atrás no devuelve a la app bloqueada
    }

    @Override
    protected void onDestroy() {
        h.removeCallbacks(reloj);
        super.onDestroy();
    }
}
