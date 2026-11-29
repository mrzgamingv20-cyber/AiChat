/**
 * Chat rendering, streaming and message actions (copy, regenerate, edit).
 */
(function () {
  'use strict';

  var els = {};
  var rafPending = false;

  function state() {
    return App.state;
  }

  function init() {
    els.messages = document.getElementById('messages');
    els.input = document.getElementById('input');
    els.send = document.getElementById('send-btn');
    els.stop = document.getElementById('stop-btn');

    els.send.addEventListener('click', send);
    els.stop.addEventListener('click', stop);
    els.input.addEventListener('input', autoResize);
    els.input.addEventListener('keydown', onKeyDown);
    els.messages.addEventListener('click', onMessagesClick);

    NativeBridge.on('stream.start', onStreamStart);
    NativeBridge.on('stream.delta', onStreamDelta);
    NativeBridge.on('stream.done', onStreamDone);
    NativeBridge.on('stream.error', onStreamError);

    autoResize();
  }

  // ------------------------------------------------------------------ sending

  function onKeyDown(event) {
    if (event.key !== 'Enter' || event.shiftKey || event.isComposing) return;
    event.preventDefault();
    send();
  }

  function autoResize() {
    els.input.style.height = 'auto';
    els.input.style.height = Math.min(els.input.scrollHeight, 168) + 'px';
  }

  async function send() {
    var s = state();
    var text = els.input.value.trim();
    if (!text || s.busy) return;

    if (!s.settings || !s.settings.hasKey) {
      App.toast('Connect a provider first to start chatting.', 'error');
      return;
    }

    var chatId;
    try {
      chatId = await ensureChat();
    } catch (err) {
      App.toast(err.message, 'error');
      return;
    }
    if (!chatId) return;

    els.input.value = '';
    autoResize();
    setBusy(true);

    try {
      var res = await NativeBridge.call('chat.send', { chatId: chatId, text: text });
      s.activeChatId = chatId;
      if (res.userMessage) s.messages.push(res.userMessage);
      s.messages.push(res.assistantMessage);
      s.streaming = {
        requestId: res.requestId,
        messageId: res.assistantMessage.id,
        content: ''
      };
      App.updateChatInList(res.chat);
      App.refreshHeader();
      renderMessages();
      scrollToBottom(true);
    } catch (err) {
      setBusy(false);
      App.toast(err.message, 'error');
    }
  }

  async function ensureChat() {
    var s = state();
    if (s.activeChatId) return s.activeChatId;
    var res = await NativeBridge.call('chats.create');
    s.activeChatId = res.chat.id;
    s.messages = [];
    App.updateChatInList(res.chat);
    App.refreshHeader();
    try {
      localStorage.setItem('aichat.lastChat', res.chat.id);
    } catch (e) {
      /* storage unavailable */
    }
    return res.chat.id;
  }

  async function stop() {
    var s = state();
    if (!s.streaming) return;
    els.stop.disabled = true;
    try {
      await NativeBridge.call('chat.stop', { requestId: s.streaming.requestId });
    } catch (err) {
      els.stop.disabled = false;
      App.toast(err.message, 'error');
    }
  }

  function setBusy(busy) {
    state().busy = busy;
    els.send.disabled = busy;
    els.send.hidden = busy;
    els.stop.hidden = !busy;
    els.stop.disabled = false;
    els.input.placeholder = busy ? 'Generating…' : 'Message AiChat…';
  }

  // ----------------------------------------------------------------- rendering

  function renderMessages() {
    var s = state();
    els.messages.innerHTML = '';

    if (!s.messages.length) {
      els.messages.appendChild(emptyStateEl());
      return;
    }

    var lastIndex = s.messages.length - 1;
    var lastUserIndex = -1;
    for (var i = s.messages.length - 1; i >= 0; i -= 1) {
      if (s.messages[i].role === 'user') {
        lastUserIndex = i;
        break;
      }
    }

    s.messages.forEach(function (message, index) {
      els.messages.appendChild(createMessageEl(message, index, lastUserIndex, lastIndex));
    });
  }

  function greeting() {
    var hour = new Date().getHours();
    if (hour < 5) return 'Hello there';
    if (hour < 12) return 'Good morning';
    if (hour < 18) return 'Good afternoon';
    return 'Good evening';
  }

  var SUGGESTIONS = [
    { icon: '💡', title: 'Explain simply', text: 'Explain a hard idea simply' },
    { icon: '✉️', title: 'Write an email', text: 'Draft a polite follow-up email' },
    { icon: '🧩', title: 'Help with code', text: 'Write a regex for email validation' },
    { icon: '📝', title: 'Summarize', text: 'Summarize this text' }
  ];

  function emptyStateEl() {
    var s = state();
    var hasKey = !!(s.settings && s.settings.hasKey);
    var wrap = document.createElement('div');
    wrap.className = 'empty';

    var logo = document.createElement('div');
    logo.className = 'empty-logo';
    logo.setAttribute('aria-hidden', 'true');
    logo.innerHTML =
      '<svg viewBox="0 0 24 24" width="30" height="30" fill="currentColor">' +
      '<path d="M12 2.5l1.9 5.6 5.6 1.9-5.6 1.9L12 17.5l-1.9-5.6L4.5 10l5.6-1.9L12 2.5z"/>' +
      '<path d="M18.5 15.5l.9 2.6 2.6.9-2.6.9-.9 2.6-.9-2.6-2.6-.9 2.6-.9.9-2.6z" opacity=".75"/>' +
      '</svg>';
    wrap.appendChild(logo);

    var title = document.createElement('h2');
    title.textContent = hasKey ? greeting() + '. How can I help?' : 'Welcome to AiChat';
    wrap.appendChild(title);

    var subtitle = document.createElement('p');
    subtitle.className = 'empty-sub';
    subtitle.textContent = hasKey
      ? 'Ask anything. Your chats and your key stay on this device.'
      : 'Connect an AI provider to start chatting.';
    wrap.appendChild(subtitle);

    if (!hasKey) {
      // Tombol Google langsung (sederhana, tidak bergantung pada Connect.build)
      var googleRow = document.createElement('div');
      googleRow.className = 'empty-google-row';

      var gBtn = document.createElement('div');
      gBtn.className = 'google-btn';
      gBtn.setAttribute('role', 'button');
      gBtn.setAttribute('tabindex', '0');
      gBtn.innerHTML =
        '<svg viewBox="0 0 48 48" width="20" height="20" aria-hidden="true">' +
        '<path fill="#EA4335" d="M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z"/>' +
        '<path fill="#4285F4" d="M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z"/>' +
        '<path fill="#FBBC05" d="M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z"/>' +
        '<path fill="#34A853" d="M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z"/>' +
        '</svg>' +
        '<span>Gunakan Google – Gratis</span>';

      gBtn.onclick = function () {
        if (window.Connect) Connect.signIn ? Connect.signIn() : (window._connectOpenKeyPage && window._connectOpenKeyPage());
        // Fallback: buka settings
        else SettingsUI.open();
      };
      googleRow.appendChild(gBtn);
      wrap.appendChild(googleRow);

      var divider = document.createElement('p');
      divider.className = 'empty-divider';
      divider.textContent = 'atau';
      wrap.appendChild(divider);

      var other = document.createElement('button');
      other.type = 'button';
      other.className = 'link-btn';
      other.textContent = 'Gunakan provider/API key sendiri';
      other.onclick = function () { SettingsUI.open(); };
      wrap.appendChild(other);
      return wrap;
    }

    var suggestions = document.createElement('div');
    suggestions.className = 'suggestions';
    SUGGESTIONS.forEach(function (item) {
      var button = document.createElement('button');
      button.type = 'button';
      button.className = 'suggestion';

      var icon = document.createElement('span');
      icon.className = 'suggestion-icon';
      icon.setAttribute('aria-hidden', 'true');
      icon.textContent = item.icon;

      var body = document.createElement('span');
      body.className = 'suggestion-body';
      var name = document.createElement('strong');
      name.textContent = item.title;
      var hint = document.createElement('span');
      hint.textContent = item.text;
      body.appendChild(name);
      body.appendChild(hint);

      button.appendChild(icon);
      button.appendChild(body);
      button.addEventListener('click', function () {
        els.input.value = item.text;
        autoResize();
        els.input.focus();
      });
      suggestions.appendChild(button);
    });
    wrap.appendChild(suggestions);
    return wrap;
  }

  function createMessageEl(message, index, lastUserIndex, lastIndex) {
    var row = document.createElement('div');
    row.className = 'msg msg-' + message.role;
    row.dataset.id = message.id;

    var bubble = document.createElement('div');
    bubble.className = 'bubble';

    var content = document.createElement('div');
    content.className = 'content' + (message.role === 'assistant' ? ' markdown' : '');
    bubble.appendChild(content);
    row.appendChild(bubble);

    renderBubble(bubble, content, message);

    var actions = actionsFor(message, index, lastUserIndex, lastIndex);
    if (actions.length) {
      var bar = document.createElement('div');
      bar.className = 'msg-actions';
      actions.forEach(function (action) {
        var button = document.createElement('button');
        button.type = 'button';
        button.dataset.action = action.action;
        button.textContent = action.label;
        bar.appendChild(button);
      });
      bubble.appendChild(bar);
    }

    return row;
  }

  function renderBubble(bubble, content, message) {
    if (message.role === 'assistant') {
      if (message.status === 'streaming' && !message.content) {
        content.innerHTML = '<span class="typing"><i></i><i></i><i></i></span>';
      } else {
        content.innerHTML = Markdown.render(message.content || '');
      }
    } else {
      content.textContent = message.content || '';
    }

    if (message.status === 'error' && message.error) {
      var box = document.createElement('div');
      box.className = 'error-box';
      box.innerHTML =
        '<span aria-hidden="true">⚠</span><div><p></p>' +
        '<div class="error-actions">' +
        '<button type="button" data-action="retry">Try again</button>' +
        '<button type="button" data-action="settings">Settings</button>' +
        '</div></div>';
      box.querySelector('p').textContent = message.error;
      bubble.appendChild(box);
    }

    if (message.status === 'stopped') {
      var note = document.createElement('div');
      note.className = 'note';
      note.textContent = message.content
        ? 'Generation stopped.'
        : 'Generation stopped before any text arrived.';
      bubble.appendChild(note);
    }
  }

  function actionsFor(message, index, lastUserIndex, lastIndex) {
    var actions = [];
    if (message.role === 'assistant') {
      if (message.content) actions.push({ action: 'copy', label: 'Copy' });
      if (message.status !== 'streaming' && index === lastIndex) {
        actions.push({ action: 'regenerate', label: 'Regenerate' });
      }
    } else if (index === lastUserIndex) {
      actions.push({ action: 'edit', label: 'Edit' });
    }
    return actions;
  }

  function onMessagesClick(event) {
    var button = event.target.closest('[data-action]');
    if (!button) return;
    var action = button.dataset.action;

    if (action === 'copy-code') {
      var block = button.closest('.code-block');
      var code = block && block.querySelector('code');
      if (code) copyText(code.textContent);
      return;
    }

    var row = button.closest('.msg');
    var message = row && state().messages.find(function (m) {
      return m.id === row.dataset.id;
    });
    if (!message) return;

    if (action === 'copy') {
      copyText(message.content);
    } else if (action === 'regenerate' || action === 'retry') {
      regenerate();
    } else if (action === 'edit') {
      editMessage(message);
    } else if (action === 'settings') {
      SettingsUI.open();
    }
  }

  async function copyText(text) {
    if (!text) return;
    try {
      await navigator.clipboard.writeText(text);
      App.toast('Copied to clipboard');
      return;
    } catch (e) {
      /* fall through to the legacy path */
    }
    var area = document.createElement('textarea');
    area.value = text;
    area.setAttribute('readonly', '');
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    try {
      document.execCommand('copy');
      App.toast('Copied to clipboard');
    } catch (e) {
      App.toast('Could not copy text', 'error');
    }
    document.body.removeChild(area);
  }

  // ----------------------------------------------------------------- streaming

  function onStreamStart() {
    /* The placeholder is already on screen; deltas follow. */
  }

  function onStreamDelta(event) {
    var s = state();
    if (!s.streaming || event.requestId !== s.streaming.requestId) return;
    s.streaming.content += event.delta;
    scheduleStreamRender();
  }

  function scheduleStreamRender() {
    if (rafPending) return;
    rafPending = true;
    requestAnimationFrame(function () {
      rafPending = false;
      var s = state();
      if (!s.streaming) return;
      var row = els.messages.querySelector('.msg[data-id="' + s.streaming.messageId + '"]');
      if (!row) return;
      var content = row.querySelector('.content');
      var near = isNearBottom();
      content.innerHTML = Markdown.render(s.streaming.content) + '<span class="caret"></span>';
      row.querySelector('.bubble').classList.add('streaming');
      if (near) scrollToBottom();
    });
  }

  function onStreamDone(event) {
    var s = state();
    var near = isNearBottom();
    var message = s.messages.find(function (m) {
      return m.id === event.messageId;
    });
    if (message) {
      message.content = event.content;
      message.status = event.stopped ? 'stopped' : 'done';
      message.error = null;
    }
    s.streaming = null;
    setBusy(false);
    renderMessages();
    if (near) scrollToBottom();
    App.refreshChats();
    App.refreshHeader();
  }

  function onStreamError(event) {
    var s = state();
    var near = isNearBottom();
    var partial = s.streaming ? s.streaming.content : '';
    var message = s.messages.find(function (m) {
      return m.id === event.messageId;
    });
    if (message) {
      if (!message.content) message.content = partial;
      message.status = 'error';
      message.error = (event.error && event.error.message) || 'The request failed.';
    }
    s.streaming = null;
    setBusy(false);
    renderMessages();
    if (near) scrollToBottom();
    App.toast((event.error && event.error.message) || 'The request failed.', 'error');
    if (event.error && event.error.code === 'auth') SettingsUI.open();
  }

  // ---------------------------------------------------------------- actions

  async function regenerate() {
    var s = state();
    if (!s.activeChatId || s.busy) return;
    setBusy(true);
    try {
      var res = await NativeBridge.call('chat.regenerate', { chatId: s.activeChatId });
      while (s.messages.length && s.messages[s.messages.length - 1].role === 'assistant') {
        s.messages.pop();
      }
      s.messages.push(res.assistantMessage);
      s.streaming = {
        requestId: res.requestId,
        messageId: res.assistantMessage.id,
        content: ''
      };
      App.updateChatInList(res.chat);
      renderMessages();
      scrollToBottom(true);
    } catch (err) {
      setBusy(false);
      App.toast(err.message, 'error');
    }
  }

  async function editMessage(message) {
    var s = state();
    if (s.busy) {
      App.toast('Wait for the current response to finish.', 'error');
      return;
    }
    if (!s.activeChatId) return;
    var text = await App.prompt({
      title: 'Edit message',
      value: message.content,
      multiline: true,
      okLabel: 'Save & resend'
    });
    if (text == null) return;
    var clean = text.trim();
    if (!clean) {
      App.toast('Message cannot be empty.', 'error');
      return;
    }

    setBusy(true);
    try {
      var res = await NativeBridge.call('chat.editLast', {
        chatId: s.activeChatId,
        messageId: message.id,
        text: clean
      });
      var index = s.messages.findIndex(function (m) {
        return m.id === message.id;
      });
      if (index >= 0) s.messages = s.messages.slice(0, index);
      if (res.userMessage) s.messages.push(res.userMessage);
      s.messages.push(res.assistantMessage);
      s.streaming = {
        requestId: res.requestId,
        messageId: res.assistantMessage.id,
        content: ''
      };
      App.updateChatInList(res.chat);
      renderMessages();
      scrollToBottom(true);
    } catch (err) {
      setBusy(false);
      App.toast(err.message, 'error');
    }
  }

  // ------------------------------------------------------------------ scroll

  function isNearBottom() {
    return els.messages.scrollHeight - els.messages.scrollTop - els.messages.clientHeight < 90;
  }

  function scrollToBottom(smooth) {
    els.messages.scrollTo({
      top: els.messages.scrollHeight,
      behavior: smooth ? 'smooth' : 'auto'
    });
  }

  window.ChatUI = {
    init: init,
    renderMessages: renderMessages,
    setBusy: setBusy,
    scrollToBottom: scrollToBottom
  };
})();
