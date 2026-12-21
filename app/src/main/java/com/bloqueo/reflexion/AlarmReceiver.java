package com.bloqueo.reflexion;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Se ejecuta cuando suena la alarma de un programado. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra("id");
        try {
            if (id != null) Nucleo.logica(context).disparar(id);
        } catch (Exception e) {
            // no hay nada más que hacer
        }
        Planificador.reprogramar(context);
        VigilanteService.sincronizar(context);
    }
}
