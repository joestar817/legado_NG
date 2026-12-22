'use strict';
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');

const source = fs.readFileSync('app/src/main/assets/epub/reader.js', 'utf8');
const paint = source.slice(source.indexOf('    function fullLineWave('), source.indexOf('    function paintHighlights('));
assert.ok(paint.includes('function paintFullLineUnderlines('));

function render(options, line = {}, clip = null, otherLines = []) {
    const shapes = [];
    vm.runInNewContext(paint + '\npaintFullLineUnderlines();', {
        options: { fullLineUnderline: { color: '#123456', width: 2, offset: 3, ...options } },
        fullLineUnderlines: [{ a: 4, b: 24, top: 8, bottom: 18, page: 0, extent: 30, blocked: [], ...line }, ...otherLines],
        fullLineClip: clip, window: { devicePixelRatio: 3 },
        fullLineLayer: { replaceChildren() {}, appendChild(shape) { shapes.push(shape); } },
        document: { createElementNS: (_, tag) => ({ tag, setAttribute(k, v) { this[k] = v; } }) },
        bodyTranslation: () => ({ x: 2, y: 1, scale: 1 }),
        visible: () => true,
        style: Object.assign,
    });
    return shapes;
}

const [solid] = render({});
assert.equal(solid.tag, 'line');
assert.deepEqual([solid.x1, solid.x2, solid.y1, solid.y2], [6, 26, 22, 22]);
assert.equal(render({ dash: [4, 3] })[0]['stroke-dasharray'], '4 3');

const [a, b] = render({ wavy: true, extend: true }, { blocked: [[12, 18]] });
assert.equal(a.tag, 'path');
assert.equal(a.fill, 'none');
assert.equal(a.stroke, '#123456');
assert.equal(a['stroke-width'], 2);
assert.equal(a.d, 'M2 22 Q5 19 8 22 Q11 25 14 22');
assert.equal(b.d, 'M20 22 Q23 19 26 22 Q29 25 32 22');

const [vertical] = render({ wavy: true }, { vertical: true, b: 13 });
assert.equal(vertical.d, 'M7 5 Q4 8 7 11 Q10 12.5 7 14');

// Text is at y=9..19 after translation. Only the scrolling host supplies a clip.
const edge = { top: 0, bottom: 21 };
const [last] = render({ dash: [4, 3] }, {}, edge);
assert.deepEqual([last.x1, last.x2, last.y1, last.y2, last['stroke-width'], last['stroke-dasharray']],
    [6, 26, 20, 20, 2, '4 3']);
assert.equal(render({}, {}, { top: 0, bottom: 23.5 })[0].y1, 21.5);
assert.equal(render({}, {}, { top: 0, bottom: 24 })[0].y1, solid.y1);
assert.equal(render({}, {}, { top: 10, bottom: 21 })[0].y1, solid.y1);
assert.equal(render({}, {}, { top: 0, bottom: 18 })[0].y1, solid.y1);
assert.equal(render({ offset: -1, width: 8 }, {}, edge)[0].y1, 18);
assert.equal(render({}, {}, { top: 0, bottom: 19 })[0]['stroke-width'], 1 / 3);
assert.equal(render({ wavy: true }, { vertical: true, b: 13 }, edge)[0].d, vertical.d);
const [waveA, waveB] = render({ wavy: true, extend: true }, { blocked: [[12, 18]] }, { top: 1, bottom: 22 });
assert.equal(waveA.d, 'M2 20.5 Q5 19.5 8 20.5 Q11 21.5 14 20.5');
assert.equal(waveB.d, 'M20 20.5 Q23 19.5 26 20.5 Q29 21.5 32 20.5');
const two = render({ offset: 7 }, {}, { top: 0, bottom: 25 }, [
    { a: 4, b: 24, top: 18, bottom: 22, page: 0, extent: 30, blocked: [] }
]);
assert.deepEqual(two.map(s => s.y1), [26, 24]);
console.log('Full-line underline: solid, dashed, waves with rule gaps and vertical text passed.');
