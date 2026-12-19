(function () {
  'use strict';

  var STORAGE_LANG = 'traverse_lang';
  var STORAGE_THEME = 'traverse_theme';
  var root = document.documentElement;

  function safeGet(key) {
    try {
      return window.localStorage.getItem(key);
    } catch (_err) {
      return null;
    }
  }

  function safeSet(key, value) {
    try {
      window.localStorage.setItem(key, value);
    } catch (_err) {
      // Ignore storage failures in private browsing modes.
    }
  }

  function getSystemTheme() {
    if (window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches) {
      return 'dark';
    }
    return 'light';
  }

  function resolveInitialLang() {
    var params = new URLSearchParams(window.location.search);
    var queryLang = params.get('lang');
    if (queryLang === 'ru' || queryLang === 'en') {
      return queryLang;
    }
    var saved = safeGet(STORAGE_LANG);
    if (saved === 'ru' || saved === 'en') {
      return saved;
    }
    return 'en';
  }

  function resolveInitialTheme() {
    var saved = safeGet(STORAGE_THEME);
    if (saved === 'dark' || saved === 'light') {
      return saved;
    }
    return getSystemTheme();
  }

  function applyLang(lang, persist) {
    var normalized = lang === 'ru' ? 'ru' : 'en';
    root.setAttribute('data-ui-lang', normalized);
    root.setAttribute('lang', normalized);
    if (persist) {
      safeSet(STORAGE_LANG, normalized);
    }

    var titleAttr = normalized === 'ru' ? 'data-title-ru' : 'data-title-en';
    var nextTitle = root.getAttribute(titleAttr);
    if (nextTitle) {
      document.title = nextTitle;
    }

    var buttons = document.querySelectorAll('[data-set-lang]');
    for (var i = 0; i < buttons.length; i += 1) {
      var btn = buttons[i];
      var active = btn.getAttribute('data-set-lang') === normalized;
      btn.setAttribute('aria-pressed', active ? 'true' : 'false');
    }
  }

  function applyTheme(theme, persist) {
    var normalized = theme === 'dark' ? 'dark' : 'light';
    root.setAttribute('data-theme', normalized);
    if (persist) {
      safeSet(STORAGE_THEME, normalized);
    }

    var themeMeta = document.querySelector('meta[name="theme-color"]');
    if (themeMeta) {
      themeMeta.setAttribute('content', normalized === 'dark' ? '#121821' : '#F3EFE6');
    }

    var toggle = document.querySelector('[data-toggle-theme]');
    if (toggle) {
      var isDark = normalized === 'dark';
      toggle.setAttribute('aria-pressed', isDark ? 'true' : 'false');
      toggle.setAttribute(
        'aria-label',
        isDark ? 'Switch to Atlas Light theme' : 'Switch to Atlas Dark theme'
      );
    }
  }

  // Apply before first paint (script is loaded in <head> without defer).
  var currentLang = resolveInitialLang();
  var currentTheme = resolveInitialTheme();
  root.setAttribute('data-ui-lang', currentLang);
  root.setAttribute('lang', currentLang);
  root.setAttribute('data-theme', currentTheme);

  document.addEventListener('DOMContentLoaded', function () {
    applyLang(currentLang, false);
    applyTheme(currentTheme, false);

    var langButtons = document.querySelectorAll('[data-set-lang]');
    for (var i = 0; i < langButtons.length; i += 1) {
      langButtons[i].addEventListener('click', function (event) {
        var next = event.currentTarget.getAttribute('data-set-lang');
        currentLang = next === 'ru' ? 'ru' : 'en';
        applyLang(currentLang, true);
      });
    }

    var themeToggle = document.querySelector('[data-toggle-theme]');
    if (themeToggle) {
      themeToggle.addEventListener('click', function () {
        currentTheme = currentTheme === 'dark' ? 'light' : 'dark';
        applyTheme(currentTheme, true);
      });
    }

    if (window.matchMedia) {
      var media = window.matchMedia('(prefers-color-scheme: dark)');
      var onChange = function (e) {
        if (!safeGet(STORAGE_THEME)) {
          currentTheme = e.matches ? 'dark' : 'light';
          applyTheme(currentTheme, false);
        }
      };
      if (typeof media.addEventListener === 'function') {
        media.addEventListener('change', onChange);
      }
    }
  });
})();
