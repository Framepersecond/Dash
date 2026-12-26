/* Inventory page, skin viewer: the 3D player (shared m3.skin3d) with a rotate and a walk switch. */
(function () {
  'use strict';
  var c = document.getElementById('inv-skin'), fb = document.getElementById('inv-skin-fallback');
  if (!c || !window.m3 || !m3.skin3d) return;
  var viewer = null, walking = false;
  var rot = document.getElementById('inv-rotate'), anim = document.getElementById('inv-anim');
  m3.skin3d({ canvas: c, img: fb, name: c.getAttribute('data-name'), uuid: c.getAttribute('data-uuid'), width: 260, height: 340 }).then(function (v) { viewer = v; });
  function paint(b, on) { if (b) { b.classList.toggle('is-on', on); b.setAttribute('aria-pressed', on ? 'true' : 'false'); } }
  paint(rot, true);
  if (rot) rot.addEventListener('click', function () { if (!viewer) return; viewer.autoRotate = !viewer.autoRotate; paint(rot, viewer.autoRotate); });
  if (anim) anim.addEventListener('click', function () {
    if (!viewer || !window.skinview3d) return;
    walking = !walking;
    viewer.animation = walking ? new skinview3d.WalkingAnimation() : new skinview3d.IdleAnimation();
    paint(anim, walking);
  });
})();
