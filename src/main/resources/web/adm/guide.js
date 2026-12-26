/* Setup guide (overview and goal pages): the steps open real pages, so the script only keeps the step list in view. */
(function (K) {
  'use strict';
  K.pages.guide = function (root) {
    var first = K.$('.cm-gd-step[data-state="open"][data-allowed="1"]', root);
    if (first) first.setAttribute('data-first', '1');
  };
})(window.__cmKit);
