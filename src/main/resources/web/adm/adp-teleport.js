(function () {
  var root = document.querySelector('.adp[data-screen-label="Teleport"]');
  if (!root) return;
  var map = document.getElementById('tp-map'), pin = document.getElementById('tp-pin');
  var dest = document.getElementById('tp-dest'), go = document.getElementById('tp-go'), goT = document.getElementById('tp-go-t');
  function pick(name) {
    [].forEach.call(root.querySelectorAll('[data-tp-pick]'), function (e) { e.toggleAttribute('data-sel', e.getAttribute('data-tp-pick') === name); });
    if (!dest) return;
    dest.value = name; go.disabled = false;
    goT.textContent = Adp.tf('Teleport to {0}', name);
  }
  [].forEach.call(root.querySelectorAll('[data-tp-pick]'), function (e) {
    e.addEventListener('click', function (ev) { ev.stopPropagation(); pick(e.getAttribute('data-tp-pick')); });
  });
  if (map && !map.hasAttribute('data-ro')) {
    map.addEventListener('click', function (ev) {
      var r = map.getBoundingClientRect(), fx = (ev.clientX - r.left) / r.width, fz = (ev.clientY - r.top) / r.height;
      var span = parseFloat(map.dataset.span), x = Math.round(parseFloat(map.dataset.x0) + fx * span), z = Math.round(parseFloat(map.dataset.z0) + fz * span);
      var fxI = root.querySelector('.adp-tp-form [name=x]'), fzI = root.querySelector('.adp-tp-form [name=z]');
      if (fxI) { fxI.value = x; fxI.dispatchEvent(new Event('input', { bubbles: true })); }
      if (fzI) { fzI.value = z; fzI.dispatchEvent(new Event('input', { bubbles: true })); }
      pin.hidden = false; pin.style.left = (fx * 100) + '%'; pin.style.top = (fz * 100) + '%';
      if (!Adp.reduced() && pin.animate) pin.animate([{ transform: 'translate(-50%,-100%) scale(.4)', opacity: 0 }, { transform: 'translate(-50%,-100%) scale(1)', opacity: 1 }], { duration: 260, easing: 'cubic-bezier(.2,0,0,1)' });
    });
  }
})();
