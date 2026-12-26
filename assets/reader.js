// Page engine. Runs inside the chapter and lays it out as screen-sized columns.
// The body is a fixed-size box that scrolls sideways; Android does not reliably scroll the page itself.
// The chapter's content sits in one extra element (box), which carries the side margins.
// Java calls PR.open(...), waits until PR.ready() answers, then uses the other functions.
// A position is a character offset into the chapter's text, so it survives any change of font or margins.
window.PR = window.PR || (function () {
  'use strict';
  var W = 0, H = 0, pages = 1, page = 0;
  var nodes = [], starts = [], text = '', visible = [];
  var done = false, exact = true, bodySize = 0;
  var root = document.documentElement, box = null;

  function isSpace(c) { // keep identical to Html.isSpace()
    return c <= 32 || c === 0xA0 || (c >= 0x2000 && c <= 0x200A) || c === 0x2028 || c === 0x2029 ||
      c === 0x202F || c === 0x205F || c === 0x3000 || c === 0xFEFF;
  }

  function index() {
    nodes = []; starts = []; visible = [];
    var parts = [], total = 0, r = document.createRange();
    var w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT, null, false);
    for (var n; (n = w.nextNode());) {
      var tag = n.parentNode.localName;
      if (tag === 'style' || tag === 'script') continue;
      nodes.push(n); starts.push(total); parts.push(n.data);
      total += n.data.length;
      if (/\S/.test(n.data)) {
        r.selectNodeContents(n);
        if (r.getClientRects().length) visible.push(nodes.length - 1);
      }
    }
    text = parts.join('');
  }

  function nodeAt(offset) {
    var a = 0, b = nodes.length - 1;
    while (a < b) { var m = (a + b + 1) >> 1; if (starts[m] <= offset) a = m; else b = m - 1; }
    return a;
  }

  function pageOfRect(r) { return Math.floor((r.left + document.body.scrollLeft + 1) / W); }

  function pageOfChar(node, i) {
    var r = document.createRange();
    r.setStart(node, i); r.setEnd(node, Math.min(node.data.length, i + 1));
    var q = r.getClientRects();
    return q.length ? pageOfRect(q[0]) : -1;
  }

  // First character at or after this one that is really drawn.
  function pageOfOffset(offset) {
    if (!nodes.length) return 0;
    var n = nodeAt(offset), i = Math.max(0, offset - starts[n]);
    for (var tries = 0; n < nodes.length && tries < 4000; tries++) {
      if (i >= nodes[n].data.length) { n++; i = 0; continue; }
      if (!isSpace(nodes[n].data.charCodeAt(i))) {
        var p = pageOfChar(nodes[n], i);
        if (p >= 0) return p;
      }
      i++;
    }
    return pages - 1;
  }

  function lastPageOf(node) {
    var i = node.data.length - 1;
    while (i > 0 && isSpace(node.data.charCodeAt(i))) i--;
    return pageOfChar(node, i);
  }

  function firstOffset() {
    if (!visible.length) return 0;
    var a = 0, b = visible.length - 1, m;
    while (a < b) { m = (a + b) >> 1; if (lastPageOf(nodes[visible[m]]) >= page) b = m; else a = m + 1; }
    var n = visible[a], d = nodes[n].data, x = 0, y = d.length - 1;
    while (x < y) {
      m = (x + y) >> 1;
      var k = m;
      while (k < y && isSpace(d.charCodeAt(k))) k++;
      if (pageOfChar(nodes[n], k) >= page) y = m; else x = k + 1;
    }
    while (x < d.length - 1 && isSpace(d.charCodeAt(x))) x++;
    return starts[n] + x;
  }

  // The size comes from Java: on Android, innerWidth grows as soon as the page contains columns.
  function layout(css, w, h) {
    W = Math.floor(w || W); H = Math.floor(h || H);
    var s = document.getElementById('pr-style');
    if (!s) {
      s = document.createElementNS('http://www.w3.org/1999/xhtml', 'style');
      s.id = 'pr-style';
      (document.head || root).appendChild(s);
    }
    if (!box) {
      box = document.createElementNS('http://www.w3.org/1999/xhtml', 'div');
      box.id = 'pr-box';
      // Pages always run left to right; right-to-left text keeps its direction inside them.
      if (getComputedStyle(document.body).direction === 'rtl') box.setAttribute('dir', 'rtl');
      while (document.body.firstChild) box.appendChild(document.body.firstChild);
      document.body.appendChild(box);
    }
    s.textContent = css.replace(/__W__/g, W + 'px').replace(/__H__/g, H + 'px').replace(/__IMG__/g, Math.floor(H * 0.96) + 'px');
    measure();
  }

  function measure() {
    pages = Math.max(1, Math.ceil((document.body.scrollWidth - 2) / W));
  }

  function show(p) {
    page = Math.max(0, Math.min(pages - 1, p));
    document.body.scrollLeft = page * W;
    return state();
  }

  function state() {
    return { page: page, pages: pages, exact: exact, body: bodySize };
  }

  // Kept out of page turns: Java asks for this once the page is already on screen.
  function where() { return { page: page, pages: pages, offset: firstOffset() }; }

  // KOReader position such as /div[2]/p[14]/text()[1].120, starting below the chapter's body.
  function fromPath(path) {
    var at = box, chars = 0, parts = path.split('/').filter(Boolean);
    exact = true;
    for (var i = 0; i < parts.length; i++) {
      var m = /^([^\[.]+)(?:\[(\d+)\])?(?:\.(\d+))?$/.exec(parts[i]);
      if (!m) { exact = false; break; }
      var want = +(m[2] || 1), hit = null, isText = m[1] === 'text()';
      for (var c = at.firstChild; c; c = c.nextSibling) {
        var same = isText ? c.nodeType === 3 && /\S/.test(c.data)
          : c.nodeType === 1 && c.localName.toLowerCase() === m[1].toLowerCase();
        if (same && --want === 0) { hit = c; break; }
      }
      if (!hit) { exact = false; break; }
      at = hit;
      if (isText) chars = +(m[3] || 0);
    }
    if (at === box) return 0;
    if (at.nodeType === 3) {
      var k = nodes.indexOf(at);
      return k < 0 ? 0 : starts[k] + Math.min(chars, at.data.length - 1);
    }
    return ofElement(at);
  }

  function ofElement(el) {
    for (var i = 0; i < nodes.length; i++)
      if (el.contains(nodes[i]) || (el.compareDocumentPosition(nodes[i]) & 4)) return starts[i];
    return text.length;
  }

  // Search hits are counted in non-space characters, because Java and the browser disagree about spaces.
  function fromCharIndex(n) {
    for (var i = 0; i < text.length; i++) if (!isSpace(text.charCodeAt(i)) && n-- === 0) return i;
    return 0;
  }

  // Makes books look alike: the usual paragraph becomes the reader's size, without the publisher's extra margins.
  // Runs once, on the publisher's own styles, before ours are added. Everything else keeps its size relative to
  // the usual paragraph. A chapter with little text (a title page) uses the size found earlier in the book.
  function evenOut(known) {
    var groups = {}, sizes = [], total = 0, all = document.body.getElementsByTagName('*'), i, e, s;
    var probe = document.createElementNS('http://www.w3.org/1999/xhtml', 'p');
    probe.setAttribute('style', 'font-size:16px!important');
    document.body.appendChild(probe);
    var unit = parseFloat(getComputedStyle(probe).fontSize) / 16;
    document.body.removeChild(probe);
    var n = all.length;
    for (i = 0; i < n; i++) {
      e = all[i];
      s = getComputedStyle(e);
      var size = parseFloat(s.fontSize) / unit;
      sizes.push(size);
      if (e.localName !== 'p' && e.localName !== 'div') continue;
      if (s.textAlign === 'center' || s.textAlign === 'right' || s.textAlign === '-webkit-center') continue;
      if (e.localName === 'div' && e.querySelector('p,div,table,ul,ol,blockquote,h1,h2,h3,h4,img,svg')) continue;
      var len = e.textContent.length;
      if (len < 2 || (e.closest && e.closest('blockquote,table,li,aside'))) continue;
      var key = e.localName + '.' + e.className + '/' + size.toFixed(1);
      var g = groups[key] || (groups[key] = { size: size, len: 0, list: [] });
      g.len += len; g.list.push(e); total += len;
    }
    var bySize = {}, best = 0, base = known || 0, k;
    for (k in groups) {
      var z = groups[k].size.toFixed(1);
      bySize[z] = (bySize[z] || 0) + groups[k].len;
      if (total > 1500 && bySize[z] > best) { best = bySize[z]; base = groups[k].size; }
    }
    if (total > 1500) bodySize = base;
    for (k in groups) {
      if (Math.abs(groups[k].size - base) > 0.6 || (groups[k].len < total * 0.05 && groups[k].list[0].className)) continue;
      groups[k].list.forEach(function (p) { p.classList.add('pr-p'); });
    }
    // Wrappers holding most of the text only add margins around the page.
    if (total > 1500) for (i = 0; i < n; i++) {
      e = all[i];
      if (/^(div|section|article|main|span)$/.test(e.localName) && !e.classList.contains('pr-p') && e.textContent.length > total * 0.6)
        e.classList.add('pr-w');
    }
    if (base && Math.abs(base - 16) > 0.3) {
      document.body.style.setProperty('font-size', '16px', 'important');
      for (i = 0; i < n; i++)
        all[i].style.setProperty('font-size', (sizes[i] * 16 / base).toFixed(2) + 'px', 'important');
    }
  }

  function boldStarts() {
    nodes.slice().forEach(function (n) {
      if (!/[^\s]/.test(n.data)) return;
      var f = document.createDocumentFragment(), last = 0, m;
      var re = /[A-Za-z\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF]+/g;
      while ((m = re.exec(n.data))) {
        var len = m[0].length, take = len <= 3 ? 1 : Math.ceil(len * 0.4);
        if (m.index > last) f.appendChild(document.createTextNode(n.data.slice(last, m.index)));
        var b = document.createElementNS('http://www.w3.org/1999/xhtml', 'b');
        b.className = 'pr-b';
        b.textContent = m[0].slice(0, take);
        f.appendChild(b);
        last = m.index + take;
      }
      if (last < n.data.length) f.appendChild(document.createTextNode(n.data.slice(last)));
      n.parentNode.replaceChild(f, n);
    });
  }

  function open(o) {
    done = false; exact = true; bodySize = o.body || 0;
    if (o.even && !box) evenOut(o.body);
    function go() {
      if (done) return;
      try { place(); } catch (e) { exact = false; try { measure(); show(0); } catch (x) { pages = 1; page = 0; } }
      root.style.visibility = 'visible';
      done = true;
    }
    function place() {
      layout(o.css, o.w, o.h);
      index();
      if (pages === 1 && !/\S/.test(text) && box.querySelector('img,svg')) { // a cover or full-page picture: centred
        box.style.cssText = 'display:flex!important;flex-direction:column;justify-content:center;align-items:center;height:' + H + 'px!important;padding:0!important';
        var pic = box.querySelectorAll('img,svg');
        for (var i = 0; i < pic.length; i++) pic[i].style.setProperty('display', 'block', 'important'); // no room kept for a line of text
        measure();
      }
      var offset = null;
      if (o.path != null) offset = fromPath(o.path);
      else if (o.offset != null) offset = o.offset;
      else if (o.chars != null) offset = fromCharIndex(o.chars);
      if (o.bold) { boldStarts(); index(); measure(); }
      if (o.last) show(pages - 1);
      else if (o.fraction != null) show(Math.floor(o.fraction * pages));
      else if (o.anchor) anchor(o.anchor);
      else show(offset == null ? 0 : pageOfOffset(offset));
    }
    if (document.fonts && document.fonts.status !== 'loaded') {
      layout(o.css, o.w, o.h);
      document.fonts.ready.then(go, go);
      setTimeout(go, 1500);
    } else {
      layout(o.css, o.w, o.h); // may start loading the reading font
      if (document.fonts && document.fonts.status !== 'loaded') { document.fonts.ready.then(go, go); setTimeout(go, 1500); }
      else go();
    }
    return true;
  }

  function anchor(id) {
    var el = document.getElementById(id) || document.getElementsByName(id)[0];
    if (!el) return show(0);
    var r = el.getClientRects();
    return show(r.length ? pageOfRect(r[0]) : pageOfOffset(ofElement(el)));
  }

  function blockOf(n) {
    var e = n.parentNode;
    while (e && e !== document.body && /^inline/.test(getComputedStyle(e).display)) e = e.parentNode;
    return e;
  }

  function wordChar(c) { return /[A-Za-z0-9'\u2019\u00C0-\u024F\u0370-\u03FF\u0400-\u04FF-]/.test(c); }

  function wordAt(x, y) {
    var r = document.caretRangeFromPoint(x, y);
    if (!r || r.startContainer.nodeType !== 3) return '';
    var n = nodes.indexOf(r.startContainer);
    if (n < 0) return '';
    var o = starts[n] + r.startOffset;
    if (!wordChar(text.charAt(o)) && o > 0 && wordChar(text.charAt(o - 1))) o--;
    if (!wordChar(text.charAt(o))) return '';
    var block = blockOf(nodes[n]), a = o, b = o;
    function joined(i) { var k = nodeAt(i); return nodes[k] && (k === n || blockOf(nodes[k]) === block); }
    while (a > 0 && wordChar(text.charAt(a - 1)) && joined(a - 1)) a--;
    while (b + 1 < text.length && wordChar(text.charAt(b + 1)) && joined(b + 1)) b++;
    return text.slice(a, b + 1).replace(/\u2019/g, "'").replace(/^['-]+|['-]+$/g, '');
  }

  function linkAt(x, y) {
    var e = document.elementFromPoint(x, y);
    while (e && e.localName !== 'a') e = e.parentElement;
    return e && e.getAttribute('href') ? e.href : '';
  }

  return {
    open: open,
    ready: function () { return done ? state() : null; },
    next: function () { return page + 1 < pages ? show(page + 1) : null; },
    prev: function () { return page > 0 ? show(page - 1) : null; },
    restyle: function (css, w, h, offset) { layout(css, w, h); return show(pageOfOffset(offset)); },
    where: where,
    anchor: anchor,
    word: wordAt,
    link: linkAt,
    // for tests
    path: function (p) { return fromPath(p); },
    textAt: function (o, n) { return text.substr(o, n); }
  };
})();
