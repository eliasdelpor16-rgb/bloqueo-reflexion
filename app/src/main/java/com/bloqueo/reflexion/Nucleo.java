package com.bloqueo.reflexion;

import android.content.Context;

/** Una sola instancia de la lógica compartida por pantallas, alarmas y notificaciones. */
final class Nucleo {
    private static Logica instancia;

    private Nucleo() {
    }

    static synchronized Logica logica(Context ctx) {
        if (instancia == null) {
            final Context app = ctx.getApplicationContext();
            instancia = new Logica(app.getFilesDir(), new Logica.Salida() {
                @Override
                public void lanzarBloqueo() {
                    Lanzador.lanzar(app);
                }

                @Override
                public boolean notificar(String mensaje) {
                    return Lanzador.notificar(app, mensaje);
                }

                @Override
                public void reprogramar() {
                    Planificador.reprogramar(app);
                }
            });
        }
        return instancia;
    }
}
