package com.bloqueo.reflexion;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebView;

/** Pantalla de bloqueo: se muestra encima de todo y carga bloqueo.html. */
public class LockActivity extends Activity {
    private WebView web;
    private Logica lg;
    private boolean fijado = false;
    private boolean saliendo = false;

    @Override
    @SuppressWarnings("deprecation")
    protected void onCreate(Bundle estado) {
        super.onCreate(estado);
        lg = Nucleo.logica(this);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        web = new WebView(this);
        setContentView(web);
        Puente.configurar(web, new Puente(this));
        web.loadUrl("file:///android_asset/bloqueo.html");
    }

    @SuppressWarnings("deprecation")
    private void inmersivo() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) inmersivo();
    }

    @Override
    protected void onResume() {
        super.onResume();
        inmersivo();
        Lanzador.quitarAviso(this);
        if (!lg.bloqueoActivo()) {
            cerrar("");
            return;
        }
        // fija la pantalla (Android pide confirmación la primera vez que se fija)
        if (!fijado) {
            fijado = true;
            try {
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                if (am.getLockTaskModeState() == ActivityManager.LOCK_TASK_MODE_NONE) startLockTask();
            } catch (Exception e) {
                // si no se puede fijar, el bloqueo sigue funcionando sin fijar
            }
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // si se salió sin terminar el bloqueo, se intenta volver al frente
        if (!saliendo && lg.bloqueoActivo()) Lanzador.lanzar(this);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // el botón atrás no sale mientras haya un bloqueo en curso
        if (!lg.bloqueoActivo()) super.onBackPressed();
    }

    /** Termina el bloqueo y vuelve a la pantalla principal (opcionalmente en una sección). */
    void cerrar(final String destino) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                saliendo = true;
                try {
                    stopLockTask();
                } catch (Exception e) {
                    // no estaba fijada
                }
                Lanzador.quitarAviso(LockActivity.this);
                Intent i = new Intent(LockActivity.this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                if (destino != null && !destino.isEmpty()) i.putExtra("ruta", destino);
                startActivity(i);
                finish();
            }
        });
    }
}
