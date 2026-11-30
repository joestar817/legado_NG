// Run from repository root with Node. Real runtime functions, synthetic mappings/resources.
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const content = fs.readFileSync('app/src/main/assets/epub/content.js', 'utf8');
const reader = fs.readFileSync('app/src/main/assets/epub/reader.js', 'utf8');
function section(source, from, to) {
    const start = source.indexOf(from), end = source.indexOf(to, start);
    assert.ok(start >= 0 && end > start);
    return source.slice(start, end);
}
// Reference: b5049906a point(), preserving enumeration order and affinity at shared boundaries.
function reference(entries, media, position, after) {
    let closest = null, distance = Infinity;
    entries.forEach(entry => entry.runs.forEach(r => {
        const delta = after ? (position <= r[2] ? r[2] - position + 1 : position > r[3] ? position - r[3] : 0)
            : (position < r[2] ? r[2] - position : position >= r[3] ? position - r[3] + 1 : 0);
        if (delta < distance) {
            distance = delta;
            closest = { node: entry.node, offset: r[4] ? r[0] + Math.max(0, Math.min(r[1] - r[0], position - r[2])) : r[after ? 1 : 0] };
        }
    }));
    media.forEach(item => {
        const delta = position < item.start ? item.start - position : position >= item.end ? position - item.end + 1 : 0;
        if (delta < distance) { distance = delta; closest = { node: item.node, offset: 0 }; }
    });
    return closest;
}
const pointSource = section(content, '    var pointEntries', '    function selection(range)');
const context = vm.createContext({ entries: [], media: [], visits: 0 });
vm.runInContext(pointSource.replace('var item = node.item, r = item.run;', 'visits++; var item = node.item, r = item.run;'), context);
let seed = 37, checks = 0;
function random(n) { seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0; return seed % n; }
for (let fixture = 0; fixture < 150; fixture++) {
    context.entries = Array.from({ length: random(60) }, (_, id) => ({ node: id, runs: Array.from({ length: random(4) }, () => {
        const from = random(100), size = random(20);
        return [random(3), 5 + random(20), from, from + size, random(2)];
    }) }));
    context.media = Array.from({ length: random(8) }, (_, id) => ({ node: id + 100, start: random(100), end: 100 + random(30) }));
    for (let p = -1; p <= 140; p++) for (const after of [false, true]) {
        assert.equal(JSON.stringify(context.point(p, after)), JSON.stringify(reference(context.entries, context.media, p, after)));
        checks++;
    }
}
context.entries = Array.from({ length: 10000 }, (_, i) => ({ node: i, runs: [[0, 10, i * 10, i * 10 + 10, true]] }));
context.media = [];
context.point(99995, false); context.visits = 0;
assert.equal(context.point(99995, false).node, 9999);
assert.ok(context.visits < 50, `Long-chapter tail query visited ${context.visits} runs`);
console.log(`point: ${checks} reference comparisons passed; 10000-run tail query visits ${context.visits}`);

async function resourceCancellation() {
    const listeners = new Map();
    const img = { complete: false, naturalWidth: 1, getAttribute() { return ''; },
        addEventListener(k, v) { listeners.set(k, v); }, removeEventListener(k) { listeners.delete(k); } };
    const c = vm.createContext({ Promise, resourceWaits: new Set(), resourceWarnings: new Set(),
        document: { images: [img], fonts: { ready: Promise.resolve() } } });
    vm.runInContext(section(reader, '    function resources()', '    function place(page)'), c);
    const waiting = c.resources();
    assert.equal(listeners.size, 2);
    for (const cancel of c.resourceWaits) cancel();
    await assert.rejects(waiting, /取消/);
    assert.equal(listeners.size, 0); assert.equal(c.resourceWaits.size, 0);
    img.complete = true;
    await c.resources();
    assert.equal(c.resourceWaits.size, 0);
    console.log('resources: cancelled wait detaches listeners; subsequent configuration completes');
}
async function contentReuse() {
    let requests = 0, applied = 0, layouts = 0, pendingSignal;
    const c = vm.createContext({ URL, AbortController, Promise,
        generation: 0, textRequest: null, contentCache: null, resourceWaits: new Set(), state: {},
        resourceWarnings: new Set(), sourceNodes: [],
        document: { baseURI: 'https://epub.invalid/chapter' },
        window: { location: { origin: 'https://epub.invalid' }, __ngEpubContent: {
            apply() { applied++; }, loadFonts: () => Promise.resolve([])
        } }, indexContentNodes() {}, placeSceneImages() {}, placeSceneDrafts() {}, configureLayout() { layouts++; },
        fetch: async (_, options) => { requests++; return { ok: true, json: async () => ({ text: 'abc' }) }; }
    });
    vm.runInContext(section(reader, '    function cancelConfiguration()', '    function indexContentNodes()') +
        section(reader, '    async function configure(value)', '    function applyChapterBounds(value)'), c);
    const input = { token: '1', contentUrl: 'https://epub.invalid/content?revision=1' };
    await c.configure(input); await c.configure({ ...input, token: '2' });
    assert.equal(requests, 1); assert.equal(layouts, 2);
    await c.configure({ ...input, contentUrl: 'https://epub.invalid/content?revision=2' });
    assert.equal(requests, 2);
    c.fetch = (_, options) => new Promise((resolve, reject) => {
        pendingSignal = options.signal;
        pendingSignal.addEventListener('abort', () => reject(new Error('aborted')));
    });
    const old = c.configure({ ...input, contentUrl: 'https://epub.invalid/content?revision=3' });
    const count = applied;
    c.cancelConfiguration();
    await old;
    assert.equal(pendingSignal.aborted, true); assert.equal(applied, count);
    console.log('configure: same revision fetches once; new revision reloads; cancelled fetch cannot apply');
}
function sceneImagesFollowMappedTextBlocks() {
    const inserted = [];
    const block = {
        insertAdjacentElement(position, image) {
            assert.equal(position, 'afterend');
            inserted.push(image);
        }
    };
    const c = vm.createContext({
        textPoint(offset) {
            return offset === 10 ? { node: { parentElement: { closest: () => block } } } : null;
        },
        body: { contains: node => node === block },
        document: { createElementNS(namespace, tag) {
            assert.equal(tag, 'img');
            return { props: {},
                setAttribute(key, value) { this.props[key] = value; },
                remove() { inserted.splice(inserted.indexOf(this), 1); }
            };
        } },
        location: { origin: 'https://epub.invalid' }, style(node, rules) { node.rules = rules; },
    });
    vm.runInContext(section(reader, '    var sceneImages = []', '    async function configure(value)'), c);
    const id = 'a'.repeat(64);
    c.placeSceneImages([{ offset: 10, id, width: 900, height: 600 }, { offset: 11, id }, { offset: 10, id: '../book' }],
        { height: 500, sceneAppearance: { gap: 13, heightFraction: .65 } });
    assert.equal(inserted.length, 1);
    assert.equal(inserted[0].id, 'ng-scene-' + id);
    assert.equal(inserted[0].props.src, 'https://epub.invalid/__ng_scene_illustration/' + id);
    assert.equal(inserted[0].props.alt, '');
    assert.equal(inserted[0].rules['max-height'], '299px');
    assert.equal(inserted[0].rules['max-width'], '100%');
    assert.equal(inserted[0].rules['aspect-ratio'], '900 / 600');
    const saved = [{ offset: 10, id, width: 900, height: 600 }];
    c.placeSceneImages(saved, { height: 500, sceneAppearance: { heightFraction: .35, hideSaved: true } });
    assert.equal(inserted.length, 0);
    c.placeSceneImages(saved, { height: 500, sceneAppearance: { heightFraction: .35 } });
    assert.equal(inserted.length, 1);
    assert.equal(inserted[0].id, 'ng-scene-' + id);
    assert.equal(inserted[0].rules['max-height'], '155px');
    c.placeSceneImages([{ offset: 10, id }], { height: 500 });
    assert.equal(inserted.length, 1);
    c.placeSceneImages([{ offset: 10, id }], { height: 500, fixed: true });
    assert.equal(inserted.length, 0);
    console.log('scene illustrations: mapped paragraph, authenticated resource, relayout and fixed layout contracts');
}
function sceneDraftsKeepTheirFrameUntilConfirmation() {
    const inserted = [];
    const element = (tag) => ({ tag, children: [], props: {},
        get firstChild() { return this.children[0]; },
        setAttribute(key, value) { this.props[key] = value; },
        appendChild(child) { this.children.push(child); },
        removeChild(child) { this.children.splice(this.children.indexOf(child), 1); },
        remove() { inserted.splice(inserted.indexOf(this), 1); },
    });
    const block = { insertAdjacentElement(position, node) { assert.equal(position, 'afterend'); inserted.push(node); } };
    let timers = 0;
    const c = vm.createContext({
        textPoint: offset => offset === 10 ? { node: { parentElement: { closest: () => block } } } : null,
        body: { contains: node => node === block }, location: { origin: 'https://epub.invalid' },
        document: { createElementNS: (_, tag) => element(tag), getElementById: () => null, head: element('head') },
        style(node, rules) { node.rules = rules; },
        setInterval() { timers++; return 1; }, clearInterval() { timers--; },
    });
    vm.runInContext(section(reader, '    var sceneImages = []', '    async function configure(value)'), c);
    const id = '1'.repeat(32), image = '2'.repeat(64);
    const item = { id, offset: 10, width: 500, height: 750, stage: 'waiting', label: 'prepare', elapsed: 1000 };
    c.placeSceneDrafts([item, { ...item, id: 'bad' }], { height: 500, sceneAppearance: {
        gap: 12, heightFraction: .35, hideSaved: true,
        background: '#35393b', text: '#ffffff', dots: '#acbdcc', error: '#ffb4aa', animateDots: false,
    } });
    assert.equal(timers, 1);
    const frame = inserted[0], dimensions = frame.rules;
    assert.equal(frame.rules.background, '#35393b');
    assert.equal(frame.rules.margin, '12px auto');
    assert.equal(frame.rules['max-height'], '151px');
    assert.equal(frame.children[0].rules.animation, 'none');
    c.setSceneDrafts([{ ...item, label: 'rendering' }]);
    assert.equal(frame.children[1].children[0].textContent, 'rendering');
    assert.equal(inserted[0], frame);
    c.setSceneDrafts([{ ...item, stage: 'failed', restore: true }]);
    assert.equal(timers, 0);
    const [retry, restore] = frame.children[0].children[1].children;
    assert.equal(c.sceneDraftActions.get(retry).sceneAction, 'RETRY');
    assert.equal(c.sceneDraftActions.get(restore).sceneAction, 'RESTORE');
    c.setSceneDrafts([{ ...item, stage: 'picture', image }]);
    assert.equal(frame.children[0].props.src, 'https://epub.invalid/__ng_scene_illustration/' + image);
    assert.deepEqual(frame.children[2].children.map(node => c.sceneDraftActions.get(node).sceneAction), ['REDRAW','DISCARD','CONFIRM']);
    c.setSceneDrafts([{ ...item, stage: 'confirmed', image }]);
    assert.equal(inserted.length, 1);
    assert.equal(inserted[0], frame);
    assert.equal(frame.rules, dimensions);
    assert.equal(frame.children.length, 1);
    c.placeSceneDrafts([item], { height: 500, fixed: true });
    assert.equal(inserted.length, 0);
    console.log('scene drafts: mapped slot, elapsed timer, retry, equal actions and in-place confirmation');
}
async function captureFence() {
    let raf = 0, timers = 0;
    const c = vm.createContext({ Promise, performance, options: {},
        requestAnimationFrame(callback) { raf++; queueMicrotask(callback); },
        window: { setTimeout(callback) { timers++; queueMicrotask(callback); } } });
    vm.runInContext(section(reader, '    function frame(timing', '    function layoutTimings('), c);
    const timing = () => ({ total: 0, max: 0, count: 0 });
    await c.frame(timing());
    assert.equal(raf, 1); assert.equal(timers, 0);
    await c.frame(timing(), true);
    assert.equal(raf, 1); assert.equal(timers, 1);
    await c.frame(timing());
    assert.equal(raf, 2, 'A subsequent foreground frame must still wait for rAF');
    const move = section(reader, '    async function move(value)', '    window.__ngEpub =');
    const flags = [];
    const m = vm.createContext({ Promise, performance, generation: 0, state: { pageIndex: 0, mode: 'REFLOWABLE' },
        readingAnchor: null, cancelConfiguration() { m.generation++; }, clearSelection() {}, pauseMedia() {},
        place(page) { m.state.pageIndex = page; }, locate() {}, captureAnchor() { return {}; },
        paintHighlights() {}, layoutTimings() { return {}; }, frame: async (_, flag) => { flags.push(flag); } });
    vm.runInContext(move, m);
    await m.move({ token: 'capture', page: 3, nativeCaptureFence: true });
    assert.equal(m.state.status, 'ready'); assert.equal(m.state.pageIndex, 3);
    assert.deepEqual(flags, [true, true]); flags.length = 0;
    await m.move({ token: 'visible', page: 4 });
    assert.equal(m.state.status, 'ready'); assert.equal(m.state.pageIndex, 4);
    assert.deepEqual(flags, [undefined, undefined]);
    console.log('capture fence: private seeks can defer paint to native; foreground/configure retain rAF');
}
async function captureReadyNotification() {
    const surface = fs.readFileSync('app/src/main/java/io/legado/app/ui/book/read/epub/EpubLayoutSurface.kt', 'utf8');
    const script = surface.match(/\(function\(\)\{var notify=function\(\)\{window\.__ngEpubCaptureReady[\s\S]*?\}\)\(\)/)[0]
        .replace(/\$token/g, 'owned-revision').replace(/\$api/g, 'api').replace(/\$value/g, '{}');
    for (const failed of [false, true]) {
        const events = [];
        let settle;
        const waiting = new Promise((resolve, reject) => { settle = () => failed ? reject(new Error('layout failed')) : resolve(); });
        const c = vm.createContext({ Promise, api: { move() { events.push('move'); return waiting; } },
            window: { __ngEpubCaptureReady: { postMessage(token) { events.push(token); } } } });
        vm.runInContext(script, c);
        await Promise.resolve();
        assert.deepEqual(events, ['move'], 'Native must not query an unsettled parent canvas');
        settle();
        for (let i=0;i<5;i++) await Promise.resolve();
        assert.deepEqual(events, ['move', 'owned-revision'], 'Both completion and failure notify the native state validator once');
    }
    console.log('capture readiness: settled outer move notifies its owned revision once; native still validates state/errors');
}
(async () => { await resourceCancellation(); await contentReuse(); sceneImagesFollowMappedTextBlocks(); sceneDraftsKeepTheirFrameUntilConfirmation(); await captureFence(); await captureReadyNotification(); })().catch(error => { console.error(error); process.exitCode = 1; });
