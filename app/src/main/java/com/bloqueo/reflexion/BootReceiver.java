package com.bloqueo.reflexion;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Después de reiniciar el celular o actualizar la app, vuelve a programar las alarmas. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Planificador.reprogramar(context);
        if (Nucleo.logica(context).bloqueoActivo()) Lanzador.lanzar(context);
    }
}
