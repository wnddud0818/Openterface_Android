/* Runs after app.js: starting state inside the Openterface app. */
(() => {
  'use strict';
  const $ = id => document.getElementById(id);
  // Transport and address are fixed here.
  document.querySelector('.transport-field').closest('.card').hidden = true;
  document.querySelector('[data-tab="files"]').click();
  // app.js enables the stop button exactly while a job runs that can be stopped.
  const stop = $('stop');
  const update = () => document.body.classList.toggle('transferring', !stop.disabled);
  new MutationObserver(update).observe(stop, { attributes:true, attributeFilter:['disabled'] });
  // The app is usually connected already.
  if (window.AndroidHid && AndroidHid.available) $('connect').click();
})();
