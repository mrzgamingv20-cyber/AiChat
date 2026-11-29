/**
 * Application shell: state, chat history, settings wiring, modal and toast.
 */
(function () {
  'use strict';

  var state = {
    chats: [],
    activeChatId: null,
    messages: [],
    settings: null,
    providers: [],
    streaming: null,
    busy: false
  };

  var toastTimer = null;
  var scrimTimer = null;
  var modalResolve = null;
  var modalKind = null;
  var modalMultiline = false;

  function el(id) {
    return document.getElementById(id);
  }

  // -------------------------------------------------------------------- toast

  function toast(message, type) {
    var node = el('toast');
    node.textContent = message;
    node.hidden = false;
    node.className = 'toast show' + (type === 'error' ? ' error' : '');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      node.classList.remove('show');
      setTimeout(function () {
        if (!node.classList.contains('show')) node.hidden = true;
      }, 200);
    }, type === 'error' ? 5200 : 2400);
  }

  // -------------------------------------------------------------------- modal

  function openModal(options) {
    return new Promise(function (resolve) {
      modalResolve = resolve;
      modalKind = options.kind || 'prompt';
      modalMultiline = !!options.multiline;

      el('modal-title').textContent = options.title || '';
      var text = el('modal-text');
      text.textContent = options.message || '';
      text.hidden = !options.message;

      var input = el('modal-input');
      if (modalKind === 'prompt') {
        input.hidden = false;
        input.value = options.value || '';
        input.rows = modalMultiline ? 4 : 1;
        input.placeholder = options.placeholder || '';
        setTimeout(function () {
          input.focus();
          input.select();
        }, 40);
      } else {
        input.hidden = true;
        setTimeout(function () {
          el('modal-ok').focus();
        }, 40);
      }

      var ok = el('modal-ok');
      ok.textContent = options.okLabel || 'OK';
      ok.className = 'primary-btn' + (options.danger ? ' danger-btn' : '');
      el('modal-cancel').textContent = options.cancelLabel || 'Cancel';
      el('modal').hidden = false;
    });
  }

  function finishModal(ok) {
    if (!modalResolve) return;
    var resolve = modalResolve;
    var kind = modalKind;
    var value = kind === 'prompt' ? el('modal-input').value : null;
    modalResolve = null;
    modalKind = null;
    el('modal').hidden = true;
    resolve(kind === 'confirm' ? !!ok : ok ? value : null);
  }

  function prompt(options) {
    return openModal(Object.assign({ kind: 'prompt' }, options));
  }

  function confirm(options) {
    return openModal(Object.assign({ kind: 'confirm' }, options));
  }

  // ------------------------------------------------------------------- sidebar

  function openSidebar() {
    el('sidebar').classList.add('open');
    var scrim = el('scrim');
    clearTimeout(scrimTimer);
    scrim.hidden = false;
    requestAnimationFrame(function () {
      scrim.classList.add('show');
    });
  }

  function closeSidebar() {
    el('sidebar').classList.remove('open');
    var scrim = el('scrim');
    scrim.classList.remove('show');
    clearTimeout(scrimTimer);
    scrimTimer = setTimeout(function () {
      if (!scrim.classList.contains('show')) scrim.hidden = true;
    }, 200);
  }

  // ------------------------------------------------------------------- history

  function renderChatList() {
    var list = el('chat-list');
    list.innerHTML = '';

    if (!state.chats.length) {
      var empty = document.createElement('p');
      empty.className = 'chat-list-empty';
      empty.textContent = 'No conversations yet';
      list.appendChild(empty);
      return;
    }

    state.chats.forEach(function (chat) {
      var item = document.createElement('button');
      item.type = 'button';
      item.className = 'chat-item' + (chat.id === state.activeChatId ? ' active' : '');
      item.dataset.id = chat.id;

      var title = document.createElement('span');
      title.className = 'chat-item-title';
      title.textContent = chat.title;

      var time = document.createElement('span');
      time.className = 'chat-item-time';
      time.textContent = relativeTime(chat.updatedAt);

      item.appendChild(title);
      item.appendChild(time);
      item.addEventListener('click', function () {
        openChat(chat.id);
      });
      list.appendChild(item);
    });
  }

  function relativeTime(timestamp) {
    if (!timestamp) return '';
    var diff = Date.now() - timestamp;
    if (diff < 60000) return 'now';
    if (diff < 3600000) return Math.floor(diff / 60000) + 'm';
    if (diff < 86400000) return Math.floor(diff / 3600000) + 'h';
    if (diff < 7 * 86400000) return Math.floor(diff / 86400000) + 'd';
    try {
      return new Date(timestamp).toLocaleDateString();
    } catch (e) {
      return '';
    }
  }

  function updateChatInList(chat) {
    if (!chat) return;
    var index = state.chats.findIndex(function (item) {
      return item.id === chat.id;
    });
    if (index >= 0) {
      state.chats[index] = chat;
    } else {
      state.chats.push(chat);
    }
    state.chats.sort(function (a, b) {
      return b.updatedAt - a.updatedAt;
    });
    renderChatList();
  }

  async function refreshChats() {
    try {
      var res = await NativeBridge.call('chats.list');
      state.chats = res.chats || [];
      renderChatList();
    } catch (err) {
      /* keep the current list on failure */
    }
  }

  async function openChat(chatId) {
    if (state.busy) {
      toast('Wait for the current response to finish.', 'error');
      return;
    }
    try {
      var res = await NativeBridge.call('chats.messages', { chatId: chatId });
      state.activeChatId = chatId;
      state.messages = res.messages || [];
      state.streaming = null;
      try {
        localStorage.setItem('aichat.lastChat', chatId);
      } catch (e) {
        /* storage unavailable */
      }
      renderChatList();
      refreshHeader();
      ChatUI.renderMessages();
      ChatUI.scrollToBottom();
      closeSidebar();
    } catch (err) {
      toast(err.message, 'error');
    }
  }

  function newChat() {
    if (state.busy) {
      toast('Wait for the current response to finish.', 'error');
      return;
    }
    state.activeChatId = null;
    state.messages = [];
    state.streaming = null;
    try {
      localStorage.removeItem('aichat.lastChat');
    } catch (e) {
      /* storage unavailable */
    }
    renderChatList();
    refreshHeader();
    ChatUI.renderMessages();
    closeSidebar();
    el('input').focus();
  }

  async function renameActive() {
    var chat = state.chats.find(function (item) {
      return item.id === state.activeChatId;
    });
    if (!chat) return;

    var title = await prompt({
      title: 'Rename conversation',
      value: chat.title,
      okLabel: 'Rename'
    });
    if (title == null) return;
    var clean = title.trim();
    if (!clean) {
      toast('Title cannot be empty.', 'error');
      return;
    }

    try {
      var res = await NativeBridge.call('chats.rename', {
        chatId: chat.id,
        title: clean
      });
      updateChatInList(res.chat);
      refreshHeader();
    } catch (err) {
      toast(err.message, 'error');
    }
  }

  async function deleteActive() {
    var chat = state.chats.find(function (item) {
      return item.id === state.activeChatId;
    });
    if (!chat) return;
    if (state.busy) {
      toast('Wait for the current response to finish.', 'error');
      return;
    }

    var ok = await confirm({
      title: 'Delete conversation?',
      message: '"' + chat.title + '" and all of its messages will be deleted.',
      okLabel: 'Delete',
      danger: true
    });
    if (!ok) return;

    try {
      await NativeBridge.call('chats.delete', { chatId: chat.id });
      state.chats = state.chats.filter(function (item) {
        return item.id !== chat.id;
      });
      newChat();
      toast('Conversation deleted');
    } catch (err) {
      toast(err.message, 'error');
    }
  }

  // -------------------------------------------------------------------- header

  function refreshHeader() {
    var chat = state.chats.find(function (item) {
      return item.id === state.activeChatId;
    });
    el('chat-title').textContent = chat ? chat.title : 'AiChat';

    var config = state.settings && state.settings.config;
    var subtitle = '';
    if (config) {
      var provider = state.providers.find(function (item) {
        return item.id === config.providerId;
      });
      subtitle = [provider ? provider.name : config.providerId, config.model]
        .filter(Boolean)
        .join(' · ');
    }
    el('chat-subtitle').textContent = subtitle;
    el('rename-btn').disabled = !chat;
    el('delete-btn').disabled = !chat;
  }

  // ------------------------------------------------------------------ back key

  function handleBack() {
    if (!el('modal').hidden) {
      finishModal(false);
      return true;
    }
    if (SettingsUI.isOpen()) {
      SettingsUI.close();
      return true;
    }
    if (el('sidebar').classList.contains('open')) {
      closeSidebar();
      return true;
    }
    return false;
  }

  // ------------------------------------------------------- OAuth callback input

  function showOauthCallbackPrompt(state) {
    if (el('modal').hidden) {
      openModal({
        title: 'OpenRouter login',
        message: 'After authorising in your browser, paste the callback URL (or just the code) below.',
        multiline: true,
        placeholder: 'Paste callback URL here'
      });
    }
    el('modal-text').textContent =
      'After authorising in your browser, paste the callback URL (or just the code) below.';
    // Keep the modal open and focus the input.
    var input = el('modal-input');
    if (input) {
      input.value = '';
      setTimeout(function () {
        input.focus();
        input.select();
      }, 40);
    }
  }

  function finishModal(ok) {
    if (!modalResolve) return;
    var resolve = modalResolve;
    var kind = modalKind;
    var value = kind === 'prompt' ? el('modal-input').value : null;
    modalResolve = null;
    modalKind = null;
    el('modal').hidden = true;
    resolve(kind === 'confirm' ? !!ok : ok ? value : null);
  }

  // ------------------------------------------------------- OAuth callback handling

  function extractCodeAndState(text) {
    // Supports: aichat://oauth/callback?code=...&state=...  or just ?code=...
    var code = null;
    var state = null;
    var match = text.match(/[?&]code=([^&]+)/);
    if (match) code = decodeURIComponent(match[1]);
    match = text.match(/[?&]state=([^&]+)/);
    if (match) state = decodeURIComponent(match[1]);
    return { code: code, state: state };
  }

  async function completeOauthFromText(text) {
    var extracted = extractCodeAndState(text);
    if (!extracted.code || !extracted.state) {
      App.toast('No code or state found in the pasted text.', 'error');
      return;
    }
    var state = extracted.state;
    if (window.__aichatOauth && window.__aichatOauth[state]) {
      // The state matches; complete the exchange.
      try {
        var res = await NativeBridge.call('oauth.exchange', {
          code: extracted.code,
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
    } else {
      App.toast('Invalid or expired login state. Please try again.', 'error');
    }
  }

  // The native layer calls this when the user has pasted a callback URL.
  window.App = {
    state: state,
    toast: toast,
    prompt: prompt,
    confirm: confirm,
    showOauthCallbackPrompt: showOauthCallbackPrompt,
    openChat: openChat,
    newChat: newChat,
  };

  function bindChrome() {
    el('new-chat').addEventListener('click', newChat);
    el('menu-btn').addEventListener('click', openSidebar);
    el('scrim').addEventListener('click', closeSidebar);
    el('rename-btn').addEventListener('click', renameActive);
    el('delete-btn').addEventListener('click', deleteActive);

    el('modal-ok').addEventListener('click', function () {
      finishModal(true);
    });
    el('modal-cancel').addEventListener('click', function () {
      finishModal(false);
    });
    el('modal').addEventListener('click', function (event) {
      if (event.target === el('modal')) finishModal(false);
    });
    el('modal-input').addEventListener('keydown', function (event) {
      if (event.key === 'Enter' && !event.shiftKey && !modalMultiline) {
        event.preventDefault();
        finishModal(true);
      } else if (event.key === 'Enter' && (event.metaKey || event.ctrlKey)) {
        event.preventDefault();
        finishModal(true);
      }
    });

    document.addEventListener('keydown', function (event) {
      if (event.key !== 'Escape') return;
      if (!el('modal').hidden) {
        finishModal(false);
      } else if (SettingsUI.isOpen()) {
        SettingsUI.close();
      }
    });
  }

  async function load() {
    try {
      var info = await NativeBridge.call('app.info');
      state.providers = info.providers || [];
      el('app-version').textContent = info.version ? 'v' + info.version : '';
      if (window.SettingsUI && SettingsUI.populateProviders) SettingsUI.populateProviders();

      state.settings = await NativeBridge.call('settings.get', {});
      var chats = await NativeBridge.call('chats.list');
      state.chats = chats.chats || [];

      renderChatList();
      refreshHeader();

      var last = null;
      try {
        last = localStorage.getItem('aichat.lastChat');
      } catch (e) {
        last = null;
      }
      var existing = last && state.chats.some(function (chat) {
        return chat.id === last;
      });
      if (existing) {
        await openChat(last);
      } else {
        ChatUI.renderMessages();
      }

    } catch (err) {
      toast(err.message, 'error');
      ChatUI.renderMessages();
    }
  }

  function init() {
    ChatUI.init();
    SettingsUI.init();
    bindChrome();
    load();
  }

  window.App = {
    state: state,
    toast: toast,
    prompt: prompt,
    confirm: confirm,
    openChat: openChat,
    newChat: newChat,
    updateChatInList: updateChatInList,
    refreshChats: refreshChats,
    refreshHeader: refreshHeader,
    renderChatList: renderChatList,
    openSidebar: openSidebar,
    closeSidebar: closeSidebar,
    handleBack: handleBack
  };

  document.addEventListener('DOMContentLoaded', init);
})();
