const { test } = require('node:test');
const assert = require('node:assert/strict');
const esbuild = require('esbuild');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const code = esbuild.transformSync(fs.readFileSync(path.join(__dirname, 'lsp-references.ts'), 'utf8'),
    { loader: 'ts', format: 'cjs', target: 'node14' }).code;
const context = { module: { exports: {} }, exports: {}, setImmediate };
vm.runInNewContext(code, context);
const find = context.module.exports.findRiderReferences;
const params = { textDocument: { uri: 'file:///Fixture.as' }, position: { line: 0, character: 0 }, context: { includeDeclaration: true } };

test('cancelled reference search does not run the semantic generator', async () => {
    let searched = false;
    const result = await find(params, { isCancellationRequested: true }, {}, {}, {
        *FindReferences() { searched = true; return []; },
    });
    assert.equal(searched, false);
    assert.equal(result.length, 0);
});

test('long reference search yields to cancellation and closes the generator', async () => {
    const token = { isCancellationRequested: false };
    let steps = 0, closed = false;
    setImmediate(() => { token.isCancellationRequested = true; });
    const result = await find(params, token, {}, {}, {
        *FindReferences() {
            try { while (true) { steps++; yield; } }
            finally { closed = true; }
        },
    });
    assert.equal(result.length, 0);
    assert.equal(steps, 1);
    assert.equal(closed, true);
});

test('duplicate locations collapse without collapsing distinct usages', async () => {
    const location = character => ({ uri: params.textDocument.uri, range: { start: { line: 0, character }, end: { line: 0, character: character + 1 } } });
    const locations = [location(10), location(10), location(20)];
    const module = { uri: params.textDocument.uri, getOffset: position => position.character };
    const result = await find(params, {}, { GetModuleByUri: () => module }, {}, { *FindReferences() { return locations; } });
    assert.deepEqual(Array.from(result, value => value.range.start.character), [10, 20]);
});

test('cancellation after semantic search suppresses partial locations', async () => {
    const token = { isCancellationRequested: false };
    const result = await find(params, token, {}, {}, {
        *FindReferences() {
            setImmediate(() => { token.isCancellationRequested = true; });
            return [{ uri: params.textDocument.uri }];
        },
    });
    assert.equal(result.length, 0);
});
