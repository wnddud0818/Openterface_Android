/* Runs before the HID Desk scripts: what a WebView without updates lacks (Android 11 ships 83). */
(() => {
  'use strict';
  if (!Array.prototype.at) {
    Object.defineProperty(Array.prototype, 'at', { value(n) { return this[n < 0 ? this.length + n : n]; } });
  }
  if (!Element.prototype.replaceChildren) {
    Element.prototype.replaceChildren = function (...nodes) { this.textContent = ''; this.append(...nodes); };
  }
  // The pages abort with an error and expect to read it back from the signal.
  if (!('reason' in AbortSignal.prototype)) {
    const abort = AbortController.prototype.abort;
    AbortController.prototype.abort = function (reason) {
      if (!this.signal.aborted) this.signal.reason = reason || new DOMException('Aborted', 'AbortError');
      abort.call(this);
    };
  }
})();
