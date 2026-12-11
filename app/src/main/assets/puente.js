/* Conexión entre las pantallas (HTML) y la app Android.
   Si cambias el diseño, normalmente no necesitas tocar este archivo. */
function api(url, metodo, cuerpo) {
  const r = Android.api(metodo || 'GET', url, cuerpo ? JSON.stringify(cuerpo) : '');
  return Promise.resolve(JSON.parse(r));
}
function mediaUrl(nombre) {
  return 'file://' + Android.mediaDir() + '/' + encodeURIComponent(nombre);
}
/* Tema: 'auto' sigue al celular; 'claro' u 'oscuro' lo fuerzan. */
function temaGuardado() {
  try { return Android.tema(); } catch (e) { return 'auto'; }
}
function esOscuro() {
  const t = temaGuardado();
  return t === 'oscuro' || (t !== 'claro' && Android.sistemaOscuro());
}
function aplicarTema() {
  const o = esOscuro();
  document.documentElement.dataset.tema = o ? 'oscuro' : 'claro';
  try { Android.barras(o); } catch (e) { /* sin barras que pintar */ }
}
function elegirTema(t) {
  Android.guardarTema(t);
  aplicarTema();
}
aplicarTema();
