/**
 * Settings sheet: provider, base URL, write-only API key, model, system prompt
 * and temperature. The key input is never populated from storage — the native
 * layer only reports whether a key exists.
 */
(function () {
  'use strict';

  var MODEL_HINTS = {
    openai: ['gpt-4o-mini', 'gpt-4o', 'gpt-4.1-mini', 'o4-mini'],
    anthropic: ['claude-sonnet-5-5', 'claude-haiku-5-5', 'claude-opus-5-5'],
    gemini: ['gemini-2.5-flash', 'gemini-2.5-flash-lite', 'gemini-2.5-pro']
  };

  var els = {};
  var openState = false;
  var busy = false;
  var lastHasKey = false;
  var hideTimer = null;
  var els = {};
  var openState = false;
  var busy = false;
  var lastHasKey = false;
  var hideTimer = null;
  var currentProviderId = '';
  var modelList = [];

  function state() {
    return App.state;
  }

  function init() {
    els.sheet = document.getElementById('settings');
    els.provider = document.getElementById('provider-select');
    els.picker = document.getElementById('provider-picker');
    els.baseUrl = document.getElementById('base-url');
    els.apiKey = document.getElementById('api-key');
    els.model = document.getElementById('model');
    els.systemPrompt = document.getElementById('system-prompt');
    els.temperature = document.getElementById('temperature');
    els.temperatureValue = document.getElementById('temperature-value');
    els.keyStatus = document.getElementById('key-status');
    els.testResult = document.getElementById('test-result');
    els.save = document.getElementById('save-btn');
    els.test = document.getElementById('test-btn');
    els.keyClear = document.getElementById('key-clear');
    els.hints = document.getElementById('model-suggestions');

    document.getElementById('settings-btn').addEventListener('click', function () {
      open();
    });
    document.getElementById('settings-close').addEventListener('click', close);
    els.sheet.addEventListener('click', function (event) {
      if (event.target === els.sheet) close();
    });
    if (els.provider) {
      els.provider.addEventListener('change', onProviderChange);
    }
    els.temperature.addEventListener('input', function () {
      els.temperatureValue.textContent = Number(els.temperature.value).toFixed(1);
    });
    els.apiKey.addEventListener('input', updateKeyStatus);
    els.save.addEventListener('click', save);
    els.test.addEventListener('click', test);
    els.keyClear.addEventListener('click', clearKey);

    populateProviders();

    document.getElementById('openrouter-connect').addEventListener('click', loginWithOpenRouter);
    document.getElementById('openrouter-disconnect').addEventListener('click', oauthDisconnect);
    els.model.addEventListener('change', function () {
      // Model selection is handled by the model browser (radio rows); this
      // listener is a fallback for direct edits.
    });
    var modelFilter = document.getElementById('model-filter');
    if (modelFilter) {
      modelFilter.addEventListener('input', function (event) {
        searchFreeModels(event.target.value);
      });
    }
    var refreshModels = document.getElementById('refresh-models');
    if (refreshModels) {
      refreshModels.addEventListener('click', fetchFreeModels);
    }

    populateProviderGrid();
  }

  function selectProvider(providerId) {
    if (els.provider) els.provider.value = providerId;
    updateActivePill(providerId);
    onProviderChange();
  }

  function updateActivePill(providerId) {
    if (!els.picker) return;
    var pills = els.picker.querySelectorAll('.provider-pill');
    pills.forEach(function (pill) {
      var isActive = pill.dataset.providerId === providerId;
      pill.classList.toggle('active', isActive);
      pill.setAttribute('aria-checked', isActive ? 'true' : 'false');
    });
  }

  function populateProviders() {
    var providers = state().providers || [];
    if (!providers.length) return;

    if (els.provider) {
      els.provider.innerHTML = '';
      providers.forEach(function (provider) {
        var option = document.createElement('option');
        option.value = provider.id;
        option.textContent = provider.name;
        els.provider.appendChild(option);
      });
    }

    if (els.picker) {
      els.picker.innerHTML = '';
      var activeId = (els.provider && els.provider.value) ||
        (state().settings && state().settings.config && state().settings.config.providerId) ||
        providers[0].id;

      providers.forEach(function (provider) {
        var pill = document.createElement('div');
        pill.className = 'provider-pill' + (provider.id === activeId ? ' active' : '');
        pill.dataset.providerId = provider.id;
        pill.textContent = provider.name;
        pill.setAttribute('role', 'radio');
        pill.setAttribute('tabindex', '0');
        pill.setAttribute('aria-checked', provider.id === activeId ? 'true' : 'false');

        // Gunakan div + onclick sederhana agar tidak ada konflik event di WebView
        pill.onclick = function () {
          selectProvider(provider.id);
        };

        els.picker.appendChild(pill);
      });
    }
  }

  function open() {
    openState = true;
    clearTimeout(hideTimer);
    // Settings is opened from the sidebar; never leave the scrim over the chat.
    App.closeSidebar();
    populateProviders();
    if (window.Connect) Connect.mount(document.getElementById('connect-slot'), { compact: true });
    els.sheet.hidden = false;
    requestAnimationFrame(function () {
      els.sheet.classList.add('open');
    });
    hideResult();
    NativeBridge.call('settings.get', {})
      .then(function (res) {
        state().settings = res;
        fill(res);
      })
      .catch(function (err) {
        App.toast(err.message, 'error');
      });
  }

  function close() {
    if (!openState) return;
    openState = false;
    els.sheet.classList.remove('open');
    clearTimeout(hideTimer);
    hideTimer = setTimeout(function () {
      if (!openState) els.sheet.hidden = true;
    }, 220);
  }

  function isOpen() {
    return openState;
  }

  function fill(settings) {
    var config = (settings && settings.config) || {};
    var providerId = config.providerId || (state().providers[0] && state().providers[0].id) || '';
    if (els.provider) els.provider.value = providerId;
    updateActivePill(providerId);
    els.baseUrl.value = config.baseUrl || '';
    els.model.value = config.model || '';
    els.systemPrompt.value = config.systemPrompt || '';
    var temperature = typeof config.temperature === 'number' ? config.temperature : 0.7;
    els.temperature.value = String(temperature);
    els.temperatureValue.textContent = Number(temperature).toFixed(1);
    els.apiKey.value = '';
    lastHasKey = !!(settings && settings.hasKey);
    updateKeyStatus();
    updateModelHints(providerId);
  }

  function updateKeyStatus() {
    var typed = els.apiKey.value.trim();
    if (typed) {
      els.keyStatus.textContent = 'A new key will be saved when you press Save.';
    } else if (lastHasKey) {
      els.keyStatus.textContent = 'A key is stored securely on this device.';
    } else {
      els.keyStatus.textContent = 'No key stored yet for this provider.';
    }
    els.keyClear.disabled = !lastHasKey && !typed;
  }

  function updateModelHints(providerId) {
    els.hints.innerHTML = '';
    (MODEL_HINTS[providerId] || []).forEach(function (model) {
      var option = document.createElement('option');
      option.value = model;
      els.hints.appendChild(option);
    });
  }

  function onProviderChange() {
    var providerId = els.provider.value;
    updateModelHints(providerId);
    hideResult();
    NativeBridge.call('settings.get', { providerId: providerId })
      .then(function (res) {
        fill(res);
      })
      .catch(function (err) {
        App.toast(err.message, 'error');
      });
  }

  function formValues() {
    return {
      providerId: els.provider.value,
      baseUrl: els.baseUrl.value.trim(),
      model: els.model.value.trim(),
      systemPrompt: els.systemPrompt.value,
      temperature: Number(els.temperature.value)
    };
  }

  async function save() {
    if (busy) return;
    var payload = formValues();
    var typedKey = els.apiKey.value.trim();
    if (typedKey) payload.apiKey = typedKey;

    setBusy(true);
    try {
      var res = await NativeBridge.call('settings.save', payload);
      state().settings = res;
      lastHasKey = !!res.hasKey;
      els.apiKey.value = '';
      updateKeyStatus();
      App.refreshHeader();
      ChatUI.renderMessages();
      if (window.Connect) Connect.refresh();
      App.toast('Settings saved');
      close();
    } catch (err) {
      App.toast(err.message, 'error');
    } finally {
      setBusy(false);
    }
  }

  async function test() {
    if (busy) return;
    var payload = formValues();
    var typedKey = els.apiKey.value.trim();
    if (typedKey) payload.apiKey = typedKey;

    setBusy(true);
    hideResult();
    els.test.textContent = 'Testing…';
    try {
      var res = await NativeBridge.call('settings.test', payload);
      if (res.ok) {
        showResult('✓ ' + (res.message || 'Connection successful.'), true);
      } else {
        showResult((res.error && res.error.message) || 'Connection failed.', false);
      }
    } catch (err) {
      showResult(err.message, false);
    } finally {
      els.test.textContent = 'Test connection';
      setBusy(false);
    }
  }

  async function clearKey() {
    var ok = await App.confirm({
      title: 'Delete API key?',
      message: 'The stored key for this provider will be removed from this device.',
      okLabel: 'Delete',
      danger: true
    });
    if (!ok) return;

    try {
      var res = await NativeBridge.call('settings.deleteKey', {
        providerId: els.provider.value
      });
      state().settings = res;
      lastHasKey = !!res.hasKey;
      els.apiKey.value = '';
      updateKeyStatus();
      ChatUI.renderMessages();
      if (window.Connect) Connect.refresh();
      App.toast('API key deleted');
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  // ------------------------------------------------------------- OpenRouter oauth

  async function oauthStart() {
    try {
      var res = await NativeBridge.call('oauth.start', {
        callbackUrl: window.APP_CALLBACK_URL || 'aichat://oauth/callback'
      });
      if (!res.ok) {
        App.toast((res.error && res.error.message) || 'Failed to start login.', 'error');
        return;
      }
      // The native layer launches the system browser directly.
      storeOauthState(res.state, res.codeVerifier);
      // Show a prompt for the user to paste the full callback URL (or just the
      // code) returned by the browser after authorising.
      App.showOauthCallbackPrompt(res.state);
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  function storeOauthState(state, verifier) {
    window.__aichatOauth = window.__aichatOauth || {};
    window.__aichatOauth[state] = { state: state, codeVerifier: verifier };
    window.__aichatOauthCb = window.__aichatOauthCb || [];
    window.__aichatOauthCb.push(function (code, state) {
      if (window.__aichatOauth && window.__aichatOauth[state]) {
        window.__aichatOauth[state].code = code;
        tryCompleteOauth(code, state);
      }
    });
  }

  function startOauthPolling(state) {
    var interval = 1500;
    var attempts = 0;
    var maxAttempts = 40; // 60s timeout
    var id = setInterval(function () {
      if (window.__aichatOauth && window.__aichatOauth[state] && window.__aichatOauth[state].code) {
        clearInterval(id);
        tryCompleteOauth(window.__aichatOauth[state].code, state);
      } else if (++attempts >= maxAttempts) {
        clearInterval(id);
        App.toast('Login timed out. Please try again.', 'error');
        window.__aichatOauth = null;
      }
    }, interval);
  }

  function tryCompleteOauth(code, state) {
    if (window.__aichatOauthCb) {
      window.__aichatOauthCb.some(function (cb) {
        cb(code, state);
        return true;
      });
    }
    var pending = window.__aichatOauthPending = window.__aichatOauthPending || {};
    if (pending[state]) {
      delete pending[state];
    }
    window.__aichatOauth = null;
    window.__aichatOauthCb = null;
  }

  async function oauthExchange(code, state) {
    // The code and verifier were stored during oauthStart.
    if (!window.__aichatOauth || !window.__aichatOauth[state]) {
      App.toast('Invalid login state. Please try again.', 'error');
      return;
    }
    try {
      var res = await NativeBridge.call('oauth.exchange', {
        code: code,
        codeVerifier: window.__aichatOauth[state].codeVerifier,
        state: state
      });
      if (res.ok) {
        App.toast('Connected to OpenRouter as ' + (res.userId || 'user'));
        state().settings = await NativeBridge.call('settings.get', {});
        App.refreshHeader();
        renderFreeModels();
        renderModelSelect();
        close();
      } else {
        App.toast((res.error && res.error.message) || 'Login failed.', 'error');
      }
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  async function oauthDisconnect() {
    try {
      await NativeBridge.call('oauth.disconnect', { providerId: 'openrouter' });
      state().settings = await NativeBridge.call('settings.get', {});
      App.refreshHeader();
      App.toast('OpenRouter disconnected');
      renderFreeModels();
      renderModelSelect();
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  async function loginWithOpenRouter() {
    if (state().settings && state().settings.hasKey) {
      App.toast('OpenRouter is already connected.', 'info');
      return;
    }
    oauthStart();
  }

  async function fetchFreeModels() {
    try {
      var res = await NativeBridge.call('models.fetch');
      if (res.ok) {
        modelList = res.models || [];
        renderFreeModels();
        renderModelSelect();
      } else {
        App.toast((res.error && res.error.message) || 'Failed to load models.', 'error');
      }
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  async function searchFreeModels(query) {
    if (!query) return;
    try {
      var res = await NativeBridge.call('models.search', { query: query });
      if (res.ok) {
        modelList = res.models || [];
        renderFreeModels();
      }
    } catch (err) {
      App.toast(err.message, 'error');
    }
  }

  function renderFreeModels() {
    var container = document.getElementById('free-models');
    if (!container) return;
    container.innerHTML = '';
    if (modelList.length === 0) {
      var empty = document.createElement('p');
      empty.className = 'hint';
      empty.textContent = 'No free models available. Check back later.';
      container.appendChild(empty);
      return;
    }
    var filter = document.getElementById('model-filter') || {};
    var q = (filter && filter.value) || ''.toLowerCase();
    var filtered = modelList.filter(function (m) {
      if (m.isFree !== true) return false;
      if (q && !m.name.toLowerCase().includes(q) && !m.id.toLowerCase().includes(q)) return false;
      return true;
    });
    filtered.forEach(function (m) {
      var row = document.createElement('label');
      row.className = 'model-row';
      row.innerHTML =
        '<input type="radio" name="model" value="' + m.id + '" ' + (m.isAutoFreeRouter ? 'checked' : '') + ' />' +
        '<span class="model-info">' +
          '<span class="model-name">' + escapeHtml(m.name) + '</span>' +
          '<span class="model-id">' + escapeHtml(m.id) + '</span>' +
          (m.contextLength ? '<span class="model-context">' + m.contextLength + ' tokens</span>' : '') +
        '</span>' +
        '<span class="model-badge' + (m.isFree ? ' free' : '') + '">' +
          (m.isAutoFreeRouter ? 'Free Router' : 'Free') +
        '</span>';
      row.addEventListener('click', function (event) {
        event.preventDefault();
        var input = row.querySelector('input[type="radio"]');
        if (input) input.checked = true;
        selectModel(m.id);
      });
      row.addEventListener('keydown', function (e) {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          var input = row.querySelector('input[type="radio"]');
          if (input) input.checked = true;
          var modelId = input ? input.value : '';
          if (modelId) selectModel(modelId);
        }
      });
      container.appendChild(row);
    });
  }

  function renderModelSelect() {
    var select = document.getElementById('model');
    if (!select) return;
    var current = select.value;
    select.innerHTML = '';
    modelList.forEach(function (m) {
      if (!m.isFree) return;
      var option = document.createElement('option');
      option.value = m.id;
      option.textContent = m.name + ' (' + m.id + ')';
      select.appendChild(option);
    });
    if (current && modelList.some(function (m) { return m.id === current; })) {
      select.value = current;
    }
  }

  function selectModel(modelId) {
    var select = document.getElementById('model');
    if (!select) return;
    if (select.value !== modelId) {
      select.value = modelId;
      try {
        NativeBridge.call('settings.save', {
          providerId: els.providerSelect.value,
          model: modelId
        }).catch(function () {});
      } catch (e) {}
    }
    App.refreshHeader();
  }

  function escapeHtml(text) {
    var div = document.createElement('div');
    div.textContent = text;
    return div.innerHTML;
  }

  function showResult(message, ok) {
    els.testResult.textContent = message;
    els.testResult.className = 'test-result ' + (ok ? 'ok' : 'fail');
    els.testResult.hidden = false;
  }

  function hideResult() {
    els.testResult.hidden = true;
    els.testResult.textContent = '';
  }

  function setBusy(value) {
    busy = value;
    els.save.disabled = value;
    els.test.disabled = value;
  }

  window.SettingsUI = {
    init: init,
    open: open,
    close: close,
    isOpen: isOpen,
    populateProviders: populateProviders
  };
})();
