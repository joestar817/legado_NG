// Run with Node. This exercises the bundled reader without a browser or third-party packages.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function reader() {
    const rectangle = { left: 0, top: 0, right: 400, bottom: 800, width: 400, height: 800 };
    function element(name) {
        const attributes = new Map();
        const properties = new Map();
        return {
            localName: name, nodeType: 1, children: [], parentElement: null,
            get childNodes() { return this.children; },
            get parentNode() { return this.parentElement; },
            get firstChild() { return this.children[0] || null; },
            scrollWidth: 400, scrollHeight: 800, clientWidth: 400, clientHeight: 800,
            style: {
                setProperty(key, value) { properties.set(key, value); },
                getPropertyValue(key) { return properties.get(key) || ''; },
                getPropertyPriority() { return ''; },
            },
            getAttribute(key) { return attributes.get(key) || null; },
            setAttribute(key, value) { attributes.set(key, value); },
            removeAttribute(key) { attributes.delete(key); },
            hasAttribute(key) { return attributes.has(key); },
            querySelectorAll() { return []; }, querySelector() { return null; },
            appendChild(child) { this.children.push(child); child.parentElement = this; return child; },
            removeChild(child) { this.children.splice(this.children.indexOf(child), 1); child.parentElement = null; },
            insertBefore(child) { return this.appendChild(child); },
            insertAdjacentElement(position, child) {
                assert.equal(position, 'afterend');
                const parent = this.parentElement;
                parent.children.splice(parent.children.indexOf(this) + 1, 0, child);
                child.parentElement = parent;
            },
            replaceChildren() { this.children = []; },
            getBoundingClientRect() { return rectangle; },
            closest(query) {
                const tags = query.split(',');
                for (let item = this; item; item = item.parentElement) {
                    if (tags.includes(item.localName)) return item;
                }
                return null;
            },
            contains(target) {
                for (let item = target; item; item = item.parentElement) if (item === this) return true;
                return false;
            },
            matches() { return false; },
            remove() {}, addEventListener() {},
        };
    }
    const root = element('html'), body = element('body'), head = element('head');
    root.appendChild(head); root.appendChild(body);
    const fonts = [];
    fonts.ready = Promise.resolve(); fonts.add = () => {}; fonts.delete = () => {};
    const document = {
        documentElement: root, body, head, fonts, images: [], baseURI: 'https://epub.invalid/chapter.xhtml',
        addEventListener() {}, querySelectorAll() { return []; }, querySelector() { return null; },
        getElementById() { return null; }, getElementsByTagName() { return []; },
        getElementsByTagNameNS() { return []; }, getElementsByName() { return []; },
        createElement: element, createElementNS(_namespace, name) { return element(name); },
        createTreeWalker() { return { nextNode() { return null; } }; },
        createRange() { return { selectNodeContents() {}, getBoundingClientRect() { return rectangle; },
            getClientRects() { return []; } }; },
    };
    const css = {
        direction: 'ltr', writingMode: 'horizontal-tb', visibility: 'visible', display: 'block',
        backgroundImage: 'none', backgroundColor: 'transparent', transform: 'none',
        paddingLeft: '0px', paddingRight: '0px', paddingTop: '0px', paddingBottom: '0px',
        borderLeftWidth: '0px', borderRightWidth: '0px', borderTopWidth: '0px', borderBottomWidth: '0px',
        marginTop: '0px', marginBottom: '0px', fontSize: '16px', lineHeight: '20px',
        getPropertyValue() { return ''; },
    };
    const window = {
        document, location: { origin: 'https://epub.invalid' }, URL, Intl, performance,
        Node: { ELEMENT_NODE: 1, TEXT_NODE: 3 },
        NodeFilter: { SHOW_ELEMENT: 1, SHOW_TEXT: 4, FILTER_ACCEPT: 1, FILTER_REJECT: 2 },
        Range: {}, HTMLMediaElement: class {}, MouseEvent: class {},
        getComputedStyle() { return css; }, matchMedia() { return { matches: false }; },
        requestAnimationFrame(callback) { return setTimeout(callback, 0); },
        getSelection() { return { removeAllRanges() {} }; }, scrollTo() {},
        setTimeout, clearTimeout, setInterval: () => 1, clearInterval() {}, console,
    };
    window.window = window;
    const source = process.argv[2] || path.join(__dirname, '../app/src/main/assets/epub/reader.js');
    const code = fs.readFileSync(source, 'utf8');
    vm.runInNewContext(code, window, { filename: 'reader.js' });
    return window;
}

async function checkSceneGestures() {
    const w = reader();
    w.document.body.scrollWidth = 1200;
    const paragraph = w.document.body.appendChild(w.document.createElement('p'));
    const node = { nodeType: 3, data: 'abc', length: 3, parentElement: paragraph };
    const draftId = 'a'.repeat(32), imageId = 'b'.repeat(64);
    const waiting = { id: draftId, offset: 1, width: 1024, height: 1536, stage: 'waiting', label: 'Drawing' };
    w.__ngEpubContent = {
        apply() {}, loadFonts: async () => [], point: (offset) => ({ node, offset }), nodes: () => [node],
        offset: (_, offset) => offset,
        clearLineBoxes: () => false, clearUnderlines() {}, clearStyleImages() {},
        setNotes: () => false, setTitleSegments: () => false, loadNotes: async () => [],
        prepareStyleImages: async () => [], prepareUnderlines() {}, paintUnderlines() {}, noteRects: () => [],
    };
    w.fetch = async () => ({ ok: true, json: async () => ({
        text: node.data, sceneDrafts: [waiting], sceneImages: [{ offset: 2, id: imageId }],
    }) });
    await w.__ngEpub.configure({ token: 'scene', width: 400, height: 800, measurementOnly: true,
        contentUrl: 'https://epub.invalid/content.json' });
    const state = w.__ngEpub.state();
    assert.equal(state.status, 'ready', state.error);
    const [, draft, saved] = w.document.body.children;
    assert.equal(state.pageCount, 3);
    let draftLeft = 60;
    draft.getBoundingClientRect = () => ({ left: draftLeft, right: draftLeft + 200, width: 200, height: 450 });
    const draftPage = (id = draftId, token = 'scene') => w.__ngEpub.interact({ token, action: 'sceneDraftPage', id });
    assert.equal(draftPage().page, 0, 'A draft already on the current page stays there');
    draftLeft += 400;
    assert.equal(draftPage().page, 1, 'Wrapped illustration is on the next rendered page');
    draftLeft += 400;
    assert.equal(draftPage().page, 2, 'A farther illustration stays distinguishable from the next page');
    assert.equal(draftPage(imageId).page, -1, 'Saved illustrations are not draft targets');
    assert.equal(draftPage(draftId, 'stale'), null);
    assert.equal(w.__ngEpub.state().pageIndex, 0, 'The query does not move the reading viewport');
    const [, header] = draft.children;
    assert.deepEqual(header.children.map(child => child.textContent), ['Drawing', '00:00']);
    checkSceneReadingAnchor(w, draft, header.children[1]);
    const interact = (element, action, nearest = false) => {
        w.document.elementFromPoint = () => element;
        return w.__ngEpub.interact({ token: 'scene', x: 160, y: 160, action, nearest });
    };
    assert.equal(interact(draft, 'tap').sceneDraft, undefined);
    w.__ngEpub.setSceneDrafts([{ ...waiting, stage: 'picture', image: imageId, label: 'Pending',
        redraw: 'Redraw', discard: 'Discard', confirm: 'Confirm' }]);
    const [picture, , actions] = draft.children;
    assert.ok(actions.children.every(button => button.firstChild.localName === 'svg'));
    assert.deepEqual(actions.children.map(button => interact(button.firstChild, 'tap').sceneAction),
        ['REDRAW', 'DISCARD', 'CONFIRM']);
    assert.equal(interact(picture, 'tap').sceneDraft, undefined);
    assert.equal(interact(picture, 'hit').sceneDraft, draftId);
    assert.equal(interact(picture, 'hit', true).sceneDraft, undefined);
    assert.equal(interact(saved, 'tap').sceneImage, undefined);
    assert.equal(interact(saved, 'hit').sceneImage, imageId);
    assert.equal(interact(saved, 'hit', true).sceneImage, undefined);
    assert.equal(saved.id, 'ng-scene-' + imageId);
    w.document.getElementById = (id) => id === saved.id ? saved : null;
    await w.__ngEpub.move({ token: 'placed-image', fragment: saved.id });
    assert.equal(w.__ngEpub.state().token, 'placed-image');
    assert.equal(w.__ngEpub.state().status, 'ready', w.__ngEpub.state().error);
    await w.__ngEpub.move({ token: 'scene-view', page: 1 });
    assert.equal(w.__ngEpub.state().pageIndex, 1);
    draftLeft = 460;
    assert.equal(draftPage(draftId, 'scene-view').page, 2, 'A transformed draft still reports its absolute page');
    draftLeft = -340;
    assert.equal(draftPage(draftId, 'scene-view').page, 0, 'A draft behind the viewport cannot look like the next page');
}

function checkSceneReadingAnchor(w, draft, clock) {
    const reader = w.__ngEpub;
    const { createTreeWalker, createRange } = w.document;
    const { offset } = w.__ngEpubContent;
    const leaf = text => ({ nodeType: 3, data: text, textContent: text, length: text.length,
        get parentNode() { return this.parentElement; } });
    const label = clock.appendChild(leaf('00:00'));
    const following = w.document.body.appendChild(w.document.createElement('p'));
    const text = following.appendChild(leaf('正文'));
    const rect = { left: 100, top: 20, width: 100, height: 20, right: 200, bottom: 40 };
    const draftRect = draft.getBoundingClientRect;
    draft.getBoundingClientRect = () => rect;
    let bodyTextVisible = true;
    w.document.createTreeWalker = (_root, _types, filter) => {
        const nodes = [];
        if (!filter || filter.acceptNode(draft) !== w.NodeFilter.FILTER_REJECT) nodes.push(label);
        if (bodyTextVisible) nodes.push(text);
        return { nextNode: () => nodes.shift() || null };
    };
    w.document.createRange = () => ({ selectNodeContents() {}, setEnd() {}, getClientRects: () => [rect] });
    w.__ngEpubContent.offset = node => node === text ? 2 : null;
    assert.equal(reader.captureLocation().textOffset, 2, 'A visible paragraph owns progress instead of the draft clock');
    clock.removeChild(label);
    assert.equal(reader.state().location.textOffset, 2, 'Updating the clock cannot break the state used for taps and page turns');
    bodyTextVisible = false;
    assert.deepEqual(Array.from(reader.captureLocation().nodePath), [1], 'A draft-only page uses the stable outer slot');
    const parent = draft.parentElement;
    const previous = parent.children[0];
    parent.removeChild(draft);
    assert.equal(reader.state().location, null, 'Relayout can remove the old slot before a viewport state read');
    previous.insertAdjacentElement('afterend', draft);
    parent.removeChild(following);
    Object.assign(w.document, { createTreeWalker, createRange });
    w.__ngEpubContent.offset = offset;
    draft.getBoundingClientRect = draftRect;
}

async function main() {
    const early = reader();
    assert.doesNotThrow(() => early.__ngEpub.setHighlights([]));

    const w = reader();
    const pendingNotes = [];
    let paints = 0;
    w.__ngEpubContent = {
        clearLineBoxes: () => false, clearUnderlines() {}, clearStyleImages() {},
        setNotes: () => false, setTitleSegments: () => false,
        loadNotes: () => new Promise((resolve) => pendingNotes.push(resolve)),
        prepareStyleImages: async () => [], prepareUnderlines() {},
        paintUnderlines() { paints++; }, noteRects: () => [],
    };
    const initial = w.__ngEpub.configure({ token: '1', width: 400, height: 800, measurementOnly: true });
    assert.equal(w.__ngEpub.state().status, 'loading');
    assert.doesNotThrow(() => w.__ngEpub.setHighlights([{ from: 0, to: 1 }]));
    assert.equal(paints, 0);
    const latest = w.__ngEpub.configure({ token: '2', width: 400, height: 800, measurementOnly: true });
    w.__ngEpub.setHighlights([]);
    pendingNotes[1]([]);
    await latest;
    const ready = w.__ngEpub.state();
    assert.equal(ready.status, 'ready', ready.error);
    assert.equal(ready.token, '2');
    assert.equal(ready.pageCount, 1);
    assert.equal(ready.pageIndex, 0);
    assert.equal(paints, 1);
    pendingNotes[0]([]);
    await initial;
    assert.equal(w.__ngEpub.state().token, '2');
    assert.equal(w.__ngEpub.state().status, 'ready');

    const rapid = reader();
    const waiters = [];
    let rapidPaints = 0;
    rapid.__ngEpubContent = {
        clearLineBoxes: () => false, clearUnderlines() {}, clearStyleImages() {},
        setNotes: () => false, setTitleSegments: () => false,
        loadNotes: () => new Promise((resolve) => waiters.push(resolve)),
        prepareStyleImages: async () => [], prepareUnderlines() {},
        paintUnderlines() { rapidPaints++; }, noteRects: () => [],
    };
    const requests = Array.from({ length: 20 }, (_, index) => {
        const work = rapid.__ngEpub.configure({ token: String(index), width: 400, height: 800, measurementOnly: true });
        rapid.__ngEpub.setHighlights(index % 2 ? [] : [{ from: 0, to: 1 }]);
        return work;
    });
    waiters[19]([]);
    await requests[19];
    for (let index = 0; index < 19; index++) waiters[index]([]);
    await Promise.all(requests);
    assert.equal(rapid.__ngEpub.state().status, 'ready');
    assert.equal(rapid.__ngEpub.state().token, '19');
    assert.equal(rapid.__ngEpub.state().pageCount, 1);
    assert.equal(rapid.__ngEpub.state().pageIndex, 0);
    assert.equal(rapidPaints, 1);
    await checkSceneGestures();
    console.log('EPUB reader lifecycle checks passed');
}

main().catch((error) => { console.error(error); process.exitCode = 1; });
