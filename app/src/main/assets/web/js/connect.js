/**
 * "Continue with Google" onboarding for the free Gemini tier.
 *
 * Google does not let third-party apps borrow a user's free Gemini allowance
 * through a plain Google sign-in; the supported route is a free API key that
 * the user creates in Google AI Studio while signed in with their Google
 * account. This card walks through exactly that:
 *
 *   1. "Continue with Google" -> selects Gemini and opens AI Studio's key page.
 *   2. The user creates / copies a key there and comes back.
 *   3. "Paste key" -> the native layer reads the clipboard, validates the
 *      format and stores the key encrypted. The key never reaches the web layer.
 */
(function () {
  'use strict';

  var GEMINI = 'gemini';
  var mounts = [];
  var awaiting = false;
  var busy = false;

  var G_ICON =
    '<svg viewBox="0 0 48 48" width="20" height="20" aria-hidden="true">' +
    '<path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"/>' +
    '<path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"/>' +
    '<path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"/>' +
    '<path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"/>' +
    '</svg>';

  var CHECK_ICON =
    '<svg viewBox="0 0 24 24" width="18" height="18" fill="none" stroke="currentColor" ' +
    'stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
    '<path d="M5 12.5l4.2 4.2L19 7"/></svg>';

  function state() {
    return App.state;
  }

  function connected() {
    var s = state().settings;
    return !!(s && s.hasKey && s.config && s.config.providerId === GEMINI);
  }

  function modelName() {
    var s = state().settings;
    return (s && s.config && s.config.model) || '';
  }

  function h(tag, className, text) {
    var node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
  }

  function button(className, html, onClick) {
    var node = h('button', className);
    node.type = 'button';
    node.innerHTML = html;
    if (onClick) {
      // Gunakan pointerup agar responsif di touch dan mouse
      node.addEventListener('pointerup', function (e) {
        e.preventDefault();
        e.stopPropagation();
        if (!node.disabled) onClick(e);
      });
    }
    if (busy) node.disabled = true;
    return node;
  }

  function steps(active) {
    var list = h('ol', 'connect-steps');
    [
      'Sign in with Google and create a free key',
      'Copy the key',
      'Come back and tap “Paste key”'
    ].forEach(function (label, index) {
      var item = h('li', index + 1 === active ? 'on' : '', label);
      list.appendChild(item);
    });
    return list;
  }

  function build(options) {
    var compact = !!(options && options.compact);
    var card = h('section', 'connect-card' + (compact ? ' compact' : ''));

    if (connected()) {
      card.classList.add('ok');
      var row = h('div', 'connect-ok');
      var badge = h('span', 'connect-badge');
      badge.innerHTML = CHECK_ICON;
      var text = h('div', 'connect-ok-text');
      text.appendChild(h('strong', '', 'Google Gemini is connected'));
      text.appendChild(h('span', '', modelName() || 'Ready to chat'));
      row.appendChild(badge);
      row.appendChild(text);
      card.appendChild(row);

      var actions = h('div', 'connect-actions');
      actions.appendChild(button('secondary-btn', 'Get a new key', openKeyPage));
      actions.appendChild(button('secondary-btn', 'Paste key', pasteKey));
      card.appendChild(actions);
      return card;
    }

    var head = h('div', 'connect-head');
    var mark = h('span', 'connect-mark');
    mark.innerHTML = G_ICON;
    var titles = h('div', 'connect-titles');
    titles.appendChild(h('h3', '', 'Free Gemini with your Google account'));
    titles.appendChild(
      h('p', '', 'No credit card. You create a free key in Google AI Studio and it is stored encrypted on this device.')
    );
    head.appendChild(mark);
    head.appendChild(titles);
    card.appendChild(head);

    card.appendChild(steps(awaiting ? 3 : 1));

    var actions2 = h('div', 'connect-actions');
    if (awaiting) {
      actions2.appendChild(
        button('primary-btn', busy ? 'Checking…' : 'Paste key from clipboard', pasteKey)
      );
      actions2.appendChild(button('secondary-btn', 'Open AI Studio again', openKeyPage));
    } else {
      actions2.appendChild(
        button('google-btn', G_ICON + '<span>Continue with Google</span>', signIn)
      );
    }
    card.appendChild(actions2);

    card.appendChild(
      h(
        'p',
        'connect-note',
        'Free tier limits apply, and Google may use free-tier prompts to improve its products.'
      )
    );
    return card;
  }

  function mount(container, options) {
    if (!container) return;
    mounts = mounts.filter(function (entry) {
      return entry.container !== container && document.body.contains(entry.container);
    });
    mounts.push({ container: container, options: options || {} });
    paint(container, options || {});
  }

  function paint(container, options) {
    container.innerHTML = '';
    container.appendChild(build(options));
  }

  function refresh() {
    mounts = mounts.filter(function (entry) {
      return document.body.contains(entry.container);
    });
    mounts.forEach(function (entry) {
      paint(entry.container, entry.options);
    });
  }

  async function selectGemini() {
    var s = state().settings;
    if (s && s.config && s.config.providerId === GEMINI) return;
    state().settings = await NativeBridge.call('settings.save', { providerId: GEMINI });
    App.refreshHeader();
  }

  async function openKeyPage() {
    if (busy) return;
    busy = true;
    refresh(); // Update UI to show disabled state
    try {
      await selectGemini();
      await NativeBridge.call('app.openKeyPage');
      awaiting = true;
    } catch (err) {
      App.toast(err.message, 'error');
    } finally {
      busy = false;
      refresh();
    }
  }

  function signIn() {
    return openKeyPage();
  }

  async function pasteKey() {
    if (busy) return;
    busy = true;
    refresh();
    try {
      await selectGemini();
      state().settings = await NativeBridge.call('settings.pasteKey', { providerId: GEMINI });
      awaiting = false;
      App.refreshHeader();

      var test = await NativeBridge.call('settings.test', { providerId: GEMINI });
      if (test.ok) {
        App.toast('Connected to Google Gemini');
      } else {
        App.toast((test.error && test.error.message) || 'The key was saved but the test failed.', 'error');
      }
    } catch (err) {
      App.toast(err.message, 'error');
    } finally {
      busy = false;
      ChatUI.renderMessages();
      refresh();
    }
  }

  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'visible' && awaiting && !busy) {
      App.toast('Copied your key? Tap “Paste key from clipboard”.');
    }
  });

  window.Connect = {
    build: build,
    mount: mount,
    refresh: refresh,
    signIn: signIn,
    isAwaiting: function () {
      return awaiting;
    }
  };
})();
