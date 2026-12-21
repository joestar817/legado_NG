'use strict';
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');

const source = fs.readFileSync('app/src/main/assets/epub/reader.js', 'utf8');
const paint = source.slice(source.indexOf('    function fullLineWave('), source.indexOf('    function paintHighlights('));
assert.ok(paint.includes('function paintFullLineUnderlines('));

function render(options, line = {}) {
    const shapes = [];
    vm.runInNewContext(paint + '\npaintFullLineUnderlines();', {
        options: { fullLineUnderline: { color: '#123456', width: 2, offset: 3, ...options } },
        fullLineUnderlines: [{ a: 4, b: 24, top: 8, bottom: 18, page: 0, extent: 30, blocked: [], ...line }],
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
console.log('Full-line underline: solid, dashed, waves with rule gaps and vertical text passed.');
