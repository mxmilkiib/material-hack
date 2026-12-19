// Bounded consent-banner rejection. Vendor rules first - they name
// unambiguous reject buttons - then a conservative text heuristic over
// fixed-position overlays. Never clicks anything accept-ish, and stops
// observing once a rejection lands or the budget runs out.
(function () {
  if (window.__mhCookieRejectArmed) {
    return;
  }
  window.__mhCookieRejectArmed = true;

  var VENDOR_SELECTORS = [
    '#onetrust-reject-all-handler',
    '#CybotCookiebotDialogBodyButtonDecline',
    '#CybotCookiebotDialogBodyLevelButtonLevelOptoutDeclineAll',
    '#didomi-notice-disagree-button',
    '.iubenda-cs-reject-btn',
    '.cc-dismiss'
  ];

  var REJECT_TEXTS = [
    'reject all', 'reject', 'decline all', 'decline', 'refuse all', 'refuse',
    'deny all', 'deny', 'necessary only', 'only necessary', 'essential only',
    'only essential', 'continue without accepting', 'disagree', 'reject cookies',
    'use necessary cookies only', 'ablehnen', 'alles ablehnen', 'tout refuser',
    'refuser', 'rechazar', 'rifiuta'
  ];

  function visible(el) {
    if (!el || typeof el.getBoundingClientRect !== 'function') {
      return false;
    }
    var r = el.getBoundingClientRect();
    if (r.width < 10 || r.height < 10) {
      return false;
    }
    var style = window.getComputedStyle(el);
    return style.display !== 'none' && style.visibility !== 'hidden' &&
        parseFloat(style.opacity) > 0;
  }

  function overlaid(el) {
    // Banners live in fixed or sticky containers. Requiring one keeps the
    // heuristic away from in-content buttons that happen to share the words
    var node = el;
    while (node && node !== document.body) {
      var position = window.getComputedStyle(node).position;
      if (position === 'fixed' || position === 'sticky') {
        return true;
      }
      node = node.parentElement;
    }
    return false;
  }

  function tryVendor() {
    for (var i = 0; i < VENDOR_SELECTORS.length; i++) {
      var el = document.querySelector(VENDOR_SELECTORS[i]);
      if (el && visible(el)) {
        el.click();
        return true;
      }
    }
    return false;
  }

  function tryHeuristic() {
    var candidates = document.querySelectorAll('button, a, [role="button"], input[type="button"]');
    for (var i = 0; i < candidates.length; i++) {
      var el = candidates[i];
      if (!visible(el) || !overlaid(el)) {
        continue;
      }
      var text = (el.innerText || el.value || '').trim().toLowerCase()
          .replace(/[.\u2026]+$/, '');
      if (text.length === 0 || text.length > 40) {
        continue;
      }
      for (var j = 0; j < REJECT_TEXTS.length; j++) {
        if (text === REJECT_TEXTS[j]) {
          el.click();
          return true;
        }
      }
    }
    return false;
  }

  function attempt() {
    return tryVendor() || tryHeuristic();
  }

  if (attempt()) {
    return;
  }
  var deadline = Date.now() + 10000;
  var observer = new MutationObserver(function () {
    if (attempt() || Date.now() > deadline) {
      observer.disconnect();
    }
  });
  observer.observe(document.documentElement, {
    childList: true,
    subtree: true
  });
  // The observer can miss class/attribute-only reveals, so poll cheaply too
  var poll = window.setInterval(function () {
    if (attempt() || Date.now() > deadline) {
      window.clearInterval(poll);
      observer.disconnect();
    }
  }, 1000);
})();
