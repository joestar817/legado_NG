(function install(window) {
    'use strict';
    if (window.__ngEpub) return;
    var document = window.document, Node = window.Node, NodeFilter = window.NodeFilter, Range = window.Range;
    var HTMLMediaElement = window.HTMLMediaElement, MouseEvent = window.MouseEvent, URL = window.URL;
    var getComputedStyle = window.getComputedStyle.bind(window), requestAnimationFrame = window.requestAnimationFrame.bind(window);
    var matchMedia = window.matchMedia.bind(window), performance = window.performance, Intl = window.Intl;
    var linkHandler = null;
    document.addEventListener('click', function (event) {
        if (!linkHandler || event.defaultPrevented) return;
        var link = event.target;
        while (link && link.localName !== 'a') link = link.parentElement;
        var href = link && (link.getAttribute('href') || link.getAttributeNS('http://www.w3.org/1999/xlink', 'href'));
        if (!href) return;
        var observer = event.target;
        while (observer && !triggerObservers.has(observer)) observer = observer.parentElement;
        // All navigation stays native, including same-document hashes. Only browser
        // user activation may dispatch it; synthetic book/trigger clicks cannot.
        event.preventDefault();
        if (!event.isTrusted || state.status !== 'ready' || observer) return;
        try { linkHandler({ token: state.token, href: new URL(href, document.baseURI).href,
            location: sourceLocation() }); } catch (_) { /* Native navigation is unavailable. */ }
    });
    Object.defineProperty(window, '__ngEpubInstall', { value: function (target) {
        if (target.location.origin !== window.location.origin) throw new Error('EPUB document origin mismatch');
        if (window.__ngEpubContentInstall) window.__ngEpubContentInstall(target);
        install(target); return target.__ngEpub;
    } });
    // External sheets are adapted by the resource gateway; inline CSS needs the same
    // preservation before the browser drops the legacy declaration from CSSOM.
    function legacyCss(css) {
        var out = '', i = 0, start = true, parentheses = 0;
        while (i < css.length) {
            var c = css[i];
            if (c === '/' && css[i + 1] === '*') {
                var end = css.indexOf('*/', i + 2); end = end < 0 ? css.length : end + 2;
                out += css.slice(i, end); i = end; continue;
            }
            if (c === '"' || c === "'") {
                var quote = c; out += c; i++;
                while (i < css.length) {
                    var next = css[i++]; out += next;
                    if (next === '\\' && i < css.length) out += css[i++];
                    else if (next === quote) break;
                }
                start = false; continue;
            }
            if (start && !parentheses && /^duokan-bleed\s*:/i.test(css.slice(i))) {
                out += '--ng-duokan-bleed'; i += 12; start = false; continue;
            }
            out += c; i++;
            if (c === '(') parentheses++;
            if (c === ')') parentheses = Math.max(0, parentheses - 1);
            if (!parentheses && (c === '{' || c === ';')) start = true;
            else if (!/\s/.test(c)) start = false;
        }
        return out;
    }
    document.querySelectorAll('style').forEach(function (el) { var css = legacyCss(el.textContent); if (css !== el.textContent) el.textContent = css; });
    document.querySelectorAll('[style]').forEach(function (el) { var css = legacyCss(el.getAttribute('style')); if (css !== el.getAttribute('style')) el.setAttribute('style', css); });
    var root = document.documentElement, body = document.body || root;
    var originalRoot = root.getAttribute('style'), originalBody = body.getAttribute('style');
    var originalViewport = Array.from(document.getElementsByTagName('meta')).find(function (meta) {
        return (meta.getAttribute('name') || '').toLowerCase() === 'viewport';
    });
    var fixedViewport = originalViewport ? originalViewport.content : '';
    var adjusted = new Map();
    var resourceWarnings = new Set();
    var state = { status: 'idle' }, options, generation = 0, axis = 'x', sign = 1, extent = 1;
    // Document-local source position; page numbers are only derived layout data.
    // The host maps these coordinates to its existing content positions.
    var readingAnchor = null, viewportWidth = 0, viewportHeight = 0;
    var selectedRange = null, dragAnchor = null;
    var galleries = [], galleryIndexes = new WeakMap();
    var sourceNodes = [], sourceOffsets = new WeakMap(), sourceLengths = new WeakMap(), sourceText = '', sourceAnchors = new Map(), chapterBoundaries = [];
    var displayOffsets = new WeakMap(), displayText = '', textTransform = null;
    var textRequest = null, contentCoordinates = false, contentCache = null;
    var resourceWaits = new Set(), paintedHighlights = null;
    var pageStartsCache = null;
    var readerFonts = {
        reader: { family: 'NGReaderFont', url: null, face: null, failed: false },
        title: { family: 'NGTitleFont', url: null, face: null, failed: false }
    };
    function readerFamily(reader) {
        return (reader.hasFont ? 'NGReaderFont,' : '') + (reader.fontFamily || 'sans-serif');
    }
    async function loadReaderFont(kind, requested, mine) {
        var cached = readerFonts[kind], face = null, failed = false;
        requested = requested || null;
        if (requested === cached.url) return cached.failed;
        if (requested) {
            var url = new URL(requested, document.baseURI);
            if (url.origin !== window.location.origin || url.username || url.password) throw new Error('阅读字体来源无效');
            face = new FontFace(cached.family, 'url(' + JSON.stringify(url.href) + ')');
            try { await face.load(); }
            catch (_) { failed = true; face = null; }
            if (mine !== generation) return false;
        }
        // A rejected user font is a resource failure, not a failed chapter. Do not keep
        // the previous font after a failed switch, or retry the same revision every turn.
        if (cached.face) document.fonts.delete(cached.face);
        cached.url = requested; cached.face = face; cached.failed = failed;
        if (face) document.fonts.add(face);
        return failed;
    }

    (function indexSource() {
        var walker = document.createTreeWalker(body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT), node;
        while ((node = walker.nextNode())) {
            var element = node.nodeType === Node.ELEMENT_NODE ? node : node.parentElement;
            if (element.closest('script,style,rt,rp,svg')) continue;
            if (node.nodeType === Node.ELEMENT_NODE) {
                [node.id, node.localName === 'a' && node.getAttribute('name')].forEach(function (id) {
                    if (id && !sourceAnchors.has(id)) sourceAnchors.set(id, sourceText.length);
                });
            } else { sourceOffsets.set(node, sourceText.length); sourceLengths.set(node, node.length); sourceNodes.push(node); sourceText += node.data; }
        }
        if (body.id) sourceAnchors.set(body.id, 0);
    })();
    // Canvas scripts are disabled; expose the author's accessible fallback rather than a blank bitmap.
    body.querySelectorAll('canvas').forEach(function (canvas) {
        if (!canvas.textContent.trim()) return;
        var fallback = document.createElementNS('http://www.w3.org/1999/xhtml', 'div');
        if (canvas.hasAttribute('data-ng-epub-source')) {
            fallback.setAttribute('data-ng-epub-source', canvas.getAttribute('data-ng-epub-source'));
            canvas.removeAttribute('data-ng-epub-source');
        }
        while (canvas.firstChild) fallback.appendChild(canvas.firstChild);
        canvas.after(fallback); canvas.hidden = true;
    });
    function applyTextTransform() {
        displayOffsets = new WeakMap();
        sourceNodes.forEach(function (node) { displayOffsets.set(node, sourceOffsets.get(node)); });
        displayText = sourceText;
    }
    function displayOffset(node, offset) { return (displayOffsets.get(node) || 0) + (offset || 0); }
    function textOffset(node, offset, after) {
        if (contentCoordinates) return window.__ngEpubContent.offset(node, offset || 0, !!after);
        var value = displayOffset(node, offset); return textTransform ? textTransform.toSource(value, !!after) : value;
    }
    function displayPoint(offset) {
        offset = Math.max(0, Math.min(displayText.length, offset));
        for (var i = 0; i < sourceNodes.length; i++) {
            var node = sourceNodes[i], start = displayOffsets.get(node);
            if (offset < start + node.length || i === sourceNodes.length - 1) return { node: node, offset: offset - start };
        }
        return null;
    }
    function textPoint(offset, after) {
        if (contentCoordinates) return window.__ngEpubContent.point(offset, !!after);
        offset = Math.max(0, Math.min(sourceText.length, offset));
        return displayPoint(textTransform ? textTransform.toDisplay(offset, !!after) : offset);
    }
    applyTextTransform(null);
    function sourceLocation() {
        var anchor = readingAnchor;
        if (!anchor) return null;
        var sourceOffset = textOffset(anchor.node, anchor.offset), localOffset = anchor.offset || 0;
        var node = anchor.node, path = [];
        if (textTransform && sourceOffsets.has(anchor.node)) for (var i = 0; i < sourceNodes.length; i++) {
            var original = sourceNodes[i], start = sourceOffsets.get(original);
            if (sourceOffset < start + sourceLengths.get(original) || i === sourceNodes.length - 1) {
                node = original; localOffset = sourceOffset - start; break;
            }
        }
        while (node && node !== body) {
            var parent = node.parentNode;
            if (!parent) return null;
            path.unshift(Array.prototype.indexOf.call(parent.childNodes, node)); node = parent;
        }
        if (node !== body) return null;
        var result = { nodePath: path, offset: localOffset, textOffset: sourceOffset, version: 1 };
        if (textTransform && sourceOffsets.has(anchor.node)) result.display = {
            revision: textTransform.revision, offset: displayOffset(anchor.node, anchor.offset) };
        if (result.display) result.ownerOffset = textTransform.ownerOffset(result.display.offset, false);
        return result;
    }
    function locationAnchor(value) {
        if (contentCoordinates && value && Number.isInteger(value.textOffset)) return textPoint(value.textOffset);
        if (!value || value.version !== 1 || !Array.isArray(value.nodePath)) return null;
        if (value.display && textTransform && value.display.revision === textTransform.revision &&
            Number.isInteger(value.display.offset) && value.display.offset >= 0 && value.display.offset <= displayText.length &&
            textTransform.toSource(value.display.offset, false) === value.textOffset) return displayPoint(value.display.offset);
        var node = body;
        for (var i of value.nodePath) { node = node.childNodes[i]; if (!node) return null; }
        if ((value.display || (textTransform && node.nodeType === Node.TEXT_NODE)) && Number.isInteger(value.textOffset)) {
            var offset = value.textOffset;
            if (Number.isInteger(value.ownerOffset) && value.ownerOffset >= 0 && value.ownerOffset <= sourceText.length)
                offset = Math.max(offset, value.ownerOffset);
            return textPoint(offset);
        }
        return { node: node, offset: node.nodeType === Node.TEXT_NODE ? Math.min(value.offset || 0, node.length) : undefined };
    }
    var highlights = [], highlightRects = [], noteHitRects = [], highlightLayer;
    var triggerObservers = new Set();
    function prepareTriggers() {
        Array.from(document.getElementsByTagNameNS('http://www.idpf.org/2007/ops', 'trigger')).forEach(function (trigger) {
            var observer = document.getElementById(trigger.getAttributeNS('http://www.w3.org/2001/xml-events', 'observer'));
            var event = trigger.getAttributeNS('http://www.w3.org/2001/xml-events', 'event');
            var target = document.getElementById(trigger.getAttribute('ref')), action = trigger.getAttribute('action');
            if (!observer || !target || !['click','dblclick','ended','play','pause'].includes(event)) return;
            if (!['play','pause','resume','mute','unmute','show','hide'].includes(action)) return;
            if (event === 'click' || event === 'dblclick') {
                triggerObservers.add(observer);
                if (!observer.hasAttribute('data-ng-trigger-control')) {
                    observer.setAttribute('data-ng-trigger-control', '');
                    if (!observer.hasAttribute('tabindex')) observer.setAttribute('tabindex', '0');
                    if (!observer.hasAttribute('role')) observer.setAttribute('role', 'button');
                    observer.addEventListener('keydown', function (key) {
                        if (key.key === 'Enter' || key.key === ' ') { key.preventDefault(); observer.dispatchEvent(new MouseEvent('click', { bubbles: true })); }
                    });
                }
            }
            observer.addEventListener(event, function () {
                if (action === 'show' || action === 'hide') target.style.visibility = action === 'show' ? 'visible' : 'hidden';
                else if (target instanceof HTMLMediaElement) {
                    if (action === 'mute' || action === 'unmute') target.muted = action === 'mute';
                    else if (action === 'pause') target.pause();
                    else { if (action === 'play') target.currentTime = 0; target.play().catch(function (error) { resourceWarnings.add('媒体播放失败：' + error.message); }); }
                }
            });
        });
    }
    prepareTriggers();
    document.querySelectorAll('audio,video').forEach(function (media) {
        // With book scripts disabled, every media element must retain a usable control surface.
        media.controls = true; media.autoplay = false; media.preload = 'none';
        media.removeAttribute('autoplay');
    });
    function highlightRange(value) {
        var display = value.display, a, b;
        if (display && textTransform && display.revision === textTransform.revision) {
            if (Number.isInteger(display.from) && display.from === display.to && display.from >= 0 && display.to <= displayText.length &&
                value.from === value.to && [textTransform.toSource(display.from, false), textTransform.toSource(display.from, true)].includes(value.from)) return null;
            if (!Number.isInteger(display.from) || !Number.isInteger(display.to) || display.from < 0 ||
                display.to > displayText.length || display.to <= display.from ||
                textTransform.toSource(display.from, false) !== value.from || textTransform.toSource(display.to, true) !== value.to)
                throw new Error('显示选区与原文映射不一致');
            a = displayPoint(display.from); b = displayPoint(display.to);
        } else {
            if (value.to <= value.from) return null;
            var from = value.from, to = value.to;
            if (Number.isInteger(value.ownerFrom) && value.ownerFrom >= 0 && value.ownerFrom <= sourceText.length) from = Math.max(from, value.ownerFrom);
            if (Number.isInteger(value.ownerTo) && chapterBoundaries.some(function (chapter) { return chapter.offset === value.ownerTo; })) {
                var ownerEnd = sourceText.length;
                chapterBoundaries.forEach(function (chapter) { if (chapter.offset > value.ownerTo) ownerEnd = Math.min(ownerEnd, chapter.offset); });
                to = Math.min(to, ownerEnd);
            }
            if (to <= from) return null;
            if (textTransform) {
                var first = textTransform.toDisplay(from, false), last = textTransform.toDisplay(to, true);
                var firstOwner = Number.isInteger(value.ownerFrom) && textTransform.ownerBounds(value.ownerFrom);
                var lastOwner = Number.isInteger(value.ownerTo) && textTransform.ownerBounds(value.ownerTo);
                if (firstOwner) first = Math.max(first, firstOwner.from);
                if (lastOwner) last = Math.min(last, lastOwner.to);
                if (last <= first) return null;
                a = displayPoint(first); b = displayPoint(last);
            } else { a = textPoint(from); b = textPoint(to, true); }
        }
        if (!a || !b) return null;
        var range = document.createRange(); range.setStart(a.node, a.offset); range.setEnd(b.node, b.offset); return range;
    }
    var fullLineUnderlines = [], fullLineLayer, fullLineClip;
    function bodyTranslation() {
        var matrix = /^matrix\(([^)]+)\)$/.exec(getComputedStyle(body).transform);
        var values = matrix && matrix[1].split(',').map(Number);
        return values ? { x:values[4], y:values[5], scale:Math.abs(values[3]) || 1 } : { x:0, y:0, scale:1 };
    }
    function prepareFullLineUnderlines() {
        fullLineUnderlines = [];
        var spec = options.fullLineUnderline;
        if (!spec || body === root) return;
        var translation = bodyTranslation(), groups = new Map(), range = document.createRange();
        sourceNodes.forEach(function (node) {
            var parent = node.parentElement;
            // Native rich HTML blocks are drawn by their own renderer, without paper lines.
            if (!node.data.trim() || !parent || parent.closest('svg,math,table,pre,rt,rp') || getComputedStyle(parent).visibility !== 'visible') return;
            var block = parent;
            while (block.parentElement && block !== body && /^(inline|contents)$/.test(getComputedStyle(block).display)) block = block.parentElement;
            var lines = groups.get(block); if (!lines) { lines = []; groups.set(block,lines); }
            var vertical = /^(vertical|sideways)/.test(getComputedStyle(parent).writingMode);
            range.selectNodeContents(node);
            Array.from(range.getClientRects()).forEach(function (r) {
                if (!(r.width > 0 && r.height > 0)) return;
                var a = vertical ? r.top-translation.y : r.left-translation.x, b = a+(vertical ? r.height : r.width);
                var top = vertical ? r.left-translation.x : r.top-translation.y, bottom = top+(vertical ? r.width : r.height);
                var size = vertical ? viewportHeight : viewportWidth, page = Math.floor((a+.5)/size);
                var line = lines.find(function (line) { return line.page===page && line.vertical===vertical &&
                    Math.min(line.bottom,bottom)-Math.max(line.top,top)>Math.min(line.bottom-line.top,bottom-top)/2; });
                if (line) { line.a=Math.min(line.a,a);line.b=Math.max(line.b,b);line.top=Math.min(line.top,top);line.bottom=Math.max(line.bottom,bottom); }
                else lines.push({ a:a,b:b,top:top,bottom:bottom,page:page,extent:size,vertical:vertical,blocked:[] });
            });
        });
        groups.forEach(function (lines) { fullLineUnderlines.push.apply(fullLineUnderlines,lines); });
        var blocked = window.__ngEpubContent ? window.__ngEpubContent.ruleUnderlineRects() : [];
        blocked.forEach(function (r) { fullLineUnderlines.forEach(function (line) {
            var a=line.vertical?r.top-translation.y:r.left-translation.x, b=a+(line.vertical?r.height:r.width);
            var top=line.vertical?r.left-translation.x:r.top-translation.y, bottom=top+(line.vertical?r.width:r.height);
            if(a<line.b && b>line.a && Math.min(line.bottom,bottom)>Math.max(line.top,top))line.blocked.push([a,b]);
        }); });
    }
    // Same quadratic half-waves as the native reader, along the writing direction.
    function fullLineWave(start, end, cross, vertical, scale, waveHeight) {
        function point(along, across) {
            return vertical ? across + ' ' + along : along + ' ' + across;
        }
        var path = 'M' + point(start, cross), rise = -waveHeight;
        var step = Math.max(1, 6 * scale);
        for (var x = start; x < end; x += step) {
            var next = Math.min(x + step, end);
            path += ' Q' + point((x + next) / 2, cross + rise) + ' ' + point(next, cross);
            rise = -rise;
        }
        return path;
    }
    function setFullLineClip(top, bottom) {
        if (fullLineClip && fullLineClip.top === top && fullLineClip.bottom === bottom) return;
        fullLineClip = { top: top, bottom: bottom };
        paintFullLineUnderlines();
    }
    function paintFullLineUnderlines() {
        if (fullLineLayer) fullLineLayer.replaceChildren();
        var spec = options.fullLineUnderline;
        if (!spec || !fullLineUnderlines.length) return;
        if (!fullLineLayer) {
            fullLineLayer=document.createElementNS('http://www.w3.org/2000/svg','svg');
            fullLineLayer.setAttribute('aria-hidden','true');fullLineLayer.setAttribute('data-ng-full-underline','');
            style(fullLineLayer,{position:'fixed',inset:'0',width:'100%',height:'100%',overflow:'hidden','pointer-events':'none','user-select':'none','z-index':'2147483638'});
            root.appendChild(fullLineLayer);
        }
        var translation=bodyTranslation();
        fullLineUnderlines.forEach(function (line) {
            var rect=line.vertical?{left:line.top+translation.x,right:line.bottom+translation.x,top:line.a+translation.y,bottom:line.b+translation.y}
                :{left:line.a+translation.x,right:line.b+translation.x,top:line.top+translation.y,bottom:line.bottom+translation.y};
            rect.width=rect.right-rect.left;rect.height=rect.bottom-rect.top;
            if(!visible(rect))return;
            var start=spec.extend?line.page*line.extent:line.a,end=spec.extend?start+line.extent:line.b,segments=[],cursor=start;
            line.blocked.slice().sort(function(a,b){return a[0]-b[0];}).forEach(function(blocked){
                var a=Math.max(start,Math.min(end,blocked[0])),b=Math.max(start,Math.min(end,blocked[1]));
                if(b<=cursor)return;if(a>cursor)segments.push([cursor,a]);cursor=Math.max(cursor,b);
            });
            if(cursor<end)segments.push([cursor,end]);
            var cross=line.vertical?rect.left-spec.offset*translation.scale:rect.bottom+spec.offset*translation.scale;
            var width = spec.width * translation.scale, waveHeight = spec.wavy ? 3 * translation.scale : 0;
            // Only a fully visible final row may borrow the space below its text.
            // Keep the measured ranges intact so the line moves back with the next scroll.
            if (fullLineClip && !line.vertical && spec.offset >= 0 &&
                rect.top >= fullLineClip.top && rect.bottom <= fullLineClip.bottom) {
                var space = fullLineClip.bottom - rect.bottom;
                var gap = Math.min(1, Math.max(0, space - width - waveHeight));
                var limit = fullLineClip.bottom - gap;
                if (cross + (width + waveHeight) / 2 > limit && !fullLineUnderlines.some(function (next) {
                    return !next.vertical && next.top >= line.bottom && next.bottom + translation.y <= fullLineClip.bottom;
                })) {
                    space = Math.max(1 / window.devicePixelRatio, space);
                    width = Math.min(width, space);
                    waveHeight = Math.min(waveHeight, space - width);
                    cross = limit - (width + waveHeight) / 2;
                }
            }
            segments.forEach(function(segment){
                var shape=document.createElementNS(fullLineLayer.namespaceURI,spec.wavy?'path':'line');
                if (spec.wavy) {
                    var shift = line.vertical ? translation.y : translation.x;
                    shape.setAttribute('d', fullLineWave(segment[0]+shift, segment[1]+shift, cross, line.vertical, translation.scale, waveHeight));
                    style(shape,{fill:'none','stroke-linejoin':'round'});
                } else {
                    shape.setAttribute('x1',line.vertical?cross:segment[0]+translation.x);shape.setAttribute('x2',line.vertical?cross:segment[1]+translation.x);
                    shape.setAttribute('y1',line.vertical?segment[0]+translation.y:cross);shape.setAttribute('y2',line.vertical?segment[1]+translation.y:cross);
                }
                style(shape,{stroke:spec.color,'stroke-width':width,'stroke-dasharray':spec.dash?spec.dash.map(function(n){return n*translation.scale;}).join(' '):'none'});
                fullLineLayer.appendChild(shape);
            });
        });
    }
    function paintHighlights() {
        if (body === root) return;
        paintedHighlights = JSON.stringify(highlights);
        paintSelection();
        paintFullLineUnderlines();
        if (window.__ngEpubContent) window.__ngEpubContent.paintUnderlines(visible);
        if (!highlightLayer) {
            highlightLayer = document.createElement('div');
            highlightLayer.setAttribute('aria-hidden', 'true');
            style(highlightLayer, { position: 'fixed', inset: '0', 'pointer-events': 'none', 'z-index': '2147483640', overflow: 'hidden' });
            root.appendChild(highlightLayer);
        }
        highlightLayer.replaceChildren(); highlightRects = []; noteHitRects = [];
        highlights.forEach(function (value) {
            var range;
            try { range = highlightRange(value); }
            catch (_) { resourceWarnings.add('部分高亮与当前显示文本不一致'); return; }
            if (!range) return;
            Array.from(range.getClientRects()).filter(visible).forEach(function (r) {
                if (!value.character || value.clickable) highlightRects.push({ rect: r, value: value });
                if (value.character && !value.underlineMode) return;
                var isCharacter = !!value.character;
                var underlineMode = isCharacter ? value.underlineMode : value.style === 2 ? 3 : value.style;
                var lineWidth = isCharacter ? value.lineWidth : 2;
                var lineOffset = isCharacter ? value.lineOffset : 0;
                var mark = document.createElement('span'), color = value.color || '#ffff7b';
                var lineStyle = ['', 'solid', 'dashed', '', 'double'][underlineMode];
                var borderWidth = underlineMode === 4 ? lineWidth * 2 + 1 : lineWidth;
                var isUnderline = isCharacter || value.style;
                style(mark, { position: 'absolute', left: r.left + 'px', top: (r.top + lineOffset) + 'px', width: r.width + 'px', height: r.height + 'px',
                    'box-sizing': 'border-box', background: isUnderline ? 'transparent' : color,
                    opacity: isUnderline ? '1' : String(72 / 255),
                    'border-bottom': lineStyle ? borderWidth + 'px ' + lineStyle + ' ' + color : 'none' });
                if (underlineMode === 3) {
                    var waveHeight = isCharacter ? Math.max(5, lineWidth + 4) : 5;
                    var wave = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
                    wave.setAttribute('width', r.width); wave.setAttribute('height', waveHeight);
                    style(wave, { position: 'absolute', left: '0', bottom: '0' });
                    var line = document.createElementNS(wave.namespaceURI, 'path'), d = 'M0 ' + waveHeight / 2;
                    for (var x = 0; x < r.width; x += 8) d += ' q2 -3 4 0 q2 3 4 0';
                    line.setAttribute('d', d); line.setAttribute('fill', 'none'); line.setAttribute('stroke', color);
                    if (isCharacter) line.setAttribute('stroke-width', lineWidth);
                    wave.appendChild(line); mark.appendChild(wave);
                }
                highlightLayer.appendChild(mark);
            });
        });
        if (window.__ngEpubContent) window.__ngEpubContent.noteRects().filter(visible).forEach(function (r) {
            var icon = document.createElement('img'); icon.src = r.image; icon.setAttribute('aria-hidden', 'true');
            style(icon, { position: 'absolute', left: r.left + 'px', top: r.top + 'px', width: r.width + 'px', height: r.height + 'px',
                border: '0', padding: '0', margin: '0', 'max-width': 'none', 'max-height': 'none', 'pointer-events': 'none', 'user-select': 'none' });
            highlightLayer.appendChild(icon); noteHitRects.push(r);
        });
    }
    function justifyPageLines() {
        var reader = options.readerStyle || options.readerDefaults || {};
        if (!reader.bottomJustify || !window.__ngEpubContent || state.scrolled || state.mode==='FIXED' || state.cover ||
            !options.readerStyle && (options.features || {}).paragraph!==false) return;
        var page=state.pageIndex; place(0);
        try {
            var css=getComputedStyle(body),box=body.getBoundingClientRect(),vertical=state.mode!=='HORIZONTAL',reverse=state.mode==='VERTICAL_RL';
            var end=vertical ? reverse ? viewportWidth-box.left-parseFloat(css.paddingLeft)-parseFloat(css.borderLeftWidth)
                :box.right-parseFloat(css.paddingRight)-parseFloat(css.borderRightWidth)
                :box.bottom-parseFloat(css.paddingBottom)-parseFloat(css.borderBottomWidth);
            var start=vertical ? reverse ? viewportWidth-box.right+parseFloat(css.paddingRight)+parseFloat(css.borderRightWidth)
                :box.left+parseFloat(css.paddingLeft)+parseFloat(css.borderLeftWidth)
                :box.top+parseFloat(css.paddingTop)+parseFloat(css.borderTopWidth);
            var result=window.__ngEpubContent.justifyLines({vertical:vertical,reverse:reverse,cross:viewportWidth,
                extent:extent,sign:sign,start:start,end:end,advance:reader.lineHeight || parseFloat(css.lineHeight)});
            if(result.shifted)indexContentNodes();
        } finally { place(page); }
    }
    function setHighlights(values) {
        highlights = values || [];
        // A parent may update marks while this document is still being configured.
        // configureLayout paints the latest marks after the new layout becomes ready.
        if (state.status === 'ready' && JSON.stringify(highlights) !== paintedHighlights) paintHighlights();
    }
    var selectionLayer, selectionHighlightTransparent = false;
    function setSelectionTransparent(value) {
        if (selectionHighlightTransparent === !!value && document.getElementById('ng-epub-selection-style')) return;
        selectionHighlightTransparent = !!value;
        var sheet = document.getElementById('ng-epub-selection-style');
        if (!sheet) {
            sheet = document.createElementNS('http://www.w3.org/1999/xhtml', 'style');
            sheet.id = 'ng-epub-selection-style'; (document.head || root).appendChild(sheet);
        }
        // Browser selection fills inline line-height/ancestor boxes. The native reader
        // fills only selected text cells, so retain the DOM range but paint its text rects.
        sheet.textContent = '::selection { background-color: transparent !important; color: inherit !important; }';
        paintSelection();
    }
    function selectedTextRects(range) {
        var rects = [], walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
        walker.currentNode = range.startContainer;
        var node = range.startContainer.nodeType === Node.TEXT_NODE ? range.startContainer : walker.nextNode();
        var part = document.createRange();
        while (node) {
            if (sourceOffsets.has(node) && range.intersectsNode(node) && !node.parentElement.closest('script,style,rt,rp') &&
                getComputedStyle(node.parentElement).visibility === 'visible') {
                var from = node === range.startContainer ? range.startOffset : 0;
                var to = node === range.endContainer ? range.endOffset : node.length;
                if (to > from) {
                    part.setStart(node, from); part.setEnd(node, to);
                    rects.push.apply(rects, Array.from(part.getClientRects()).filter(visible));
                }
            }
            if (node === range.endContainer) break;
            node = walker.nextNode();
        }
        return rects;
    }
    function paintSelection() {
        if (selectionLayer) selectionLayer.replaceChildren();
        if (!selectedRange || selectionHighlightTransparent || body === root || !options || !options.selectionColor) return;
        var rects = selectedTextRects(selectedRange);
        if (!rects.length) return;
        if (!selectionLayer) {
            selectionLayer = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            selectionLayer.setAttribute('data-ng-selection', ''); selectionLayer.setAttribute('aria-hidden', 'true');
            style(selectionLayer, { position: 'fixed', inset: '0', width: '100%', height: '100%', overflow: 'hidden',
                'pointer-events': 'none', 'user-select': 'none', 'z-index': '2147483641' });
            root.appendChild(selectionLayer);
        }
        var shape = document.createElementNS(selectionLayer.namespaceURI, 'path');
        // One path fills overlapping text fragments once, without darker stacked alpha.
        shape.setAttribute('d', rects.map(function (r) {
            return 'M' + r.left + ' ' + r.top + 'H' + r.right + 'V' + r.bottom + 'H' + r.left + 'Z';
        }).join(''));
        style(shape, { fill: options.selectionColor, stroke: 'none', 'fill-rule': 'nonzero' });
        selectionLayer.appendChild(shape);
    }
    function revealText(offset) {
        var point = offset && typeof offset === 'object' ? locationAnchor(offset) : textPoint(offset); if (!point) return null;
        var range = document.createRange(); range.setStart(point.node, point.offset);
        range.setEnd(point.node, Math.min(point.node.length, point.offset + 1));
        var shown = Array.from(range.getClientRects()).some(visible);
        if (!shown) { restoreAnchor(point); readingAnchor = point; paintHighlights(); }
        return { moved: !shown, page: state.pageIndex };
    }
    var overlayElement, overlayClass;
    function mediaOverlay(value) {
        if (overlayElement && overlayClass) overlayElement.classList.remove(overlayClass);
        overlayElement = value.fragment ? document.getElementById(value.fragment) : null;
        overlayClass = value.activeClass || 'ng-epub-overlay-active';
        if (!document.getElementById('ng-epub-overlay-style')) {
            var sheet = document.createElementNS('http://www.w3.org/1999/xhtml', 'style');
            sheet.id = 'ng-epub-overlay-style'; sheet.textContent = '.ng-epub-overlay-active { background-color:rgba(255,210,60,.3) !important; }';
            (document.head || root).appendChild(sheet);
        }
        if (overlayElement && !/\s/.test(overlayClass)) overlayElement.classList.add(overlayClass);
    }
    function galleryAt(x, y) {
        var hit = document.elementFromPoint(x, y), element = hit && hit.closest('.duokan-image-gallery');
        return galleries.find(function (g) {
            return g.element === element;
        });
    }
    function changeGallery(g, delta) {
        if (!g) return false;

        var index = Math.max(0, Math.min(g.cells.length - 1, galleryIndexes.get(g.element) + delta));
        galleryIndexes.set(g.element, index);
        g.cells.forEach(function (cell, i) { adjust(cell, { display: i === index ? 'flow-root' : 'none' }); });
        g.controls.setAttribute('aria-label', '第' + (index + 1) + '张，共' + g.cells.length + '张');
        g.dots.forEach(function (dot, i) { dot.style.opacity = i === index ? '0.55' : '0.16'; });
        if (state.status === 'ready') readingAnchor = captureAnchor();
        return true; // A swipe at either end stays in the gallery, never unexpectedly turns the book.
    }
    function clearSelection() {
        delete state.selectionHit;
        selectedRange = null; dragAnchor = null;
        window.getSelection().removeAllRanges();
        if (selectionLayer) selectionLayer.replaceChildren();
    }
    function pointInText(rect, x, y) {
        return visible(rect) && x >= rect.left - 1 && x <= rect.right + 1 && y >= rect.top - 1 && y <= rect.bottom + 1;
    }
    function rangeCaret(node, x, y) {
        if (!sourceOffsets.has(node) || !node.data.trim()) return null;
        var range = document.createRange(), lo = 0, hi = node.length;
        function contains(from, to) {
            range.setStart(node, from); range.setEnd(node, to);
            return Array.from(range.getClientRects()).some(function (r) { return pointInText(r, x, y); });
        }
        if (!contains(lo, hi)) return null;
        // Native caret hit testing can report the wrong offset in reverse multicolumn text.
        // Substring rectangles remain accurate; narrow the original node without rewriting it.
        while (hi - lo > 1) {
            var mid = Math.floor((lo + hi) / 2);
            if (contains(lo, mid)) hi = mid;
            else if (contains(mid, hi)) lo = mid;
            else return null;
        }
        if (lo > 0 && /[\uDC00-\uDFFF]/.test(node.data[lo])) lo--;
        hi = Math.min(node.length, lo + (node.data.codePointAt(lo) > 65535 ? 2 : 1));
        function distance(offset) {
            range.setStart(node, offset); range.collapse(true);
            var r = range.getBoundingClientRect();
            return Math.abs(x - (r.left + r.right) / 2) + Math.abs(y - (r.top + r.bottom) / 2);
        }
        return { node: node, offset: distance(lo) <= distance(hi) ? lo : hi, hitOffset: lo };
    }
    function caret(x, y) {
        var point = document.caretPositionFromPoint ? document.caretPositionFromPoint(x, y) : null;
        var range = !point && document.caretRangeFromPoint ? document.caretRangeFromPoint(x, y) : null;
        var node = point ? point.offsetNode : range && range.startContainer;
        var offset = point ? point.offset : range && range.startOffset;
        if (!node || node.nodeType !== Node.TEXT_NODE || !body.contains(node) || !sourceOffsets.has(node) ||
            node.parentElement.closest('script,style,rt,rp') || !node.data.trim()) return null;
        var probe = document.createRange();
        probe.setStart(node, Math.max(0, offset - 1)); probe.setEnd(node, Math.min(node.length, offset + 1));
        if (!Array.from(probe.getClientRects()).some(function (r) { return pointInText(r, x, y); })) return rangeCaret(node, x, y);
        return { node: node, offset: Math.min(offset, node.length) };
    }
    function rangeText(selectedRange) {
        // Keep ruby annotations and hidden/source-only text out of copied text.
        var walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT);
        var node = selectedRange.startContainer, text = '', lastBlock = null;
        walker.currentNode = node;
        // Both endpoints come from text carets: only visit selected nodes, not the whole chapter on every drag.
        do {
            if (!sourceOffsets.has(node) || !selectedRange.intersectsNode(node) || node.parentElement.closest('script,style,rt,rp') ||
                getComputedStyle(node.parentElement).visibility !== 'visible') continue;
            var part = document.createRange(); part.selectNodeContents(node);
            if (!part.getClientRects().length) continue;
            var chunk = node.data.slice(node === selectedRange.startContainer ? selectedRange.startOffset : 0,
                node === selectedRange.endContainer ? selectedRange.endOffset : node.length);
            if (chunk) {
                var block = node.parentElement.closest('p,div,li,h1,h2,h3,h4,h5,h6,blockquote,td,pre');
                if (text && block !== lastBlock) text += '\n';
                text += chunk; lastBlock = block;
            }
            if (text.length > 32768) throw new Error('选择的文字过长，请缩小范围');
        } while (node !== selectedRange.endContainer && (node = walker.nextNode()));
        return text;
    }
    function selectionResult() {
        if (!selectedRange) return null;
        var rects = selectedTextRects(selectedRange);
        if (!rects.length) return null;
        var text = rangeText(selectedRange);
        if (!text.trim()) return null;
        function box(r) { return { left: r.left, top: r.top, right: r.right, bottom: r.bottom }; }
        var result = { text: text, start: box(rects[0]), end: box(rects[rects.length - 1]),
            from: textOffset(selectedRange.startContainer, selectedRange.startOffset),
            to: textOffset(selectedRange.endContainer, selectedRange.endOffset, true), length: sourceText.length,
            anchor: dragAnchor ? textOffset(dragAnchor.startContainer, dragAnchor.startOffset) : null };
        if (textTransform) result.display = { revision: textTransform.revision,
            from: displayOffset(selectedRange.startContainer, selectedRange.startOffset),
            to: displayOffset(selectedRange.endContainer, selectedRange.endOffset), length: displayText.length,
            anchor: dragAnchor ? displayOffset(dragAnchor.startContainer, dragAnchor.startOffset) : null };
        if (result.display) {
            result.ownerFrom = textTransform.ownerOffset(result.display.from, false);
            result.ownerTo = textTransform.ownerOffset(result.display.to, true);
        }
        return result;
    }
    function showSelection(range) {
        delete state.selectionHit;
        selectedRange = range;
        var result = selectionResult();
        var selection = window.getSelection(); selection.removeAllRanges();
        if (result) selection.addRange(range); else selectedRange = null;
        paintSelection();
        return result;
    }
    function selectionEdge(x, y, bounds) {
        if (state.mode === 'FIXED') return 0;
        bounds = bounds || { left: 0, top: 0, right: viewportWidth, bottom: viewportHeight };
        var edge = 32;
        if (state.mode === 'VERTICAL_RL') return x < bounds.left + edge ? 1 : x > bounds.right - edge ? -1 : 0;
        if (state.mode === 'VERTICAL_LR') return x > bounds.right - edge ? 1 : x < bounds.left + edge ? -1 : 0;
        return y > bounds.bottom - edge ? 1 : y < bounds.top + edge ? -1 : 0;
    }
    function selectionHit(value) {
        var hit = document.elementFromPoint(value.x, value.y);
        var picture = hit && hit.closest('img,svg');
        if (picture && !value.nearest) {
            var preview = scenePreviewHits.get(picture);
            if (preview) return Object.assign({ token: state.token }, preview);
            var image = picture.localName === 'img' ? picture : picture.querySelector('image');
            var url = image && (image.getAttribute('src') || image.getAttribute('href') || image.getAttributeNS('http://www.w3.org/1999/xlink', 'href'));
            if (url) return { token: state.token, image: new URL(url, document.baseURI).href };
        }
        var point = caret(value.x, value.y) || (value.nearest ? nearestVisibleCaret(value.x, value.y) : null);
        if (point && !value.nearest) point = rangeCaret(point.node, value.x, value.y) || point;
        var pointer = value.edgePoint || value;
        return { token: state.token, offset: point ? textOffset(point.node,
            !value.nearest && Number.isInteger(point.hitOffset) ? point.hitOffset : point.offset, false) : -1,
            edge: value.nearest ? selectionEdge(pointer.x, pointer.y, value.edgeBounds) : 0 };
    }
    // The fixed endpoint comes from the native owner for this document. This is
    // only its first-frame projection; Kotlin accepts the returned source hit.
    function projectSelection(value) {
        if (!value || state.mode === 'FIXED' || state.scrolled ||
            !Number.isInteger(value.anchor) || !Number.isInteger(value.from) || !Number.isInteger(value.to) ||
            value.from < 0 || value.to > sourceText.length || value.anchor < value.from || value.anchor > value.to) return null;
        var hit = selectionHit(Object.assign({}, value, { nearest: true }));
        hit.pointerRevision = value.pointerRevision;
        if (hit.offset >= value.from && hit.offset <= value.to && hit.offset !== value.anchor) {
            var range = highlightRange({ from: Math.min(value.anchor, hit.offset), to: Math.max(value.anchor, hit.offset) });
            if (range) hit.selection = showSelection(range);
        }
        return hit;
    }
    var visibleCaretNodes = null, visibleCaretKey = '';
    function nearestVisibleCaret(x, y) {
        var closest = null, distance = Infinity, range = document.createRange();
        var key = generation + '/' + state.pageIndex + '/' + (state.scrollOffset || 0);
        if (key !== visibleCaretKey) {
            visibleCaretKey = key;
            visibleCaretNodes = sourceNodes.filter(function (node) {
                range.selectNodeContents(node); return Array.from(range.getClientRects()).some(visible);
            });
        }
        (visibleCaretNodes || []).forEach(function (node) {
            if (!node.data.trim() || getComputedStyle(node.parentElement).visibility !== 'visible') return;
            range.selectNodeContents(node);
            Array.from(range.getClientRects()).filter(visible).forEach(function (rect) {
                var px = Math.max(Math.max(1, rect.left + 1), Math.min(x, Math.min(viewportWidth - 1, rect.right - 1)));
                var py = Math.max(Math.max(1, rect.top + 1), Math.min(y, Math.min(viewportHeight - 1, rect.bottom - 1)));
                var d = Math.abs(px - x) + Math.abs(py - y);
                if (d < distance) { var point = rangeCaret(node, px, py); if (point) { closest = point; distance = d; } }
            });
        });
        return closest;
    }
    function sourcePositionProbe(offset) {
        function measure(at) {
            var a = textPoint(at), b = textPoint(Math.min(sourceText.length, at + 1), true);
            if (!a || !b) return null;
            var range = document.createRange(); range.setStart(a.node, a.offset); range.setEnd(b.node, b.offset);
            return { offset: at, range: range, rects: Array.from(range.getClientRects()).filter(function (r) {
                return r.width > 0 && r.height > 0;
            }) };
        }
        var probe = measure(offset);
        if (!probe || probe.rects.length || !/[\s\u3000]/.test(sourceText.charAt(offset))) return probe;
        // Native paragraph indents/separators can map to a collapsed or unpainted DOM range.
        // Use the next glyph in this paragraph without changing the shared speech position.
        var end = sourceText.length, next = offset;
        chapterBoundaries.forEach(function (chapter) { if (chapter.offset > offset) end = Math.min(end, chapter.offset); });
        if (sourceText.charAt(next) === '\r') { next++; if (sourceText.charAt(next) === '\n') next++; }
        else if (sourceText.charAt(next) === '\n') next++;
        while (next < end && /[^\S\r\n\u2028\u2029]/.test(sourceText.charAt(next))) next++;
        if (next === offset || next >= end || /[\r\n\u2028\u2029]/.test(sourceText.charAt(next))) return probe;
        var glyph = measure(next);
        return glyph && glyph.rects.length ? glyph : probe;
    }
    function hasTapTargets() {
        return !!selectedRange || sceneDrafts.size > 0 || noteHitRects.length > 0 || highlightRects.length > 0 ||
            triggerObservers.size > 0 || document.getElementsByTagNameNS('*', 'a').length > 0;
    }
    function interact(value) {
        if (value.token !== state.token) return null;
        if (value.action === 'clear' || value.action === 'clearRange') { clearSelection(); return { token: state.token }; }
        if (state.status !== 'ready') return null;
        try {
            if (value.action === 'containsPosition') {
                var probe = sourcePositionProbe(value.offset);
                if (!probe) return { token: state.token, mapped: false };
                var result = { token: state.token, mapped: !!probe.rects.length, visible: probe.rects.some(visible) };
                if (value.debugProbe) result.probe = { sameNode: probe.range.startContainer === probe.range.endContainer,
                    from: probe.range.startOffset, to: probe.range.endOffset, resolvedOffset: probe.offset,
                    collapsed: probe.range.collapsed, whitespace: /[\s\u3000]/.test(sourceText.charAt(value.offset)), rects: probe.rects.length };
                return result;
            }
            if (value.action === 'pageBounds') return { token: state.token, pages: [{ index: value.index || 0, starts: pageStarts() }] };
            if (value.action === 'sceneDraftPage') return { token: state.token, page: sceneDraftPage(value.id) };
            if (value.action === 'aloud') {
                var selected = selectionResult(), location = sourceLocation();
                if (window.__ngEpubContent && window.__ngEpubContent.setAloud(value.range || null)) {
                    indexContentNodes(); justifyPageLines(); window.__ngEpubContent.prepareUnderlines(); prepareFullLineUnderlines(); paintHighlights();
                    readingAnchor = locationAnchor(location);
                    if (selected) { var range = highlightRange(selected); if (range) showSelection(range); }
                }
                return { token: state.token };
            }
            if (value.action === 'setRanges') {
                var part = (value.ranges || [])[0];
                return part ? interact(Object.assign({}, part, { token: value.token, action: 'setRange', anchor: part.from }))
                    : (clearSelection(), { token: value.token, selection: null });
            }
            if (value.action === 'hit') return selectionHit(value);
            if (value.action === 'projectSelection') return projectSelection(value);
            if (value.action === 'tap') {
                if (selectedRange) { clearSelection(); return { token: state.token, dismissed: true }; }
                var note = noteHitRects.map(function (r) {
                    var dx = value.x - (r.left + r.right) / 2, dy = value.y - (r.top + r.bottom) / 2;
                    return { rect: r, distance: dx * dx + dy * dy, hit: Math.abs(dx) <= r.touch / 2 && Math.abs(dy) <= r.touch / 2 };
                }).filter(function (r) { return r.hit; }).sort(function (a,b) {
                    return a.distance - b.distance || b.rect.order - a.rect.order;
                })[0];
                if (note) return { token: state.token, highlight: note.rect.id, highlightRect: note.rect };
                var mark = highlightRects.slice().reverse().find(function (h) { var r = h.rect; return value.x >= r.left && value.x <= r.right && value.y >= r.top && value.y <= r.bottom; });
                if (mark && !mark.value.character) { var r = mark.rect; return { token: state.token, highlight: mark.value.id,
                    highlightRect: { left: r.left, top: r.top, right: r.right, bottom: r.bottom } }; }
                var hit = document.elementFromPoint(value.x, value.y);
                var draftTarget = hit;
                while (draftTarget && !sceneDraftActions.has(draftTarget)) draftTarget = draftTarget.parentElement;
                if (draftTarget) return Object.assign({ token: state.token }, sceneDraftActions.get(draftTarget));
                if (hit && scenePreviewHits.has(hit)) return { token: state.token, href: null };
                var observer = hit;
                while (observer && !triggerObservers.has(observer)) observer = observer.parentElement;
                if (observer) { observer.dispatchEvent(new MouseEvent('click', { bubbles: true })); return { token: state.token, handled: true }; }
                var link = hit;
                while (link && link.localName !== 'a') link = link.parentElement;
                var href = link && (link.getAttribute('href') || link.getAttributeNS('http://www.w3.org/1999/xlink', 'href'));
                if (!href && mark && mark.value.character) return { token: state.token, character: mark.value.character };
                return { token: state.token, href: href ? new URL(href, document.baseURI).href : null };
            }
            if (value.action === 'gallerySwipe') return { token: state.token,
                handled: changeGallery(galleryAt(value.x, value.y), value.start ? -1 : 1) };
            if (value.action === 'beginDrag') {
                if (!selectedRange) return null;
                dragAnchor = document.createRange();
                dragAnchor.setStart(value.start ? selectedRange.endContainer : selectedRange.startContainer,
                    value.start ? selectedRange.endOffset : selectedRange.startOffset);
                dragAnchor.collapse(true);
                return { token: state.token, selection: selectionResult() };
            }
            if (value.action === 'selection') return { token: state.token, selection: selectionResult() };
            if (value.action === 'boundaryPart') {
                if (!dragAnchor || ![1, -1].includes(value.direction)) throw new Error('选择拖动已结束');
                var anchor = textOffset(dragAnchor.startContainer, dragAnchor.startOffset);
                var start = value.direction > 0 ? anchor : 0, end = value.direction > 0 ? sourceText.length : anchor;
                var display = null;
                if (textTransform) {
                    var a = displayOffset(dragAnchor.startContainer, dragAnchor.startOffset);
                    display = { revision: textTransform.revision, from: value.direction > 0 ? a : 0,
                        to: value.direction > 0 ? displayText.length : a, length: displayText.length, anchor: a };
                    start = textTransform.toSource(display.from, false); end = textTransform.toSource(display.to, true);
                    anchor = value.direction > 0 ? start : end;
                }
                var whole = highlightRange({ from: start, to: end, display: display });
                return { token: state.token, part: { from: start, to: end, anchor: anchor,
                    text: whole ? rangeText(whole) : '', length: sourceText.length, display: display,
                    ownerFrom: display ? textTransform.ownerOffset(display.from, false) : null,
                    ownerTo: display ? textTransform.ownerOffset(display.to, true) : null } };
            }
            if (value.action === 'rangePart' || value.action === 'setRange') {
                var from = value.from, to = value.to;
                if (!Number.isInteger(from) || !Number.isInteger(to) || from < 0 || to < from || to > sourceText.length)
                    throw new Error('选择范围与原文不一致');
                function boundary(offset) {
                    return offset === 0 || offset === sourceText.length ||
                        !(/[\uD800-\uDBFF]/.test(sourceText[offset - 1]) && /[\uDC00-\uDFFF]/.test(sourceText[offset]));
                }
                if (!boundary(from) || !boundary(to)) throw new Error('选择范围切断了完整字符');
                if (!sourceNodes.length) return { token: state.token, selection: null,
                    part: { from: 0, to: 0, text: '', length: 0 } };
                var sourceRange = highlightRange(value);
                if (value.action === 'rangePart') {
                    var part = { from: from, to: to, text: sourceRange ? rangeText(sourceRange) : '', length: sourceText.length };
                    if (sourceRange) {
                        part.from = textOffset(sourceRange.startContainer, sourceRange.startOffset);
                        part.to = textOffset(sourceRange.endContainer, sourceRange.endOffset, true);
                    }
                    if (textTransform && sourceRange) {
                        part.display = { revision: textTransform.revision, from: displayOffset(sourceRange.startContainer, sourceRange.startOffset),
                            to: displayOffset(sourceRange.endContainer, sourceRange.endOffset), length: displayText.length };
                        part.ownerFrom = textTransform.ownerOffset(part.display.from, false);
                        part.ownerTo = textTransform.ownerOffset(part.display.to, true);
                    }
                    return { token: state.token, part: part };
                }
                var anchorOffset = value.anchor;
                if (!Number.isInteger(anchorOffset) || (anchorOffset !== from && anchorOffset !== to))
                    throw new Error('选择锚点与原文不一致');
                var anchorPoint = textPoint(anchorOffset, value.anchorAffinity === 'after');
                if (value.display && textTransform && value.display.revision === textTransform.revision) {
                    var displayAnchor = value.display.anchor;
                    if (displayAnchor !== value.display.from && displayAnchor !== value.display.to) throw new Error('显示锚点与选区不一致');
                    anchorPoint = displayPoint(displayAnchor);
                }
                dragAnchor = document.createRange(); dragAnchor.setStart(anchorPoint.node, anchorPoint.offset); dragAnchor.collapse(true);
                return { token: state.token, selection: showSelection(sourceRange), length: sourceText.length };
            }
            if (value.action === 'key') return { token: state.token,
                editing: !!(document.activeElement && document.activeElement.closest('input,textarea,select,button,audio,video,[contenteditable="true"]')) };
            if (value.action === 'select') clearSelection();
            var point = caret(value.x, value.y);
            if (!point && value.action === 'extend' && dragAnchor) point = nearestVisibleCaret(value.x, value.y);
            if (!point) return { token: state.token, selection: selectionResult(), edge: value.action === 'extend' && selectedRange ? selectionEdge(value.x, value.y) : 0 };
            var range = document.createRange();
            if (value.action === 'select') {
                var offset = Math.min(point.offset, point.node.length - 1), start = offset, end = offset + 1;
                if (start > 0 && /[\uDC00-\uDFFF]/.test(point.node.data[start])) start--;
                end = start + (point.node.data.codePointAt(start) > 65535 ? 2 : 1);
                range.setStart(point.node, start); range.setEnd(point.node, end);
                // A caret API can snap a blank/image hit to neighbouring text: reject that snap.
                if (!Array.from(range.getClientRects()).some(function (r) {
                    return value.x >= r.left - 2 && value.x <= r.right + 2 && value.y >= r.top - 2 && value.y <= r.bottom + 2;
                })) return { token: state.token, selection: null };
                dragAnchor = range.cloneRange(); dragAnchor.collapse(true);
            } else if (value.action === 'extend' && dragAnchor) {
                var moving = document.createRange(); moving.setStart(point.node, point.offset); moving.collapse(true);
                var before = moving.compareBoundaryPoints(Range.START_TO_START, dragAnchor) < 0;
                var first = before ? moving : dragAnchor, last = before ? dragAnchor : moving;
                range.setStart(first.startContainer, first.startOffset); range.setEnd(last.startContainer, last.startOffset);
            } else return { token: state.token, selection: selectionResult() };
            return { token: state.token, selection: showSelection(range), edge: value.action === 'extend' && selectedRange ? selectionEdge(value.x, value.y) : 0 };
        } catch (error) {
            clearSelection(); return { token: state.token, error: String(error.message || error) };
        }
    }
    function visible(rect) {
        return rect.width > 0 && rect.height > 0 && rect.right > 0.5 &&
            rect.left < viewportWidth - 0.5 && rect.bottom > 0.5 && rect.top < viewportHeight - 0.5;
    }
    function captureAnchor(clip) {
        if (state.mode === 'FIXED') return null;
        var isVisible = !clip ? visible : function (r) { return visible(r) && r.right > clip.left && r.left < clip.left + clip.width &&
            r.bottom > clip.top && r.top < clip.top + clip.height; };
        // Status labels, the clock and the candidate image are replaced while the draft stays in place.
        var draftAnchor = null;
        var walker = document.createTreeWalker(body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
            acceptNode: function (node) {
                if (!sceneDraftElements.has(node)) return NodeFilter.FILTER_ACCEPT;
                if (!draftAnchor && isVisible(node.getBoundingClientRect())) draftAnchor = { node: node };
                return NodeFilter.FILTER_REJECT;
            },
        });
        var node, range = document.createRange();
        while ((node = walker.nextNode())) {
            if (node.nodeType === Node.ELEMENT_NODE) {
                if (['img', 'svg', 'video'].includes(node.localName) && isVisible(node.getBoundingClientRect()))
                    return { node: node };
                continue;
            }
            if (!node.textContent.trim() || node.parentElement.closest('script,style,rt,rp,svg') ||
                getComputedStyle(node.parentElement).visibility !== 'visible') continue;
            range.selectNodeContents(node);
            if (!Array.from(range.getClientRects()).some(isVisible)) continue;
            // Find the first visible UTF-16 character without measuring every character.
            var low = 1, high = node.length;
            while (low < high) {
                var middle = Math.floor((low + high) / 2);
                range.setEnd(node, middle);
                if (Array.from(range.getClientRects()).some(isVisible)) high = middle;
                else low = middle + 1;
            }
            var offset = low - 1;
            if (offset > 0 && /[\uDC00-\uDFFF]/.test(node.data[offset])) offset--;
            return { node: node, offset: offset };
        }
        return draftAnchor;
    }
    function pageStarts() {
        if (pageStartsCache) return pageStartsCache;
        var page = state.pageIndex, scroll = state.scrollOffset || 0, starts = [], probe = document.createRange();
        function pageOf(rect) {
            if (state.mode === 'FIXED') return 0;
            var position = axis === 'x' ? (sign > 0 ? rect.left : viewportWidth - rect.right)
                : (sign > 0 ? rect.top : viewportHeight - rect.bottom);
            return Math.max(0, Math.min(state.pageCount - 1, Math.floor(Math.max(0, position) / extent)));
        }
        function remember(page, offset) {
            if (Number.isInteger(offset) && offset >= 0 && offset <= sourceText.length)
                starts[page] = starts[page] == null ? offset : Math.min(starts[page], offset);
        }
        try {
            place(0);
            sourceNodes.forEach(function (node) {
                if (!node.length || !node.data.trim() || getComputedStyle(node.parentElement).visibility !== 'visible') return;
                probe.selectNodeContents(node);
                var pages = new Set(Array.from(probe.getClientRects()).filter(function (r) { return r.width > 0 && r.height > 0; }).map(pageOf));
                pages.forEach(function (target) {
                    var low = 1, high = node.length;
                    while (low < high) {
                        var mid = (low + high) >>> 1; probe.setStart(node, 0); probe.setEnd(node, mid);
                        if (Array.from(probe.getClientRects()).some(function (r) { return r.width > 0 && r.height > 0 && pageOf(r) >= target; })) high = mid;
                        else low = mid + 1;
                    }
                    var at = low - 1;
                    if (at > 0 && /[\uDC00-\uDFFF]/.test(node.data[at])) at--;
                    remember(target, textOffset(node, at, false));
                });
            });
            if (contentCoordinates) Array.from(body.querySelectorAll('img,svg,video')).forEach(function (node) {
                var rect = node.getBoundingClientRect();
                if (rect.width > 0 && rect.height > 0 && getComputedStyle(node).visibility === 'visible')
                    remember(pageOf(rect), window.__ngEpubContent.offset(node, 0, false));
            });
            pageStartsCache = starts.filter(Number.isInteger);
            return pageStartsCache;
        } finally { if (state.scrolled) scrollDocument(scroll); else place(page); }
    }
    function restoreAnchor(anchor, trace, sourceOffset) {
        if (trace) { trace.mapped = !!anchor; trace.connected = !!anchor && body.contains(anchor.node); }
        if (!anchor || !body.contains(anchor.node) || state.mode === 'FIXED') {
            if (trace) trace.result = !anchor ? 'unmapped' : state.mode === 'FIXED' ? 'fixed' : 'detached';
            return false;
        }
        galleries.forEach(function (gallery) {
            var index = gallery.cells.findIndex(function (cell) { return cell === anchor.node || cell.contains(anchor.node); });
            if (index >= 0 && index !== galleryIndexes.get(gallery.element)) changeGallery(gallery, index - galleryIndexes.get(gallery.element));
        });
        var previousPage = state.pageIndex, previousScroll = state.scrollOffset;
        place(0);
        var rect;
        if (anchor.node.nodeType === Node.TEXT_NODE) {
            var range = document.createRange();
            range.setStart(anchor.node, anchor.offset);
            range.setEnd(anchor.node, Math.min(anchor.node.length, anchor.offset + 1));
            rect = Array.from(range.getClientRects()).find(function (r) { return r.width > 0 && r.height > 0; });
        } else rect = anchor.node.getBoundingClientRect();
        if (!rect && Number.isInteger(sourceOffset) && /[\s\u3000]/.test(sourceText.charAt(sourceOffset))) {
            var probe = sourcePositionProbe(sourceOffset);
            if (probe && probe.rects.length) {
                rect = probe.rects[0];
                if (trace) trace.resolvedOffset = probe.offset;
            }
        }
        if (!rect) {
            // A collapsed/hidden source character must not leave the measuring page visible.
            if (state.scrolled) scrollDocument(previousScroll || 0); else place(previousPage);
            if (trace) trace.result = 'no-rect';
            return false;
        }
        var position = axis === 'x' ? (sign > 0 ? rect.left : viewportWidth - rect.right)
            : (sign > 0 ? rect.top : viewportHeight - rect.bottom);
        place(Math.floor(Math.max(0, position) / extent));
        if (trace) {
            trace.result = 'restored'; trace.page = state.pageIndex; trace.coordinate = position;
            trace.rect = { left: rect.left, top: rect.top, width: rect.width, height: rect.height };
        }
        return true;
    }
    function flowPosition(value) {
        if (!state.scrolled) return null;
        var anchor = value.location && locationAnchor(value.location);
        var sourceOffset = anchor ? value.location.textOffset : value.textOffset;
        if (!anchor && value.textOffset != null) anchor = textPoint(value.textOffset);
        if (!anchor && value.fragment) {
            var element = document.getElementById(value.fragment) || document.getElementsByName(value.fragment)[0];
            if (element) anchor = { node: element };
        }
        if (!anchor || !body.contains(anchor.node)) return null;
        var old = state.scrollOffset || 0;
        scrollDocument(0);
        var rect;
        if (anchor.node.nodeType === Node.TEXT_NODE) {
            var range = document.createRange(); range.setStart(anchor.node, anchor.offset);
            range.setEnd(anchor.node, Math.min(anchor.node.length, anchor.offset + 1)); rect = range.getBoundingClientRect();
        } else rect = anchor.node.getBoundingClientRect();
        if (!(rect.width > 0 && rect.height > 0) && Number.isInteger(sourceOffset) && /[\s\u3000]/.test(sourceText.charAt(sourceOffset))) {
            var probe = sourcePositionProbe(sourceOffset);
            if (probe && probe.rects.length) rect = probe.rects[0];
        }
        var position = axis === 'x' ? (sign > 0 ? rect.left : viewportWidth - rect.right) : rect.top;
        scrollDocument(old);
        // The continuous host clips normal content to these same reader insets.
        // Place the source at that readable edge, not behind the clipped margin.
        var inset = options.readerInsets || {};
        var leading = state.cover ? 0 : axis === 'x' ? (sign > 0 ? inset.left : inset.right) : inset.top;
        return Math.max(0, Math.min(state.scrollLength, position - (leading || 0)));
    }
    function style(el, values) {
        Object.keys(values).forEach(function (key) { el.style.setProperty(key, values[key], 'important'); });
    }
    function restore(el, value) { if (value === null) el.removeAttribute('style'); else el.setAttribute('style', value); }
    function adjust(el, values) {
        if (!adjusted.has(el)) adjusted.set(el, el.getAttribute('style'));
        style(el, values);
    }
    function fitFlowSpacing(w, h) {
        var vertical = state.mode === 'VERTICAL_RL' || state.mode === 'VERTICAL_LR', inline = vertical ? h : w;
        var sides = vertical ? ['top', 'bottom'] : ['left', 'right'];
        Array.from(body.querySelectorAll('section,article,nav,div,ol,ul,li,blockquote,p,h1,h2,h3,h4,h5,h6,span')).forEach(function (el) {
            var css = getComputedStyle(el);
            if (!['block', 'list-item'].includes(css.display) || !['static', 'relative'].includes(css.position)) return;
            var size = parseFloat(vertical ? css.height : css.width), font = parseFloat(css.fontSize);
            var pc = getComputedStyle(el.parentElement), parentSize = parseFloat(vertical ? pc.height : pc.width);
            if (pc.boxSizing === 'border-box') parentSize -= sides.reduce(function (sum, side) {
                return sum + (parseFloat(pc.getPropertyValue('padding-' + side)) || 0) +
                    (parseFloat(pc.getPropertyValue('border-' + side + '-width')) || 0);
            }, 0);
            if (parentSize > 0 && size > Math.min(inline, parentSize)) {
                var cap = {}; cap[vertical ? 'max-height' : 'max-width'] = Math.min(inline, parentSize) + 'px';
                adjust(el, cap); css = getComputedStyle(el); size = parseFloat(vertical ? css.height : css.width);
            }
            var padding = sides.reduce(function (sum, side) { return sum + (parseFloat(css.getPropertyValue('padding-' + side)) || 0); }, 0);
            if (css.boxSizing === 'border-box') size -= padding;
            // Only excessive nested spacing on narrow columns is capped; normal/wide layouts are untouched.
            if (!(size > 0 && size < Math.min(font * 12, inline * 0.6))) return;
            sides.forEach(function (side) {
                ['margin-', 'padding-'].forEach(function (prefix) {
                    var key = prefix + side, amount = parseFloat(css.getPropertyValue(key));
                    if (amount > font) { var values = {}; values[key] = font + 'px'; adjust(el, values); }
                });
            });
        });
    }
    function fitMedia(w, h) {
        Array.from(document.querySelectorAll('img,svg,video,audio,iframe,object,math')).forEach(function (el) {
            var parent = el.parentElement;
            // Image-only paragraphs are atomic. Inline symbols in text remain inline.
            if (parent && parent.localName === 'p' && !parent.textContent.trim() && parent.children.length === 1) {
                adjust(parent, { 'break-inside': 'avoid', 'text-indent': '0' });
                adjust(el, { display: 'block', 'margin-left': 'auto', 'margin-right': 'auto' });
            }
            var css = getComputedStyle(el), ew = parseFloat(css.width), eh = parseFloat(css.height);
            // An over-wide block's used auto margin may be negative; it is not extra page space.
            var horizontalMargin = Math.max(0, parseFloat(css.marginLeft) || 0) + Math.max(0, parseFloat(css.marginRight) || 0);
            var verticalMargin = Math.max(0, parseFloat(css.marginTop) || 0) + Math.max(0, parseFloat(css.marginBottom) || 0);
            var parentW = w, nestedVertical = 0;
            for (var ancestor = el.parentElement; ancestor && ancestor !== body; ancestor = ancestor.parentElement) {
                var ac = getComputedStyle(ancestor), aw = parseFloat(ac.width);
                if (ac.display === 'inline') continue;
                if (ac.boxSizing === 'border-box') aw -= (parseFloat(ac.paddingLeft) || 0) + (parseFloat(ac.paddingRight) || 0) +
                    (parseFloat(ac.borderLeftWidth) || 0) + (parseFloat(ac.borderRightWidth) || 0);
                if (aw > 0) parentW = Math.min(parentW, aw);
                nestedVertical += (parseFloat(ac.paddingTop) || 0) + (parseFloat(ac.paddingBottom) || 0) +
                    (parseFloat(ac.borderTopWidth) || 0) + (parseFloat(ac.borderBottomWidth) || 0);
            }
            var availableW = Math.max(1, parentW - horizontalMargin), availableH = Math.max(1, h - nestedVertical - verticalMargin);
            var rendered = el.getBoundingClientRect();
            // CSS zoom/transform can make the painted box larger than its computed width.
            var scale = Math.min(1, availableW / Math.max(ew, rendered.width), availableH / Math.max(eh, rendered.height));
            if (scale < 1 && ew > 0 && eh > 0) {
                adjust(el, { width: (ew * scale) + 'px', height: (eh * scale) + 'px',
                    'min-width': '0', 'min-height': '0' });
            }
            adjust(el, { 'max-width': availableW + 'px', 'max-height': availableH + 'px', 'break-inside': 'avoid' });
        });
    }
    function prepareGalleries(w, h) {
        Array.from(body.querySelectorAll('.duokan-image-gallery')).forEach(function (el) {
            var cells = Array.from(el.children).filter(function (cell) { return cell.classList.contains('duokan-image-gallery-cell'); });
            if (cells.length < 2) return;
            var ns = 'http://www.w3.org/1999/xhtml', controls = document.createElementNS(ns, 'div');
            controls.setAttribute('role', 'img');
            var dots = cells.map(function () {
                var dot = document.createElementNS(ns, 'span');
                dot.setAttribute('data-ng-gallery-dot', ''); dot.setAttribute('aria-hidden', 'true');
                style(dot, { display: 'block', width: '3px', height: '3px', 'flex-shrink': '0',
                    margin: '0', padding: '0', border: '0', 'border-radius': '50%', background: 'currentColor' });
                controls.appendChild(dot); return dot;
            });
            style(controls, { display: 'flex', 'align-items': 'center', 'justify-content': 'center',
                gap: '3px', height: '32px', 'text-indent': '0', 'user-select': 'none' });
            // A monolithic inline block prevents measurement of a cell spanning two columns
            // from returning the union of both pages (and reserving a whole page of blank space).
            var groupWidth = Math.min(w, parseFloat(getComputedStyle(el).width) || w);
            adjust(el, { display: 'inline-block', width: groupWidth + 'px', 'vertical-align': 'top',
                'break-inside': 'avoid', 'max-width': w + 'px' });
            var height = 0;
            cells.forEach(function (cell) {
                adjust(cell, { display: 'flow-root', margin: '0', 'text-align': 'center' });
                // Reserve title space separately; tall covers must fit together with their controls.
                var img = cell.querySelector('img');
                if (img) {
                    var rect = img.getBoundingClientRect(), overhead = Math.max(0, cell.getBoundingClientRect().height - rect.height);
                    var limit = Math.max(1, h - 60 - overhead);
                    if (rect.height > limit) adjust(img, { height: limit + 'px', width: (rect.width * limit / rect.height) + 'px' });
                }
                height = Math.max(height, cell.getBoundingClientRect().height);
            });
            cells.forEach(function (cell) { adjust(cell, { height: height + 'px', 'box-sizing': 'border-box', overflow: 'hidden' }); });
            el.appendChild(controls);
            var g = { element: el, cells: cells, controls: controls, dots: dots };
            galleries.push(g);
            if (!galleryIndexes.has(el)) galleryIndexes.set(el, 0);
            changeGallery(g, 0);
        });
    }
    function isImagePage() {
        if (body === root || body.querySelector('audio,video,.duokan-image-gallery')) return false;
        var walker = document.createTreeWalker(body, NodeFilter.SHOW_TEXT), node;
        while ((node = walker.nextNode())) {
            if (node.data.trim() && !node.parentElement.closest('style,script,svg')) return false;
        }
        return !!body.querySelector('img,svg');
    }
    var activeBleeds = [];
    function bleedBlocks() {
        return Array.from(body.querySelectorAll('*')).map(function (el) {
            var value = getComputedStyle(el).getPropertyValue('--ng-duokan-bleed').trim().toLowerCase();
            var directions = value.match(/left|right|top|bottom/g) || [];
            if (!directions.length || directions.join('') !== value.replace(/\s/g, '')) return null;
            if (el.parentElement !== body && getComputedStyle(el.parentElement).getPropertyValue('--ng-duokan-bleed').trim().toLowerCase() === value) return null;
            var leading = el;
            while (leading.parentElement !== body && !leading.previousElementSibling) leading = leading.parentElement;
            return { element: el, sides: directions, leading: leading === body.firstElementChild };
        }).filter(Boolean);
    }
    function hasPageBackground(computed) {
        return computed.backgroundImage !== 'none' || computed.backgroundColor !== 'rgba(0, 0, 0, 0)' && computed.backgroundColor !== 'transparent';
    }
    var backgroundProperties = ['background-color', 'background-image', 'background-position', 'background-size',
        'background-repeat', 'background-origin', 'background-clip', 'background-attachment', 'background-blend-mode'];
    function pageBackground(computed) {
        var properties = {};
        backgroundProperties.forEach(function (name) { properties[name] = computed.getPropertyValue(name); });
        return { properties: properties, backgroundImage: computed.backgroundImage, backgroundColor: computed.backgroundColor };
    }
    function preserveBackground(computed, cover) {
        if (hasPageBackground(computed)) {
            // A viewport layer keeps decorations stationary when the paginated body translates.
            style(root, computed.properties);
            style(body, { background: 'transparent' });
        } else if (cover && !hasPageBackground(getComputedStyle(root))) style(root, { 'background-color': '#000' });
    }
    function fitImagePage(w, h) {
        style(body, { width: w + 'px', height: h + 'px', margin: '0', padding: '0',
            position: 'absolute', left: '0', top: '0', 'box-sizing': 'border-box' });
        var images = Array.from(body.querySelectorAll('img,svg')).filter(function (el) { return !el.parentElement.closest('svg'); });
        if (images.length === 1) {
            var image = images[0], r = image.getBoundingClientRect();
            var zoom = r.width / parseFloat(getComputedStyle(image).width) || 1;
            var ratio = image.localName === 'svg' && image.viewBox.baseVal.width > 0
                ? image.viewBox.baseVal.width / image.viewBox.baseVal.height : image.naturalWidth / image.naturalHeight || r.width / r.height;
            var iw = Math.min(w, h * ratio), ih = iw / ratio;
            // Use a flex page rather than stretching the image to a phone aspect ratio.
            var parent = image.parentElement;
            while (parent && parent !== body) { adjust(parent, { margin: '0', padding: '0', width: '100%', height: '100%' }); parent = parent.parentElement; }
            adjust(image.parentElement, { display: 'flex', 'align-items': 'center', 'justify-content': 'center' });
            adjust(image, { width: (iw / zoom) + 'px', height: (ih / zoom) + 'px', 'max-width': '100%', 'max-height': '100%' });
        } else {
            style(body, { 'padding-top': Math.round(w * 0.06) + 'px' });
            Array.from(body.children).forEach(function (el) {
                if (parseFloat(getComputedStyle(el).marginTop) < 0) adjust(el, { 'margin-top': '0' });
            });
            fitMedia(w, h);
            var bottom = Math.max.apply(null, images.map(function (el) { return el.getBoundingClientRect().bottom; }));
            var padding = parseFloat(body.style.paddingTop) || 0;
            if (bottom > h) {
                var scale = Math.max(0.01, (h - padding) / (bottom - padding));
                Array.from(body.children).forEach(function (el) {
                    var css = getComputedStyle(el);
                    adjust(el, { 'margin-top': (parseFloat(css.marginTop) * scale) + 'px',
                        'margin-bottom': (parseFloat(css.marginBottom) * scale) + 'px' });
                });
                images.forEach(function (el) {
                    var r = el.getBoundingClientRect();
                    adjust(el, { width: (r.width * scale) + 'px', height: (r.height * scale) + 'px' });
                });
            }
        }
    }
    var observedMedia = new WeakSet();
    function mediaState() {
        return Array.from(document.querySelectorAll('video,audio,input,textarea,select,button,iframe,[data-ng-trigger-control]')).map(function (el) {
            if (!(el instanceof HTMLMediaElement)) {
                var rect = el.getBoundingClientRect();
                return { controls: true, visible: visible(rect), left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom, error: null };
            }
            if (!observedMedia.has(el)) {
                observedMedia.add(el);
                el.addEventListener('error', function () {
                    console.error('EPUB media: ' + (el.currentSrc || el.src) + ' ' +
                        (el.error ? el.error.code + ': ' + el.error.message : 'unknown error'));
                });
            }
            var r = el.getBoundingClientRect();
            return { controls: el.controls, visible: visible(r), left: r.left, top: r.top, right: r.right, bottom: r.bottom,
                error: el.error ? el.error.code + ': ' + el.error.message : null, path: el.currentSrc || el.src,
                readyState: el.readyState, networkState: el.networkState };
        });
    }
    function pauseMedia() { document.querySelectorAll('video,audio').forEach(function (el) { el.pause(); }); }
    function frame(timing, nativeCaptureFence) { return new Promise(function (resolve) {
        var began = performance.now();
        function ready() {
            var elapsed = performance.now() - began;
            timing.total += elapsed; timing.max = Math.max(timing.max, elapsed); timing.count++;
            resolve();
        }
        // A service-owned measurement document has no visible frame. Its caller needs
        // computed DOM geometry after resources settle, not a claim of painted pixels.
        if ((options && options.measurementOnly) || nativeCaptureFence) window.setTimeout(ready, 0);
        else requestAnimationFrame(ready);
    }); }
    function layoutTimings(frameTiming, resourcesMs, layoutMs) {
        return { resourcesMs: Math.round(resourcesMs), layoutMs: Math.round(layoutMs),
            frameWaitMs: Math.round(frameTiming.total), frameMaxMs: Math.round(frameTiming.max), frameWaits: frameTiming.count };
    }
    function resources() {
        if (!document.fonts || !document.fonts.ready) return Promise.reject(new Error('WebView 不支持字体就绪检测'));
        var cleanups = [], cancel;
        var aborted = new Promise(function (_, reject) { cancel = function () {
            cleanups.forEach(function (cleanup) { cleanup(); });
            reject(new Error('EPUB 资源等待已取消'));
        }; });
        resourceWaits.add(cancel);
        var settled = Promise.all([document.fonts.ready].concat(Array.from(document.images || []).map(function (img) {
            img.loading = 'eager';
            return new Promise(function (resolve, reject) {
                function cleanup() { img.removeEventListener('load', done); img.removeEventListener('error', done); }
                cleanups.push(cleanup);
                function done() {
                    cleanup();
                    if (img.naturalWidth <= 0) {
                        resourceWarnings.add('图片加载失败：' + (img.getAttribute('src') || '').slice(0, 160));
                        if (!img.getAttribute('alt')) img.setAttribute('alt', '图片加载失败');
                    }
                    resolve();
                }
                if (img.complete) done(); else { img.addEventListener('load', done); img.addEventListener('error', done); }
            });
        })));
        return Promise.race([settled, aborted]).finally(function () { resourceWaits.delete(cancel); cleanups.forEach(function (cleanup) { cleanup(); }); });
    }
    function prepareScrollLayer() {
        if (!state.scrolled) return;
        var hint = getComputedStyle(body).willChange;
        var properties = hint === 'auto' ? [] : hint.split(',').map(function (value) { return value.trim(); });
        if (!properties.includes('transform')) {
            properties.push('transform');
            body.style.setProperty('will-change', properties.join(', '), body.style.getPropertyPriority('will-change'));
        }
    }
    function place(page) {
        // There is one page offset only, never native scroll plus a CSS transform.
        window.scrollTo(0, 0); root.scrollLeft = 0; root.scrollTop = 0;
        state.pageIndex = Math.max(0, Math.min(state.pageCount - 1, page));
        if (state.scrolled) { scrollDocument(state.pageIndex * extent); return; }
        if (state.mode !== 'FIXED') {
            var offset = -sign * state.pageIndex * extent;
            style(body, { transform: axis === 'x' ? 'translateX(' + offset + 'px)' : 'translateY(' + offset + 'px)' });
        }
    }
    function scrollDocument(offset) {
        var max = Math.max(0, state.scrollLength - extent);
        state.scrollOffset = Math.max(0, Math.min(max, offset));
        state.pageIndex = state.scrollOffset >= max - 1 ? state.pageCount - 1 : Math.floor(state.scrollOffset / extent);
        style(body, { transform: (axis === 'x' ? 'translateX(' : 'translateY(') + (-sign * state.scrollOffset) + 'px)' });
    }
    function scrollBy(delta) {
        if (!state.scrolled) return;
        var target = (state.scrollOffset || 0) + delta;
        scrollDocument(target); paintHighlights();
        if (delta) {
            var outside = target - state.scrollOffset;
            state.scrollOvershoot = outside ? (Math.sign(outside) === Math.sign(state.scrollOvershoot || 0) ? state.scrollOvershoot : 0) + outside : 0;
        }
        return { atEnd: state.scrollOffset >= Math.max(0, state.scrollLength - extent) - 1,
            overshoot: state.scrollOvershoot || 0 };
    }
    function locate(fragment) {
        if (!fragment || state.mode === 'FIXED') return;
        var target = document.getElementById(fragment) || document.getElementsByName(fragment)[0];
        if (!target) throw new Error('目录锚点不存在');
        place(0);
        var rect = target.getBoundingClientRect();
        var position = axis === 'x' ? (sign > 0 ? rect.left : viewportWidth - rect.right)
            : (sign > 0 ? rect.top : viewportHeight - rect.bottom);
        place(Math.floor(Math.max(0, position) / extent));
    }
    function cancelConfiguration() {
        ++generation;
        if (textRequest) { textRequest.abort(); textRequest = null; }
        resourceWaits.forEach(function (cancel) { cancel(); }); resourceWaits.clear();
    }
    function indexContentNodes() {
        sourceNodes = window.__ngEpubContent.nodes();
        sourceOffsets = new WeakMap(); sourceLengths = new WeakMap(); displayOffsets = new WeakMap();
        var contentOffset = 0;
        sourceNodes.forEach(function (node) {
            sourceOffsets.set(node, contentOffset); displayOffsets.set(node, contentOffset);
            sourceLengths.set(node, node.length); contentOffset += node.length;
        });
    }
    var styleUpdatePending = false, styleReflowPending = false, styleSelection = null;
    async function updateStyles(value) {
        contentCache = null;
        cancelConfiguration();
        var mine = generation, location = sourceLocation();
        if (!styleUpdatePending) styleSelection = selectedRange && window.__ngEpubContent.selection(selectedRange);
        state.token = value.token; options.token = value.token;
        try {
            var data = value.documents.find(function (item) { return item.key === window.__ngEpubContent.key(); });
            if (!data) throw new Error('字样式正文已变更');
            var result = window.__ngEpubContent.updateStyles(data);
            styleUpdatePending = styleUpdatePending || result.changed;
            styleReflowPending = styleReflowPending || result.reflow;
            if (!styleUpdatePending) { state.status = 'ready'; return result; }
            result.reflow = styleReflowPending;
            state.status = 'loading';
            indexContentNodes();
            readingAnchor = locationAnchor(location);
            var warnings = await window.__ngEpubContent.loadFonts();
            if (mine !== generation) return { cancelled: true };
            warnings.forEach(function (warning) { resourceWarnings.add(warning); });
            if (result.reflow) await configureLayout(Object.assign({}, options, { token: value.token,
                preservePosition: true, preserveScroll: false, location: location, textOffset: null, fragment: null, last: false }), mine);
            else {
                await window.__ngEpubContent.prepareStyleImages();
                if (mine !== generation) return { cancelled: true };
                justifyPageLines(); readingAnchor = locationAnchor(location);
                window.__ngEpubContent.prepareUnderlines(); prepareFullLineUnderlines(); paintHighlights(); state.status = 'ready';
            }
            if (mine !== generation) return { cancelled: true };
            styleUpdatePending = false; styleReflowPending = false;
            if (styleSelection) { var range = highlightRange(styleSelection); if (range) showSelection(range); }
            styleSelection = null;
            return result;
        } catch (error) {
            if (mine === generation) state = { status: 'error', token: value.token, error: String(error.message || error) };
            return { error: String(error.message || error) };
        }
    }
    var sceneImages = [];
    var sceneDrafts = new Map(), sceneDraftElements = new WeakSet(), sceneDraftActions = new WeakMap(), sceneDraftTimer = null;
    var scenePreviewHits = new WeakMap();
    var sceneAppearance;
    function sceneDraftPage(id) {
        var slot = sceneDrafts.get(id);
        if (!slot || state.mode === 'FIXED' || state.scrolled || !(extent > 0)) return -1;
        var rect = slot.element.getBoundingClientRect();
        if (!(rect.width > 0 && rect.height > 0)) return -1;
        var center = axis === 'x' ? (rect.left + rect.right) / 2 : (rect.top + rect.bottom) / 2;
        var relative = sign > 0 ? center : (axis === 'x' ? viewportWidth : viewportHeight) - center;
        var page = state.pageIndex + Math.floor(relative / extent);
        return page >= 0 && page < state.pageCount ? page : -1;
    }
    function sceneFrame(item, value) {
        var appearance = value.sceneAppearance || {}, gap = appearance.gap == null ? 10 : appearance.gap;
        var limit = Math.max(1, Math.floor(value.height * (appearance.heightFraction || .65) - 2 * gap));
        var hasSize = item.width > 0 && item.height > 0;
        return { display:'block', width:hasSize ? Math.ceil(limit * item.width / item.height) + 'px' : 'auto',
            height:'auto', 'max-width':'100%', 'max-height': limit + 'px',
            'aspect-ratio':hasSize ? item.width + ' / ' + item.height : 'auto',
            margin:gap + 'px auto', 'break-inside':'avoid', 'border-radius':'11px',
            'object-fit':'contain', 'box-sizing':'border-box' };
    }
    function sceneBlock(offset) {
        if (!Number.isInteger(offset)) return null;
        var point = textPoint(offset, false), parent = point && point.node.parentElement;
        var block = parent && parent.closest('p,div,li,blockquote,dd,dt,pre,h1,h2,h3,h4,h5,h6');
        return block && block !== body && body.contains(block) ? block : null;
    }
    function placeSceneImages(images, value) {
        sceneImages.forEach(function (image) { image.remove(); });
        sceneImages = [];
        if (value.fixed || (value.sceneAppearance && value.sceneAppearance.hideSaved === true)) return;
        (images || []).forEach(function (item) {
            if (!/^[a-f0-9]{64}$/.test(item.id)) return;
            var block = sceneBlock(item.offset);
            if (!block) return;
            var image = document.createElementNS('http://www.w3.org/1999/xhtml', 'img');
            image.id = 'ng-scene-' + item.id;
            image.setAttribute('alt', '');
            image.setAttribute('src', location.origin + '/__ng_scene_illustration/' + item.id);
            style(image, sceneFrame(item, value));
            scenePreviewHits.set(image, { sceneImage: item.id });
            block.insertAdjacentElement('afterend', image);
            sceneImages.push(image);
        });
    }
    function sceneElement(name, css, label) {
        var item = document.createElementNS('http://www.w3.org/1999/xhtml', name);
        style(item, css);
        if (label != null) item.textContent = label;
        return item;
    }
    var sceneGlyphs = {
        REDRAW: 'M17.65 6.35A8 8 0 1 0 19.73 14h-2.08a6 6 0 1 1-1.41-6.24L13 11h7V4z',
        DISCARD: 'M9 5 4 10 9 15M4 10h10a4.5 4.5 0 0 1 0 9h-2',
        CONFIRM: 'm9 16.17-4.17-4.17-1.42 1.41L9 19 21 7l-1.41-1.41z'
    };
    function sceneButton(parent, id, action, label, withGlyph) {
        var button = sceneElement('button', { color:'#fff', border:'0', background:'transparent', margin:'0',
            display:'inline-flex', 'align-items':'center', 'justify-content':'center', gap:'4px',
            padding:'0 8px', 'min-width':'0', 'min-height':'44px', 'font':'inherit', 'white-space':'nowrap', cursor:'pointer' });
        button.setAttribute('type', 'button');
        if (withGlyph && sceneGlyphs[action]) {
            var svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
            svg.setAttribute('viewBox', '0 0 24 24');
            svg.setAttribute('aria-hidden', 'true');
            style(svg, { width:'17px', height:'17px', 'flex-shrink':'0' });
            var path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
            path.setAttribute('d', sceneGlyphs[action]);
            path.setAttribute('fill', action === 'DISCARD' ? 'none' : 'currentColor');
            if (action === 'DISCARD') {
                path.setAttribute('stroke', 'currentColor');
                path.setAttribute('stroke-width', '2');
                path.setAttribute('stroke-linecap', 'round');
                path.setAttribute('stroke-linejoin', 'round');
            }
            svg.appendChild(path);
            button.appendChild(svg);
        }
        button.appendChild(sceneElement('span', { overflow:'hidden', 'text-overflow':'ellipsis' }, label));
        sceneDraftActions.set(button, { sceneDraft: id, sceneAction: action });
        parent.appendChild(button);
    }
    function updateSceneClocks() {
        sceneDrafts.forEach(function (slot) {
            if (!slot.clock) return;
            var seconds = Math.floor((Date.now() - slot.started) / 1000);
            slot.clock.textContent = String(Math.floor(seconds / 60)).padStart(2, '0') + ':' + String(seconds % 60).padStart(2, '0');
        });
    }
    function setSceneDrafts(values) {
        (values || []).forEach(function (item) {
            var slot = sceneDrafts.get(item.id);
            if (!slot) return;
            var signature = [item.stage, item.label, item.image, item.restore].join('|');
            if (signature === slot.signature) return;
            slot.signature = signature;
            var el = slot.element;
            while (el.firstChild) el.removeChild(el.firstChild);
            slot.clock = null;
            var pill = { position:'absolute', top:'8px', padding:'4px 8px', 'border-radius':'9px',
                background:'rgba(0,0,0,.67)', color:'#fff', 'font-size':'11px' };
            if (item.stage === 'waiting') {
                var dots = sceneElement('div', { position:'absolute', inset:'38px 9px 9px', opacity:'.52',
                    background:'radial-gradient(circle,' + sceneAppearance.dots + ' 1.8px,transparent 2.7px) 0 0 / 19px 19px',
                    animation:sceneAppearance.animateDots === false ? 'none' : 'ngSceneWave 2.4s ease-in-out infinite alternate' });
                dots.setAttribute('class', 'ng-scene-art-dots');
                el.appendChild(dots);
                var header = sceneElement('div', { position:'absolute', top:'0', left:'14px', right:'14px',
                    height:'38px', display:'flex', 'align-items':'center', 'justify-content':'space-between',
                    gap:'6px', 'font-size':'11px', 'white-space':'nowrap' });
                header.appendChild(sceneElement('span', { 'min-width':'0', overflow:'hidden',
                    'text-overflow':'ellipsis' }, item.label));
                slot.clock = sceneElement('span', { 'flex-shrink':'0', 'font-variant-numeric':'tabular-nums' });
                slot.started = Date.now() - Math.max(0, Number(item.elapsed) || 0);
                header.appendChild(slot.clock);
                el.appendChild(header);
            } else if (item.stage === 'failed') {
                var errorPanel = sceneElement('div', { position:'absolute', inset:'0', display:'flex',
                    'flex-direction':'column', 'align-items':'center', 'justify-content':'center', color:sceneAppearance.text });
                errorPanel.appendChild(sceneElement('div', { color:sceneAppearance.error, margin:'0 4px 8px' }, item.label));
                var retryPanel = sceneElement('div', { display:'flex', 'max-width':'calc(100% - 16px)',
                    background:'rgba(0,0,0,.67)', 'border-radius':'9px', padding:'0 4px' });
                sceneButton(retryPanel, item.id, 'RETRY', item.retry);
                sceneButton(retryPanel, item.id, item.restore ? 'RESTORE' : 'DISCARD', item.secondary);
                errorPanel.appendChild(retryPanel); el.appendChild(errorPanel);
            } else if ((item.stage === 'picture' || item.stage === 'confirmed') && /^[a-f0-9]{64}$/.test(item.image)) {
                var image = sceneElement('img', { display:'block', position:'absolute', inset:'0', width:'100%', height:'100%',
                    margin:'0', 'object-fit':'contain', background:sceneAppearance.background });
                image.setAttribute('alt', '');
                image.setAttribute('src', location.origin + '/__ng_scene_illustration/' + item.image);
                scenePreviewHits.set(image, { sceneDraft: item.id });
                el.appendChild(image);
                if (item.stage === 'picture') {
                    el.appendChild(sceneElement('span', Object.assign({ left:'8px' }, pill), item.label));
                    var actions = sceneElement('div', { display:'flex', position:'absolute', right:'8px', bottom:'8px',
                        'max-width':'calc(100% - 16px)', background:'rgba(0,0,0,.67)', 'border-radius':'11px' });
                    sceneButton(actions, item.id, 'REDRAW', item.redraw, true);
                    sceneButton(actions, item.id, 'DISCARD', item.discard, true);
                    sceneButton(actions, item.id, 'CONFIRM', item.confirm, true);
                    el.appendChild(actions);
                }
            }
        });
        updateSceneClocks();
        var running = Array.from(sceneDrafts.values()).some(function (slot) { return !!slot.clock; });
        if (running && sceneDraftTimer == null) sceneDraftTimer = setInterval(updateSceneClocks, 1000);
        if (!running && sceneDraftTimer != null) { clearInterval(sceneDraftTimer); sceneDraftTimer = null; }
    }
    function placeSceneDrafts(values, value) {
        sceneDrafts.forEach(function (slot) { slot.element.remove(); }); sceneDrafts.clear();
        sceneAppearance = value.sceneAppearance || (value.ngHighlightNight
            ? { background:'#282a2c', text:'#f3f4f5', dots:'#bcc8d0', error:'#ffb4aa' }
            : { background:'#e1ebed', text:'#152934', dots:'#216987', error:'#9f352c' });
        if (!value.fixed) (values || []).forEach(function (item) {
            if (!/^[a-f0-9]{32}$/.test(item.id) || !(item.width > 0 && item.height > 0)) return;
            var block = sceneBlock(item.offset);
            if (!block) return;
            var el = sceneElement('div', Object.assign(sceneFrame(item, value), { position:'relative',
                overflow:'hidden', background:sceneAppearance.background,
                color:sceneAppearance.text, font:'500 13px system-ui,sans-serif', 'user-select':'none' }));
            block.insertAdjacentElement('afterend', el);
            sceneDraftElements.add(el);
            sceneDrafts.set(item.id, { element: el });
        });
        if (sceneDrafts.size && !document.getElementById('ng-epub-scene-paint')) {
            var sheet = sceneElement('style', {}, '@keyframes ngSceneWave{from{opacity:.33;background-position:0 0}to{opacity:.7;background-position:0 5px}}' +
                '@media (prefers-reduced-motion:reduce){.ng-scene-art-dots{animation-name:none!important}}');
            sheet.id = 'ng-epub-scene-paint'; document.head.appendChild(sheet);
        }
        setSceneDrafts(values);
    }
    async function configure(value) {
        delete state.selectionHit;
        // This path is admitted by the native OPF manifest check, never inferred from book CSS.
        // A selector gate also covers documents staged before their per-book options are known.
        var decorationPath = value.ngNativePageDecorationCssPath;
        var nativeDecorations = typeof decorationPath === 'string' &&
            Array.prototype.some.call(document.querySelectorAll('link[rel~=stylesheet]'), function (link) {
                try {
                    var url = new URL(link.getAttribute('href'), document.baseURI);
                    return url.origin === location.origin && decodeURIComponent(url.pathname) === '/' + decorationPath;
                } catch (_) { return false; }
            });
        if (value.ngExportedReadStyle) {
            if (nativeDecorations) root.setAttribute('data-ng-native-page-decorations', '');
            else root.removeAttribute('data-ng-native-page-decorations');
        }
        styleUpdatePending = false; styleReflowPending = false; styleSelection = null;
        cancelConfiguration();
        var mine = generation;
        if (value.contentUrl) {
            state = { status: 'loading', token: value.token };
            try {
                var contentUrl = new URL(value.contentUrl, document.baseURI);
                if (contentUrl.origin !== window.location.origin || contentUrl.username || contentUrl.password) throw new Error('正文位置数据来源无效');
                var contentValue;
                if (contentCache && contentCache.url === contentUrl.href) contentValue = contentCache.value;
                else {
                    var request = typeof AbortController === 'function' ? new AbortController() : null;
                    textRequest = request;
                    var contentResponse = await fetch(contentUrl.href, { credentials: 'omit', redirect: 'error', signal: request ? request.signal : undefined });
                    if (!contentResponse.ok) throw new Error('正文位置数据加载失败');
                    contentValue = await contentResponse.json();
                    if (mine !== generation) return;
                    if (textRequest === request) textRequest = null;
                    contentCache = { url: contentUrl.href, value: contentValue };
                }
                if (mine !== generation) return;
                window.__ngEpubContent.apply(contentValue, value.ngHighlightNight);
                var styleWarnings = await window.__ngEpubContent.loadFonts();
                if (mine !== generation) return;
                styleWarnings.forEach(function (warning) { resourceWarnings.add(warning); });
                contentCoordinates = true;
                indexContentNodes();
                sourceText = contentValue.text; displayText = sourceNodes.map(function (node) { return node.data; }).join('');
                placeSceneImages(contentValue.sceneImages, value);
                placeSceneDrafts(contentValue.sceneDrafts, value);
                return configureLayout(value, mine);
            } catch (error) {
                if (mine === generation) state = { status: 'error', token: value.token, error: String(error.message || error) };
                return;
            }
        }
        return configureLayout(value, mine);
    }
    function applyChapterBounds(value) {
        var start = value.startFragment ? document.getElementById(value.startFragment) : null;
        var end = value.endFragment ? document.getElementById(value.endFragment) : null;
        if (value.startFragment && !start) throw new Error('章节起点不存在：' + value.startFragment);
        if (value.endFragment && !end) throw new Error('章节终点不存在：' + value.endFragment);
        if (!start && !end) return;
        function visit(parent) {
            Array.from(parent.children).forEach(function (element) {
                var before = start && !element.contains(start) &&
                    (element.compareDocumentPosition(start) & Node.DOCUMENT_POSITION_FOLLOWING);
                var after = end && !element.contains(end) &&
                    (end.compareDocumentPosition(element) & Node.DOCUMENT_POSITION_FOLLOWING);
                if (element === end || before || after) adjust(element, { display: 'none' });
                else visit(element);
            });
        }
        visit(body);
    }
    var retainedInitials = [];
    function readerShadow(reader) {
        var shadow = reader.shadow;
        return shadow ? shadow.x + 'px ' + shadow.y + 'px ' + shadow.radius + 'px ' + shadow.color : 'none';
    }
    function applyFeaturePolicy(value) {
        retainedInitials = [];
        var old = document.getElementById('ng-epub-feature-policy'); if (old) old.remove();
        if (value.fixed) return; // Fixed pages retain authored coordinates and dimensions.
        var features = value.features || {}, reader = value.readerStyle || value.readerDefaults || {};
        var family = readerFamily(reader);
        var headingSelector = 'h1,h2,h3,h4,h5,h6,[role="heading"]';
        var initialCandidates = Array.from(body.querySelectorAll('p>span,p>b,p>strong,p>em,p>i,div>span')).filter(function (el) {
            var text = el.textContent.trim(), css = getComputedStyle(el), parent = getComputedStyle(el.parentElement);
            return text && Array.from(text).length <= 4 && el.parentElement.textContent.trim().startsWith(text) &&
                parseFloat(css.fontSize) >= parseFloat(parent.fontSize) * 1.4 &&
                (css.cssFloat !== 'none' || parseFloat(css.getPropertyValue('initial-letter')) > 1);
        });
        var elements = [root, body].concat(Array.from(body.querySelectorAll('*')).filter(function (el) {
            return !el.closest('svg,math,script,style') && !el.localName.startsWith('ng-') &&
                !['img','video','audio','source','br','hr','canvas'].includes(el.localName);
        }));
        elements.forEach(function (el) {
            var properties = {};
            if (features.font === false) properties['font-family'] = family;
            if (features.color === false) properties.color = reader.color || '#222222';
            if (features.size === false) {
                properties['font-size'] = el === root || el === body ? (reader.fontSize || 18) + 'px' : 'inherit';
                if (el.matches(headingSelector)) properties['font-size'] = el.localName === 'h1' ? '1.5em' : '1.3em';
                if (features.initial !== false && initialCandidates.includes(el)) properties['font-size'] = '2em';
            }
            if (features.decoration === false) {
                Object.assign(properties, { border: 'none', 'box-shadow': 'none', 'text-shadow': 'none' });
                // The same choice clears the page canvas below, including fixed pages and covers.
                if (el !== root && el !== body) properties.background = 'transparent';
            }
            if (Object.keys(properties).length) adjust(el, properties);
        });
        if (features.paragraph === false) {
            Array.from(body.querySelectorAll('p')).forEach(function (el) {
                adjust(el, { 'text-indent': reader.indentPx != null ? reader.indentPx + 'px' : (reader.indent || 0) + 'em',
                    'text-align': reader.align || 'justify', 'margin-block-start': '0', 'margin-block-end': reader.paragraphSpacingPx != null
                        ? reader.paragraphSpacingPx + 'px' : (reader.paragraphSpacing || 0) + 'em',
                    'margin-inline-start': '0', 'margin-inline-end': '0',
                    'line-height': reader.lineHeight > 0 ? reader.lineHeight + 'px' : String(1.2 * (1 + (reader.lineSpacing || 0))) });
            });
        }
        if (features.title === false) {
            var title = reader.title || {};
            var titleFamily = title.systemFont ? 'sans-serif' : (title.hasFont ? 'NGTitleFont,' : '') + family;
            var segmentedTitles = window.__ngEpubContent ? new Set(window.__ngEpubContent.titleHeadings()) : new Set();
            Array.from(body.querySelectorAll(headingSelector)).forEach(function (heading) {
                adjust(heading, { 'text-align': title.align || 'start',
                    'margin-block-start': (title.top || 0) + 'px', 'margin-block-end': (title.bottom || 0) + 'px' });
                if (value.ngExportedReadStyle && heading.matches('.ng-read-title[data-ng-read-title="1"]')) {
                    // Native title ranges own segmentation in reader mode. Keep the exported source
                    // text/nodes intact while removing its visual block breaks and authored spacing.
                    adjust(heading, { display: title.hidden ? 'none' : 'block' });
                    Array.from(heading.children).filter(function (element) { return element.matches('.ng-title-segment'); })
                        .forEach(function (element) { adjust(element, { display: 'inline', 'margin-top': '0', 'margin-bottom': '0' }); });
                }
                [heading].concat(Array.from(heading.querySelectorAll('*'))).forEach(function (el) {
                    if (el.localName.startsWith('ng-') || ['img','svg','br'].includes(el.localName) || el.closest('svg')) return;
                    adjust(el, { 'font-family': titleFamily, 'font-size': el === heading ? (title.fontSize || reader.fontSize || 18) + 'px' : 'inherit',
                        color: title.color || reader.color || '#222222', 'font-weight': title.weight || 400, 'font-style': 'normal',
                        'line-height': segmentedTitles.has(heading) ? '0px' : title.lineHeight > 0 ? title.lineHeight + 'px' : 'normal', 'text-indent': '0', background: 'transparent', border: 'none',
                        'text-shadow': 'none', 'box-shadow': 'none', 'letter-spacing': 'normal' });
                });
            });
        }
        initialCandidates.forEach(function (el) {
            if (features.initial === false) {
                adjust(el, { 'font-size': 'inherit', 'font-weight': 'inherit', 'font-family': 'inherit',
                    'line-height': 'inherit', 'font-style': 'inherit', color: 'inherit', float: 'none',
                    'initial-letter': 'normal', display: 'inline', margin: '0', padding: '0',
                    position: 'static', 'vertical-align': 'baseline', 'text-shadow': 'none', border: 'none', background: 'transparent' });
            } else retainedInitials.push(el.parentElement);
        });
        if (features.initial === false) {
            var sheet = document.createElementNS('http://www.w3.org/1999/xhtml', 'style'); sheet.id = 'ng-epub-feature-policy';
            sheet.textContent = 'html body p::first-letter,html body div::first-letter{font-size:inherit!important;font-family:inherit!important;' +
                'font-weight:inherit!important;font-style:inherit!important;color:inherit!important;float:none!important;' +
                'initial-letter:normal!important;line-height:inherit!important;margin:0!important;padding:0!important;background:transparent!important;}';
            (document.head || root).appendChild(sheet);
        }
    }
    async function configureLayout(value, mine, retainedLocation) {
        var frameTiming = { total: 0, max: 0, count: 0 };
        pageStartsCache = null;

        var began = performance.now(), resourcesAt = began;
        var anchor = value.preservePosition && !value.fragment && !value.last ? readingAnchor : null;
        var anchorLocation = retainedLocation || (anchor ? sourceLocation() : null);
        clearSelection();
        if (window.__ngEpubContent && window.__ngEpubContent.clearLineBoxes()) indexContentNodes();
        if (window.__ngEpubContent) window.__ngEpubContent.clearUnderlines();
        if (window.__ngEpubContent) window.__ngEpubContent.clearStyleImages();
        fullLineUnderlines = []; fullLineClip = null; if (fullLineLayer) fullLineLayer.replaceChildren();
        if (window.__ngEpubContent && window.__ngEpubContent.setNotes(value.noteMarkers || [], value.noteMarkerStyle || null)) {
            indexContentNodes();
        }
        if (window.__ngEpubContent) {
            var titleEnabled = !value.fixed && (value.features || {}).title === false;
            var title = (value.readerStyle || value.readerDefaults || {}).title;
            if (window.__ngEpubContent.setTitleSegments(titleEnabled ? value.titleSegments || [] : [], titleEnabled ? title || null : null)) indexContentNodes();
        }
        options = value;
        setSelectionTransparent(value.selectionTransparent);
        state = { status: 'loading', token: value.token };
        try {
            if (window.__ngEpubContent) {
                var noteWarnings = await window.__ngEpubContent.loadNotes();
                if (mine !== generation) return;
                noteWarnings.forEach(function (warning) { resourceWarnings.add(warning); });
            }
            if (document.getElementsByTagName('parsererror').length || document.getElementsByTagNameNS('http://www.mozilla.org/newlayout/xml/parsererror.xml', 'parsererror').length) {
                throw new Error('原书章节格式错误，无法完整显示');
            }
            if (!contentCoordinates) applyTextTransform();
            if (anchorLocation) anchor = locationAnchor(anchorLocation);
            galleries.forEach(function (g) { g.controls.remove(); }); galleries = [];
            restore(root, originalRoot); if (body !== root) restore(body, originalBody);
            // Reader defaults fill gaps in the book CSS. Zero specificity and insertion before
            // author sheets preserve explicitly authored fonts, sizes, colours and line heights.
            var defaultsSheet = document.getElementById('ng-reader-defaults');
            if (defaultsSheet) defaultsSheet.remove();
            if (value.readerDefaults && !value.fixed) {
                var defaults = value.readerDefaults;
                defaultsSheet = document.createElementNS('http://www.w3.org/1999/xhtml', 'style');
                defaultsSheet.id = 'ng-reader-defaults';
                defaultsSheet.textContent = ':where(html){font-size:' + defaults.fontSize + 'px;color:' + defaults.color +
                    ';font-family:' + readerFamily(defaults) +
                    ';font-weight:' + (defaults.weight || 400) + ';font-style:' + (defaults.italic ? 'oblique' : 'normal') +
                    ';text-shadow:' + readerShadow(defaults) +
                    ';line-height:' + (defaults.lineHeight > 0 && defaults.fontSize > 0 ? defaults.lineHeight / defaults.fontSize : 'normal') + '}';
                document.head.insertBefore(defaultsSheet, document.head.firstChild);
            }
            // Root/body have already been restored from the original document. A cover's
            // image-parent adjustment may have saved their intermediate transparent background.
            adjusted.forEach(function (value, el) { if (el !== root && el !== body) restore(el, value); }); adjusted.clear();
            applyChapterBounds(value);
            applyFeaturePolicy(value);
            // Determine the native viewport before doing font/resource waits and pagination.
            // A bleed/cover page otherwise gets fully laid out twice at two different sizes.
            var layoutCover = !value.fixed && isImagePage();
            var layoutComputed = getComputedStyle(body);
            var layoutWriting = layoutComputed.writingMode || layoutComputed.webkitWritingMode;
            var layoutBleeds = !value.fixed && !layoutCover && !/^vertical-/.test(layoutWriting) ? bleedBlocks() : [];
            var fullViewport = layoutCover || layoutBleeds.length > 0;
            if (!value.fixed && typeof value.viewportFull === 'boolean' && value.viewportFull !== fullViewport) {
                state = { status: 'viewport', token: value.token, fullViewport: fullViewport };
                return;
            }
            var reader = value.readerStyle || value.readerDefaults || {}, fontWarnings = [];
            var fontResults = await Promise.all([
                loadReaderFont('reader', !value.fixed && reader.fontUrl, mine),
                loadReaderFont('title', !value.fixed && (value.features || {}).title === false && (reader.title || {}).fontUrl, mine)
            ]);
            if (fontResults[0]) fontWarnings.push('reader');
            if (fontResults[1]) fontWarnings.push('title');
            if (mine !== generation) return;

            if (body !== root) {
                var viewport = originalViewport || document.querySelector('meta[name="viewport"]');
                if (!viewport) {
                    viewport = document.createElementNS('http://www.w3.org/1999/xhtml', 'meta');
                    viewport.setAttribute('name', 'viewport'); document.head.appendChild(viewport);
                }
                viewport.setAttribute('content', 'width=device-width,initial-scale=1');
            }
            await frame(frameTiming);
            if (mine !== generation) return;
            await resources();
            resourcesAt = performance.now();
            if (mine !== generation) return;
            var warnings = Array.from(resourceWarnings);
            if (document.querySelector('script')) warnings.push('书籍脚本未启用，显示静态内容和标准媒体控件');
            if (Array.from(document.querySelectorAll('[src],[href]')).some(function (el) {
                return el.localName !== 'a' && /^https?:\/\//i.test(el.getAttribute('src') || el.getAttribute('href') || '');
            })) warnings.push('本书含远程资源，离线阅读未加载这些资源');
            // Legacy books may request device-only fonts (e.g. Sony res://). Once settled,
            // normal CSS fallback remains usable; do not fetch fonts or reject the whole document.
            if (Array.from(document.fonts).some(function (font) { return font.status === 'error'; })) warnings.push('原书部分字体不可用，已使用 CSS 后备字体');
            if (Array.from(document.querySelectorAll('link[rel="stylesheet"]')).some(function (link) {
                return !link.disabled && (!link.media || matchMedia(link.media).matches) && !link.sheet;
            })) throw new Error('原书样式表加载失败');
            // innerWidth can include oversized image overflow on mobile WebView.
            // The host's measured viewport is authoritative, not the document's scroll bounds.
            var w = value.width || root.clientWidth, h = value.height || root.clientHeight;
            if (!(w > 0 && h > 0)) throw new Error('正文区域尺寸无效');
            viewportWidth = w; viewportHeight = h;
            var computed = getComputedStyle(body), writing = computed.writingMode || computed.webkitWritingMode;
            var authorBackground = pageBackground(computed);
            var mode = value.fixed ? 'FIXED' : writing === 'vertical-rl' ? 'VERTICAL_RL' : writing === 'vertical-lr' ? 'VERTICAL_LR' : 'HORIZONTAL';
            style(root, { width: w + 'px', height: h + 'px', 'min-width': '0', 'min-height': '0',
                margin: '0', padding: '0', border: '0', position: 'fixed', left: '0', top: '0',
                overflow: 'hidden', 'touch-action': 'none', 'overscroll-behavior': 'none', '-webkit-text-size-adjust': 'none' });
            var cover = layoutCover;
            var bleeds = layoutBleeds;
            var bleed = bleeds.length > 0;
            activeBleeds = bleeds;
            chapterBoundaries = (value.sourceChapters || []).map(function (chapter) {
                return { chapter: chapter.chapter, offset: chapter.fragment ? sourceAnchors.get(chapter.fragment) : 0 };
            }).filter(function (chapter) { return Number.isInteger(chapter.chapter) && Number.isInteger(chapter.offset); });
            state = { status: 'loading', token: value.token, mode: mode, cover: cover, bleed: bleed,
                bleedHeader: bleeds.some(function (b) { return b.leading && b.sides.includes('top'); }),
                pageCount: 1, pageIndex: 0, warnings: warnings, fontWarnings: fontWarnings };
            state.scrolled = !value.fixed && !cover && /^scrolled-/.test(value.flow || '');
            var bookBackground = (value.features || {}).decoration !== false;
            // This choice also applies to fixed pages and covers without removing their images.
            // Root/body styles are restored at the next configuration, like the other choices.
            if (!bookBackground) {
                style(root, { background: 'transparent' });
                if (body !== root) style(body, { background: 'transparent' });
            }
            if (value.fixed) {
                if (root.localName === 'svg') {
                    var vb = root.viewBox.baseVal;
                    var sw = vb.width || root.width.baseVal.value, sh = vb.height || root.height.baseVal.value;
                    if (!(sw > 0 && sh > 0)) throw new Error('固定 SVG 缺少有效尺寸');
                    state.fixedWidth = sw; state.fixedHeight = sh;
                    if (!vb.width) root.setAttribute('viewBox', '0 0 ' + sw + ' ' + sh);
                    var ss = Math.min(w / sw, h / sh);
                    style(root, { width: (sw * ss) + 'px', height: (sh * ss) + 'px',
                        left: ((w - sw * ss) / 2) + 'px', top: ((h - sh * ss) / 2) + 'px', overflow: 'hidden' });
                } else {
                    var content = fixedViewport;
                    var wm = content.match(/(?:^|[,;\s])width\s*=\s*([^,;\s]*)/i);
                    var hm = content.match(/(?:^|[,;\s])height\s*=\s*([^,;\s]*)/i);
                    var fw = wm && wm[1].toLowerCase() === 'device-width' ? value.deviceWidth || w
                        : wm && /^[0-9]/.test(wm[1]) ? parseFloat(wm[1]) : 0;
                    var fh = hm && hm[1].toLowerCase() === 'device-height' ? value.deviceHeight || h
                        : hm && /^[0-9]/.test(hm[1]) ? parseFloat(hm[1]) : 0;
                    if (value.fixedWidth > 0 && value.fixedHeight > 0) { fw = value.fixedWidth; fh = value.fixedHeight; }
                    if (!(fw > 0 && fh > 0)) throw new Error('固定版式缺少有效 viewport');
                    var scale = Math.min(w / fw, h / fh);
                    state.fixedWidth = fw; state.fixedHeight = fh;
                    if (!value.virtualFixed) style(body, { width: fw + 'px', height: fh + 'px', margin: '0', position: 'absolute',
                        overflow: 'hidden',
                        left: ((w - fw * scale) / 2) + 'px', top: ((h - fh * scale) / 2) + 'px',
                        'transform-origin': '0 0', transform: 'scale(' + scale + ')' });
                    if (value.fixedSvg) {
                        var svg = body.querySelector('svg');
                        if (svg) adjust(svg, { width: '100%', height: '100%', display: 'block' });
                    }
                }
            } else {
                if (body === root) throw new Error('流式正文必须是 XHTML');
                if (value.readerStyle) {
                    var family = readerFamily(value.readerStyle);
                    style(root, { color: value.readerStyle.color,
                        'font-size': value.readerStyle.fontSize + 'px', 'font-family': family,
                        'font-weight': value.readerStyle.weight || 400, 'font-style': value.readerStyle.italic ? 'oblique' : 'normal',
                        'text-shadow': readerShadow(value.readerStyle) });
                    style(body, { color: value.readerStyle.color,
                        'font-size': value.readerStyle.fontSize + 'px', 'letter-spacing': value.readerStyle.letterSpacing + 'em',
                        'font-family': family, 'font-weight': value.readerStyle.weight || 400,
                        'font-style': value.readerStyle.italic ? 'oblique' : 'normal', 'text-shadow': readerShadow(value.readerStyle),
                        'line-height': value.readerStyle.lineHeight > 0 ? value.readerStyle.lineHeight + 'px'
                            : String(1.2 * (1 + (value.readerStyle.lineSpacing || 0))) });
                    Array.from(body.querySelectorAll('p')).forEach(function (element) {
                        adjust(element, { 'margin-block-end': value.readerStyle.paragraphSpacingPx != null ? value.readerStyle.paragraphSpacingPx + 'px'
                            : (value.readerStyle.paragraphSpacing || 0) + 'em',
                            'font-size': 'inherit', 'font-family': 'inherit', 'font-weight': 'inherit', 'font-style': 'inherit',
                            'text-shadow': 'inherit', 'text-align': value.readerStyle.align || 'justify', color: 'inherit', 'line-height': 'inherit',
                            'text-indent': value.readerStyle.indentPx != null ? value.readerStyle.indentPx + 'px' : (value.readerStyle.indent || 0) + 'em' });
                    });
                }
                // A retained drop cap and its zero-indent paragraph form one authored layout.
                retainedInitials.forEach(function (paragraph) { adjust(paragraph, { 'text-indent': '0' }); });
                axis = mode === 'HORIZONTAL' && !state.scrolled ? 'x' : 'y';
                sign = computed.direction === 'rtl' ? -1 : 1;
                if (state.scrolled) {
                    axis = mode === 'HORIZONTAL' ? 'y' : 'x';
                    sign = mode === 'VERTICAL_RL' ? -1 : 1;
                    state.scrollAxis = axis; state.scrollSign = sign;
                }
                extent = axis === 'x' ? w : h;
                // Typography mode does not override the explicit background-and-decoration choice.
                if (bookBackground) preserveBackground(authorBackground, cover);
                if (cover) {
                    fitImagePage(w, h);
                } else {
                var readerInsets = (bleed || value.continuousInsets) && value.readerInsets || { left: 0, top: 0, right: 0 };
                var topInset = Math.max(0, readerInsets.top || 0);
                var bottomInset = value.continuousInsets ? 0 : Math.max(0, readerInsets.bottom || 0);
                if (bleed) style(body, { 'padding-left': (parseFloat(computed.paddingLeft) + Math.max(0, readerInsets.left || 0)) + 'px',
                    'padding-right': (parseFloat(computed.paddingRight) + Math.max(0, readerInsets.right || 0)) + 'px' });
                else if (value.continuousInsets) style(body, {
                    'padding-left': (parseFloat(computed.paddingLeft) + Math.max(0, readerInsets.left || 0)) + 'px',
                    'padding-right': (parseFloat(computed.paddingRight) + Math.max(0, readerInsets.right || 0)) + 'px' });
                if (value.continuousInsets) style(body, {
                    'padding-bottom': (parseFloat(computed.paddingBottom) + Math.max(0, readerInsets.bottom || 0)) + 'px' });
                var inset = axis === 'x'
                    ? parseFloat(computed.paddingLeft) + parseFloat(computed.paddingRight) + parseFloat(computed.borderLeftWidth) + parseFloat(computed.borderRightWidth)
                    : parseFloat(computed.paddingTop) + parseFloat(computed.paddingBottom) + parseFloat(computed.borderTopWidth) + parseFloat(computed.borderBottomWidth);
                if (!(extent > inset)) throw new Error('原书内边距大于阅读区域');
                // Browser fragmentation, not screenshot slicing: each column is one viewport.
                style(body, { 'box-sizing': 'border-box', width: w + 'px', height: (h - topInset - bottomInset) + 'px', margin: '0',
                    'min-width': '0', 'max-width': 'none', 'min-height': '0', 'max-height': 'none',
                    'column-width': (extent - inset) + 'px', 'column-gap': inset + 'px', 'column-count': 'auto',
                    'column-fill': 'auto', overflow: 'visible', position: 'absolute', left: '0', top: topInset + 'px',
                    'transform-origin': '0 0', transform: 'none' });
                style(body, { 'overflow-wrap': 'anywhere' });
                if (state.scrolled) {
                    style(body, { 'column-width': 'auto', 'column-count': 'auto', 'column-gap': 'normal' });
                    if (axis === 'y') style(body, { height: 'auto' });
                    else style(body, { width: 'max-content', left: sign < 0 ? 'auto' : '0', right: sign < 0 ? '0' : 'auto' });
                }
                fitFlowSpacing(w, h);
                var box = getComputedStyle(body);
                var contentW = w - parseFloat(box.paddingLeft) - parseFloat(box.paddingRight) - parseFloat(box.borderLeftWidth) - parseFloat(box.borderRightWidth);
                var contentH = h - topInset - bottomInset - parseFloat(box.paddingTop) - parseFloat(box.paddingBottom) - parseFloat(box.borderTopWidth) - parseFloat(box.borderBottomWidth);
                fitMedia(contentW, contentH);
                bleeds.forEach(function (b) {
                    var el = b.element, css = getComputedStyle(el);
                    var rect = el.getBoundingClientRect(), column = Math.floor((rect.left + rect.right) / 2 / w);
                    var left = b.sides.includes('left') ? Math.max(0, rect.left - column * w) : 0;
                    var right = b.sides.includes('right') ? Math.max(0, (column + 1) * w - rect.right) : 0;
                    var width = rect.width + left + right;
                    adjust(el, { width: width + 'px', 'max-width': 'none', 'box-sizing': 'border-box',
                        'margin-left': ((parseFloat(css.marginLeft) || 0) - left) + 'px',
                        'margin-right': ((parseFloat(css.marginRight) || 0) - right) + 'px',
                        'margin-top': ((parseFloat(css.marginTop) || 0) - (b.leading && b.sides.includes('top') ? Math.max(0, rect.top) : 0)) + 'px',
                        'break-inside': 'avoid' });
                    Array.from(el.querySelectorAll('img')).forEach(function (img) {
                        if (adjusted.has(img)) restore(img, adjusted.get(img));
                        adjust(img, { 'max-width': width + 'px', 'break-inside': 'avoid' });
                    });
                });
                prepareGalleries(contentW, contentH);
                if (Array.isArray(value.galleryIndexes)) galleries.forEach(function (gallery, index) {
                    var target = value.galleryIndexes[index];
                    if (Number.isInteger(target)) changeGallery(gallery, target - (galleryIndexes.get(gallery.element) || 0));
                });
                await frame(frameTiming);
                if (mine !== generation) return;
                if (window.__ngEpubContent) {
                    var nineWarnings = await window.__ngEpubContent.prepareStyleImages();
                    if (mine !== generation) return;
                    warnings.push.apply(warnings, nineWarnings);
                }
                var length = axis === 'x' ? body.scrollWidth : body.scrollHeight;
                // In legacy HTML the body's scroll size may be the viewport's size, even
                // while columns extend beyond it. Range geometry also covers negative RTL overflow.
                var contents = document.createRange(); contents.selectNodeContents(body);
                var contentRect = contents.getBoundingClientRect();
                length = Math.max(length, extent, axis === 'x'
                    ? (sign < 0 ? w - contentRect.left : contentRect.right)
                    : (sign < 0 ? h - contentRect.top : contentRect.bottom));
                if (state.scrolled) {
                    var flowContents = document.createRange(); flowContents.selectNodeContents(body);
                    var flowRect = flowContents.getBoundingClientRect();
                    length = axis === 'y' ? Math.max(length + topInset, flowRect.bottom)
                        : Math.max(body.getBoundingClientRect().width, (flowRect.width || flowRect.height)
                            ? (sign < 0 ? w - flowRect.left : flowRect.right) : 0);
                    state.scrollLength = length; state.scrollExtent = extent;
                    state.scrollHeight = axis === 'y' ? length : h;
                }
                state.pageCount = Math.max(1, Math.ceil((length - 1) / extent));
                if (state.pageCount > 100000) throw new Error('分页数量超出限制');
                justifyPageLines();
                if (anchorLocation) anchor = locationAnchor(anchorLocation);
                }
            }
            if (value.fixed && window.__ngEpubContent) {
                var fixedNineWarnings = await window.__ngEpubContent.prepareStyleImages();
                if (mine !== generation) return;
                warnings.push.apply(warnings, fixedNineWarnings);
            }
            // A parent canvas owns the page background, while this document keeps its
            // original content viewport and all source/text coordinates. Local element
            // backgrounds remain in the document and are clipped together with content.
            if (value.externalBackground) {
                if (value.fixed && bookBackground && body !== root) preserveBackground(authorBackground, false);
                state.pageBackground = bookBackground ? pageBackground(getComputedStyle(root)) : null;
                style(root, { background: 'transparent' });
                if (body !== root) style(body, { background: 'transparent' });
            }
            if (!value.preserveScroll) place(value.last ? state.pageCount - 1 : (value.page || 0));
            locate(value.fragment);
            if (value.location) restoreAnchor(locationAnchor(value.location), null, value.location.textOffset);
            if (value.textOffset != null) restoreAnchor(textPoint(value.textOffset), null, value.textOffset);
            var restored = restoreAnchor(anchor);
            // The settled body already scrolls by transform. Keep its raster layer
            // reusable instead of repainting the text tiles on every scroll update.
            prepareScrollLayer();
            await frame(frameTiming); await frame(frameTiming);
            if (mine !== generation) return;
            readingAnchor = restored ? anchor : captureAnchor();
            state.timings = layoutTimings(frameTiming, resourcesAt - began, performance.now() - resourcesAt);
            state.hasSelectableText = sourceNodes.some(function (node) {
                if (!node.data.trim() || getComputedStyle(node.parentElement).visibility !== 'visible') return false;
                var range = document.createRange(); range.selectNodeContents(node);
                return Array.from(range.getClientRects()).some(function (r) { return r.width > 0 && r.height > 0; });
            });
              if (window.__ngEpubContent) window.__ngEpubContent.prepareUnderlines();
              prepareFullLineUnderlines();
              state.status = 'ready';
              paintHighlights();
        } catch (error) {
            if (mine === generation) state = { status: 'error', token: value.token, error: String(error.message || error) };
        }
    }
    async function move(value) {
        var trace = value.debugAloudTrace ? { event: 'js-move', token: value.token, reason: value.debugTraceReason,
            beforePage: state.pageIndex, page: value.page || 0,
            offset: value.textOffset != null ? value.textOffset : value.location && value.location.textOffset,
            location: {}, text: {} } : null;
        cancelConfiguration();
        var mine = generation;
        var began = performance.now();
        var frameTiming = { total: 0, max: 0, count: 0 };
        if (!value.preserveSelection) clearSelection();
        if (!value.preserveScroll) pauseMedia();
        state.token = value.token;
        state.status = 'loading';
        delete state.selectionHit;
        try {
            // A source location owns the destination. Keep the current viewport if it cannot be restored.
            if (!value.preserveScroll && (state.mode === 'FIXED' || !value.location && value.textOffset == null))
                place(value.last ? state.pageCount - 1 : (value.page || 0));
            locate(value.fragment);
            delete state.timings;
            if (value.location) restoreAnchor(locationAnchor(value.location), trace && trace.location, value.location.textOffset);
            if (value.textOffset != null) restoreAnchor(textPoint(value.textOffset), trace && trace.text, value.textOffset);
            if (value.preserveSelection) {
                // Transforms are already applied: retire old SVG coordinates and
                // extend the native fixed-end projection before yielding a frame.
                paintHighlights();
                state.selectionHit = projectSelection(value.selectionProjection);
            }
            if (trace) {
                trace.afterPage = state.pageIndex;
                try { window.console.debug('EpubAloudTrace ' + JSON.stringify(trace)); } catch (_) {}
            }
            // Only the private capture owner supplies this flag after retaining its
            // settled geometry. Native visual-state and pixel markers still fence paint.
            await frame(frameTiming, value.nativeCaptureFence); await frame(frameTiming, value.nativeCaptureFence);
            if (mine === generation) {
                readingAnchor = captureAnchor();
                state.timings = layoutTimings(frameTiming, 0, performance.now() - began);
                  state.status = 'ready';
                  paintHighlights();
                if (trace) {
                    try { window.console.debug('EpubAloudTrace ' + JSON.stringify({ event: 'js-ready', token: value.token,
                        page: state.pageIndex, capturedOffset: sourceLocation().textOffset })); } catch (_) {}
                }
            }
        } catch (error) { if (mine === generation) state = { status: 'error', token: value.token, error: String(error) }; }
    }
    function bleedRects() {
        return activeBleeds.map(function (value) { var r = value.element.getBoundingClientRect();
            return { left: r.left, right: r.right, top: r.top, bottom: r.bottom, sides: value.sides }; });
    }
    window.__ngEpub = Object.freeze({ configure: configure, updateStyles: updateStyles, move: move, interact: interact, pauseMedia: pauseMedia,
        setSceneDrafts: setSceneDrafts,
        setLinkHandler: function (handler) { linkHandler = typeof handler === 'function' ? handler : null; },
        cancelConfiguration: cancelConfiguration,
        scrollBy: scrollBy,
        currentToken: function () { return state.token; },
        bleedRects: bleedRects,
        setFullLineClip: setFullLineClip,
        beginScroll: function () { state.scrollOvershoot = 0; },
        setHighlights: setHighlights,
        setSelectionTransparent: setSelectionTransparent,
        mediaOverlay: mediaOverlay,
        revealText: revealText,
        captureLocation: function (clip) { readingAnchor = captureAnchor(clip); return sourceLocation(); },
        flowPosition: flowPosition,
        state: function () {
            var bleeds = bleedRects();
            var inset = options && options.readerInsets || {};
            function visible(r) { return r.right > 0 && r.left < viewportWidth && r.bottom > 0 && r.top < viewportHeight; }
            return Object.assign({}, state, { status: state.status, hasTapTargets: hasTapTargets(),
            hideHeader: !!state.cover || bleeds.some(function (r) { return visible(r) && r.sides.includes('top') && r.top < (inset.top || 0); }),
            hideFooter: !!state.cover || bleeds.some(function (r) { return visible(r) && r.sides.includes('bottom') && r.bottom > viewportHeight - (inset.bottom || 0); }),
            media: mediaState(), location: sourceLocation(), textLength: sourceText.length, chapterBoundaries: chapterBoundaries,
            galleryIndexes: galleries.map(function (gallery) { return galleryIndexes.get(gallery.element) || 0; }),
            bleedRects: bleeds }); } });
})(window);
