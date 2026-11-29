/**
 * Thin JSON-RPC wrapper around the Android bridge.
 *
 * Outgoing: AndroidHost.postMessage('{"id","method","params"}')
 * Incoming: window.NativeBridge.onMessage(json)  -> replies
 *           window.NativeBridge.onEvent(json)    -> stream events
 *
 * The bridge never receives API keys from this side: the only key-related
 * calls are settings.save (write-only) and settings.deleteKey.
 */
(function () {
  'use strict';

  var pending = new Map();
  var listeners = new Map();
  var nextId = 1;
  var REQUEST_TIMEOUT_MS = 90000;

  function on(type, handler) {
    if (!listeners.has(type)) listeners.set(type, new Set());
    listeners.get(type).add(handler);
    return function () {
      var set = listeners.get(type);
      if (set) set.delete(handler);
    };
  }

  function emit(type, payload) {
    var set = listeners.get(type);
    if (!set) return;
    set.forEach(function (handler) {
      try {
        handler(payload);
      } catch (err) {
        console.error('Event handler failed for "' + type + '"', err);
      }
    });
  }

  function call(method, params) {
    return new Promise(function (resolve, reject) {
      if (!window.AndroidHost) {
        reject(new Error('Native bridge is unavailable.'));
        return;
      }
      var id = String(nextId++);
      var timer = setTimeout(function () {
        if (pending.has(id)) {
          pending.delete(id);
          reject(new Error('The app did not respond in time. Please try again.'));
        }
      }, REQUEST_TIMEOUT_MS);

      pending.set(id, {
        resolve: function (value) {
          clearTimeout(timer);
          resolve(value);
        },
        reject: function (error) {
          clearTimeout(timer);
          reject(error);
        }
      });

      try {
        window.AndroidHost.postMessage(
          JSON.stringify({ id: id, method: method, params: params || {} })
        );
      } catch (err) {
        clearTimeout(timer);
        pending.delete(id);
        reject(new Error('Could not reach the native layer.'));
      }
    });
  }

  function onMessage(json) {
    var message;
    try {
      message = JSON.parse(json);
    } catch (err) {
      console.error('Malformed bridge reply', err);
      return;
    }
    var entry = pending.get(message.id);
    if (!entry) return;
    pending.delete(message.id);

    if (message.ok) {
      entry.resolve(message.result || {});
    } else {
      var info = message.error || {};
      var error = new Error(info.message || 'Something went wrong.');
      error.code = info.code || 'unknown';
      entry.reject(error);
    }
  }

  function onEvent(json) {
    var event;
    try {
      event = JSON.parse(json);
    } catch (err) {
      console.error('Malformed bridge event', err);
      return;
    }
    if (event && event.type) emit(event.type, event);
  }

  window.NativeBridge = {
    call: call,
    on: on,
    onMessage: onMessage,
    onEvent: onEvent
  };
})();
