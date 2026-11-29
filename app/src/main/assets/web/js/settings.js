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
      if (pill.dataset.providerId === providerId) {
        pill.classList.add('active');
      } else {
        pill.classList.remove('active');
      }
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
        var pill = document.createElement('button');
        pill.type = 'button';
        pill.className = 'provider-pill' + (provider.id === activeId ? ' active' : '');
        pill.dataset.providerId = provider.id;
        pill.textContent = provider.name;

        var lastPillTouch = 0;
        function handlePillSelect(e) {
          var now = Date.now();
          if (now - lastPillTouch < 400) return;
          lastPillTouch = now;
          selectProvider(provider.id);
        }

        pill.addEventListener('click', function (e) {
          e.preventDefault();
          handlePillSelect(e);
        });
        pill.addEventListener('touchend', function (e) {
          e.preventDefault();
          handlePillSelect(e);
        }, { passive: false });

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
