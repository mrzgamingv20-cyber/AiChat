/**
 * Small, safe Markdown renderer: fenced code blocks with copy buttons,
 * headings, lists, quotes, links, bold/italic/inline code. All input is
 * HTML-escaped first, and only http(s)/mailto links are allowed.
 */
(function () {
  'use strict';

  var ESCAPES = {
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
  };

  function escapeHtml(text) {
    return String(text == null ? '' : text).replace(/[&<>"']/g, function (ch) {
      return ESCAPES[ch];
    });
  }

  function safeUrl(raw) {
    var url = String(raw || '').trim();
    if (/^https?:\/\//i.test(url) || /^mailto:/i.test(url)) return url;
    return null;
  }

  function renderInline(escaped) {
    var codeSpans = [];
    var text = escaped.replace(/`([^`\n]+)`/g, function (match, code) {
      codeSpans.push(code);
      return '\u0000C' + (codeSpans.length - 1) + '\u0000';
    });

    text = text.replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, function (match, label, url) {
      var safe = safeUrl(url);
      if (!safe) return match;
      return (
        '<a href="' + safe + '" target="_blank" rel="noopener noreferrer">' + label + '</a>'
      );
    });

    text = text.replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
    text = text.replace(/__([^_]+)__/g, '<strong>$1</strong>');
    text = text.replace(/(^|[\s(])\*([^*\n]+)\*/g, '$1<em>$2</em>');
    text = text.replace(/(^|[\s(])_([^_\n]+)_/g, '$1<em>$2</em>');
    text = text.replace(/~~([^~]+)~~/g, '<del>$1</del>');

    text = text.replace(/\u0000C(\d+)\u0000/g, function (match, index) {
      return '<code>' + codeSpans[Number(index)] + '</code>';
    });
    return text;
  }

  function codeBlock(code, lang) {
    var label = lang ? escapeHtml(lang) : 'code';
    return (
      '<div class="code-block">' +
      '<div class="code-head"><span class="code-lang">' + label + '</span>' +
      '<button type="button" class="copy-btn" data-action="copy-code">Copy</button></div>' +
      '<pre><code>' + escapeHtml(code) + '</code></pre>' +
      '</div>'
    );
  }

  function isBlockStart(line) {
    return (
      /^\s*```/.test(line) ||
      /^#{1,6}\s+/.test(line) ||
      /^\s*[-*+]\s+/.test(line) ||
      /^\s*\d+[.)]\s+/.test(line) ||
      /^\s*>\s?/.test(line) ||
      /^\s*([-*_])(\s*\1){2,}\s*$/.test(line)
    );
  }

  function render(source) {
    if (!source) return '';
    var lines = String(source).replace(/\r\n?/g, '\n').split('\n');
    var out = [];
    var i = 0;

    while (i < lines.length) {
      var line = lines[i];

      var fence = line.match(/^\s*```\s*([\w+#.\-]*)\s*$/);
      if (fence) {
        var lang = fence[1] || '';
        var code = [];
        i += 1;
        while (i < lines.length && !/^\s*```\s*$/.test(lines[i])) {
          code.push(lines[i]);
          i += 1;
        }
        if (i < lines.length) i += 1;
        out.push(codeBlock(code.join('\n'), lang));
        continue;
      }

      if (/^\s*$/.test(line)) {
        i += 1;
        continue;
      }

      var heading = line.match(/^(#{1,6})\s+(.*)$/);
      if (heading) {
        var level = heading[1].length;
        out.push(
          '<h' + level + '>' + renderInline(escapeHtml(heading[2].trim())) + '</h' + level + '>'
        );
        i += 1;
        continue;
      }

      if (/^\s*([-*_])(\s*\1){2,}\s*$/.test(line)) {
        out.push('<hr>');
        i += 1;
        continue;
      }

      if (/^\s*>\s?/.test(line)) {
        var quoted = [];
        while (i < lines.length && /^\s*>\s?/.test(lines[i])) {
          quoted.push(lines[i].replace(/^\s*>\s?/, ''));
          i += 1;
        }
        out.push('<blockquote>' + render(quoted.join('\n')) + '</blockquote>');
        continue;
      }

      if (/^\s*[-*+]\s+/.test(line)) {
        var items = [];
        while (i < lines.length) {
          var bullet = lines[i].match(/^\s*[-*+]\s+(.*)$/);
          if (!bullet) break;
          items.push('<li>' + renderInline(escapeHtml(bullet[1])) + '</li>');
          i += 1;
        }
        out.push('<ul>' + items.join('') + '</ul>');
        continue;
      }

      if (/^\s*\d+[.)]\s+/.test(line)) {
        var ordered = [];
        while (i < lines.length) {
          var numbered = lines[i].match(/^\s*\d+[.)]\s+(.*)$/);
          if (!numbered) break;
          ordered.push('<li>' + renderInline(escapeHtml(numbered[1])) + '</li>');
          i += 1;
        }
        out.push('<ol>' + ordered.join('') + '</ol>');
        continue;
      }

      var paragraph = [];
      while (i < lines.length && !/^\s*$/.test(lines[i]) && !isBlockStart(lines[i])) {
        paragraph.push(renderInline(escapeHtml(lines[i])));
        i += 1;
      }
      if (!paragraph.length) {
        // Defensive: never loop forever on an unexpected line shape.
        paragraph.push(renderInline(escapeHtml(line)));
        i += 1;
      }
      out.push('<p>' + paragraph.join('<br>') + '</p>');
    }

    return out.join('');
  }

  window.Markdown = { render: render, escapeHtml: escapeHtml };
})();
