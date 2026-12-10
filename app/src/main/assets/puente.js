/* Conexión entre las pantallas (HTML) y la app Android.
   Si cambias el diseño, normalmente no necesitas tocar este archivo. */
function api(url, metodo, cuerpo) {
  const r = Android.api(metodo || 'GET', url, cuerpo ? JSON.stringify(cuerpo) : '');
  return Promise.resolve(JSON.parse(r));
}
function mediaUrl(nombre) {
  return 'file://' + Android.mediaDir() + '/' + encodeURIComponent(nombre);
}
