package com.bloqueo.reflexion;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Miniaturas y foto de perfil: se reducen las imágenes para que las cuadrículas carguen rápido y con poca memoria. */
final class Imagenes {
    static final int LADO_MINIATURA = 320;
    static final int LADO_FOTO = 512;

    private Imagenes() {
    }

    private static int muestreo(int ancho, int alto, int lado) {
        int m = 1;
        while (ancho / (m * 2) >= lado && alto / (m * 2) >= lado) m *= 2;
        return m;
    }

    private static int giro(String ruta) {
        try {
            int o = new ExifInterface(ruta).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            switch (o) {
                case ExifInterface.ORIENTATION_ROTATE_90: return 90;
                case ExifInterface.ORIENTATION_ROTATE_180: return 180;
                case ExifInterface.ORIENTATION_ROTATE_270: return 270;
                default: return 0;
            }
        } catch (Exception e) {
            return 0;
        }
    }

    /** Recorta al centro en cuadrado, reduce a {@code lado} y gira. */
    private static Bitmap cuadrado(Bitmap b, int lado, int grados) {
        int s = Math.min(b.getWidth(), b.getHeight());
        Matrix m = new Matrix();
        float esc = (float) lado / s;
        m.postScale(esc, esc);
        if (grados != 0) m.postRotate(grados);
        Bitmap r = Bitmap.createBitmap(b, (b.getWidth() - s) / 2, (b.getHeight() - s) / 2, s, s, m, true);
        if (r != b) b.recycle();
        return r;
    }

    private static boolean guardar(Bitmap b, File destino, int calidad) {
        File tmp = new File(destino.getPath() + ".tmp");
        try {
            destino.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                b.compress(Bitmap.CompressFormat.JPEG, calidad, out);
            }
            return tmp.renameTo(destino);
        } catch (Exception e) {
            return false;
        } finally {
            if (tmp.exists()) tmp.delete();
            b.recycle();
        }
    }

    /** Genera la miniatura de una imagen o un video. Devuelve false si el sistema no puede leerlo (se usará el original). */
    static boolean miniatura(File origen, File destino, boolean video) {
        try {
            Bitmap b;
            int grados = 0;
            if (video) {
                MediaMetadataRetriever r = new MediaMetadataRetriever();
                try {
                    r.setDataSource(origen.getAbsolutePath());
                    b = r.getFrameAtTime(1000000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (b == null) b = r.getFrameAtTime(0);
                } finally {
                    r.release();
                }
            } else {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(origen.getAbsolutePath(), o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return false;
                o.inJustDecodeBounds = false;
                o.inSampleSize = muestreo(o.outWidth, o.outHeight, LADO_MINIATURA);
                b = BitmapFactory.decodeFile(origen.getAbsolutePath(), o);
                grados = giro(origen.getAbsolutePath());
            }
            if (b == null) return false;
            return guardar(cuadrado(b, LADO_MINIATURA, grados), destino, 80);
        } catch (Throwable t) { // incluye OutOfMemoryError: nunca debe tumbar la app
            return false;
        }
    }

    /** Foto de perfil cuadrada a partir de lo que eligió el usuario. */
    static boolean fotoPerfil(InputStream in, File temporal, File destino) {
        try {
            try (FileOutputStream out = new FileOutputStream(temporal)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(temporal.getAbsolutePath(), o);
            if (o.outWidth <= 0) return false;
            o.inJustDecodeBounds = false;
            o.inSampleSize = muestreo(o.outWidth, o.outHeight, LADO_FOTO);
            Bitmap b = BitmapFactory.decodeFile(temporal.getAbsolutePath(), o);
            if (b == null) return false;
            return guardar(cuadrado(b, LADO_FOTO, giro(temporal.getAbsolutePath())), destino, 88);
        } catch (Throwable t) {
            return false;
        } finally {
            temporal.delete();
        }
    }
}
