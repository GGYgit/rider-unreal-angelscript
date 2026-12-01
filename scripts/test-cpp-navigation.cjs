const { test } = require('node:test');
const assert = require('node:assert/strict');
const esbuild = require('esbuild');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const code = esbuild.transformSync(fs.readFileSync(path.join(__dirname, 'lsp-cpp-navigation.ts'), 'utf8'),
    { loader: 'ts', format: 'cjs', target: 'node14' }).code;
const context = { module: { exports: {} }, exports: {} };
vm.runInNewContext(code, context);
const resolve = context.module.exports.getRiderCppSymbol;
const kinds = Object.fromEntries(['Typename', 'Namespace', 'TemplateBaseType', 'Parameter', 'LocalVariable',
    'MemberVariable', 'MemberAccessor', 'GlobalVariable', 'GlobalAccessor', 'MemberFunction', 'GlobalFunction',
    'AccessSpecifier', 'UnknownError', 'NoSymbol'].map((name, index) => [name, index]));

function fixture(type, name, owner = '', types = {}, namespaces = {}) {
    const symbol = { type: kinds[type], symbol_name: name, container_type: owner, start: 4, end: 30 };
    const module = { resolved: true, uri: 'file:///Script/Test.as', getOffset: p => p.character, getSymbolAtOrBefore: () => symbol };
    const db = { GetTypeByName: name => types[name], LookupNamespace: (_, name) => namespaces[name] };
    return { symbol, module, query: (character = 8) => resolve(module, { line: 0, character }, db, kinds) };
}
function container(name, symbols, extra = {}) { return { name, findSymbols: name => symbols[name] || [], ...extra }; }
function namespace(name, symbols = {}, declarations = [{ declaredModule: null }]) {
    return container(name, symbols, { declarations, getQualifiedNamespace: () => name });
}

for (const [name, properties, expected] of [
    ['AExampleCharacter', {}, 'class'], ['FExampleCameraControlRequest', { isStruct: true }, 'struct'],
    ['EExampleCameraControlPriority', { isEnum: true }, 'enum']]) {
    test(`direct ${expected} definition preserves the complete native type`, () => {
        const result = fixture('Typename', name, '', { [name]: { name, ...properties } }).query();
        assert.equal(result.kind, expected);
        assert.equal(result.nativeName, name);
        assert.equal(result.owner, '');
    });
}
test('inherited field retains declaring owner, not receiver type', () => {
    const base = container('AExampleCharacter', {});
    const child = container('APlayerCharacter', { HealthComponent: [{ name: 'HealthComponent', containingType: base }] });
    const result = fixture('MemberVariable', 'HealthComponent', child.name, { [child.name]: child }).query();
    assert.equal(result.owner, base.name);
    assert.equal(result.kind, 'variable');
});
test('enum values retain their enum owner', () => {
    const owner = container('EExampleCameraControlPriority', { Mid: [{ name: 'Mid' }] }, { isEnum: true });
    const result = fixture('GlobalVariable', 'Mid', owner.name, { [owner.name]: owner }).query();
    assert.equal(result.kind, 'enumValue');
    assert.equal(result.owner, owner.name);
});
test('function aliases use explicit native metadata and preserve overloads', () => {
    const owner = container('AActor', { Teleport: [
        { name: 'Teleport', unrealName: 'K2_TeleportTo', args: [{ typename: 'FVector' }] },
        { name: 'Teleport', unrealName: 'K2_TeleportTo', args: [{ typename: 'FVector' }, { typename: 'FRotator' }] },
    ] });
    const result = fixture('MemberFunction', 'Teleport', owner.name, { [owner.name]: owner }).query();
    assert.equal(result.nativeName, 'K2_TeleportTo');
    assert.equal(JSON.parse(result.candidates).length, 2);
});
test('property reads and writes select getter and setter metadata', () => {
    const owner = container('AActor', {
        GetLocation: [{ name: 'GetLocation', unrealName: 'GetActorLocation', args: [], isConst: true }],
        SetLocation: [{ name: 'SetLocation', unrealName: 'K2_SetActorLocation', args: [{ typename: 'FVector' }] }],
    });
    const f = fixture('MemberAccessor', 'Location', owner.name, { [owner.name]: owner });
    assert.equal(f.query().nativeName, 'GetActorLocation');
    f.symbol.isWriteAccess = true;
    assert.equal(f.query().nativeName, 'K2_SetActorLocation');
});
test('function-library namespace token retains its AS namespace identity', () => {
    const ns = namespace('ExampleActor');
    const result = fixture('Namespace', 'ExampleActor', '', {}, { ExampleActor: ns }).query();
    assert.equal(result.kind, 'namespace');
    assert.equal(result.owner, '');
    assert.equal(result.nativeName, 'ExampleActor');
    assert.equal(result.scriptName, 'ExampleActor');
});
test('function-library methods are distinct from methods on C++ types', () => {
    const ns = namespace('ExampleActor', { GetExampleComponent: [{ name: 'GetExampleComponent', args: [] }] });
    const result = fixture('GlobalFunction', 'GetExampleComponent', 'ExampleActor', {}, { ExampleActor: ns }).query();
    assert.equal(result.kind, 'namespaceFunction');
    assert.equal(result.owner, 'ExampleActor');
    assert.equal(result.nativeName, 'GetExampleComponent');
    assert.equal(result.scriptName, 'GetExampleComponent');
});
test('real C++ namespaces remain qualified without inventing a U class', () => {
    const ns = namespace('Native::Utilities', { Touch: [{ name: 'Touch', args: [] }] });
    const namespaces = { 'Native::Utilities': ns };
    const typeResult = fixture('Namespace', 'Native::Utilities', '', {}, namespaces).query();
    assert.equal(typeResult.kind, 'namespace');
    assert.equal(typeResult.nativeName, 'Native::Utilities');
    const methodResult = fixture('GlobalFunction', 'Touch', 'Native::Utilities', {}, namespaces).query();
    assert.equal(methodResult.kind, 'namespaceFunction');
    assert.equal(methodResult.owner, 'Native::Utilities');
    assert.equal(methodResult.nativeName, 'Touch');
});
test('namespace function aliases retain explicit qualified native metadata', () => {
    const ns = namespace('Math', { Lerp: [{ name: 'Lerp', unrealName: 'FMath::Lerp', args: [] }] });
    const result = fixture('GlobalFunction', 'Lerp', 'Math', {}, { Math: ns }).query();
    assert.equal(result.kind, 'namespaceFunction');
    assert.equal(result.owner, 'Math');
    assert.equal(result.nativeName, 'FMath::Lerp');
});
test('AS namespace declarations take priority even when the namespace also contains native members', () => {
    const ns = namespace('ExtendedNative', {
        NativeTouch: [{ name: 'NativeTouch', args: [] }],
        ScriptTouch: [{ name: 'ScriptTouch', args: [], declaredModule: 'Fixture', isPrivate: true }],
    }, [{ declaredModule: null }, { declaredModule: 'Fixture' }]);
    const namespaces = { ExtendedNative: ns };
    assert.equal(fixture('Namespace', 'ExtendedNative', '', {}, namespaces).query(), null);
    assert.equal(fixture('GlobalFunction', 'ScriptTouch', 'ExtendedNative', {}, namespaces).query(), null);
    const native = fixture('GlobalFunction', 'NativeTouch', 'ExtendedNative', {}, namespaces).query();
    assert.equal(native.kind, 'namespaceFunction');
    assert.equal(native.owner, 'ExtendedNative');
});
test('native namespace accessors preserve getter and setter identity', () => {
    const ns = namespace('NativeState', {
        GetReady: [{ name: 'GetReady', args: [], isConst: true }],
        SetReady: [{ name: 'SetReady', args: [{ typename: 'bool' }] }],
    });
    const f = fixture('GlobalAccessor', 'Ready', 'NativeState', {}, { NativeState: ns });
    assert.equal(f.query().kind, 'namespaceFunction');
    assert.equal(f.query().nativeName, 'GetReady');
    f.symbol.isWriteAccess = true;
    assert.equal(f.query().nativeName, 'SetReady');
});
test('unknown namespaces and unknown namespace members do not fabricate native targets', () => {
    assert.equal(fixture('Namespace', 'UnknownNative').query(), null);
    const ns = namespace('NativeUtils');
    assert.equal(fixture('GlobalFunction', 'Missing', 'NativeUtils', {}, { NativeUtils: ns }).query(), null);
});
test('script types never fall back to the nearest C++ base', () => {
    assert.equal(fixture('Typename', 'APlayer', '', { APlayer: { name: 'APlayer', declaredModule: 'Player', supertype: 'AActor' } }).query(), null);
});
test('script members and overrides remain owned by AS navigation', () => {
    const owner = container('APlayer', { Tick: [{ name: 'Tick', declaredModule: 'Player', args: [] }] });
    assert.equal(fixture('MemberFunction', 'Tick', owner.name, { [owner.name]: owner }).query(), null);
});
test('parameters, locals, comments/whitespace and unresolved modules have no native identity', () => {
    for (const kind of ['Parameter', 'LocalVariable', 'NoSymbol', 'UnknownError']) {
        assert.equal(fixture(kind, 'Player').query(), null);
    }
    const f = fixture('Typename', 'AActor', '', { AActor: { name: 'AActor' } });
    assert.equal(f.query(40), null);
    f.module.resolved = false;
    assert.equal(f.query(), null);
});
test('unknown native members do not fabricate a same-named candidate', () => {
    const owner = container('AActor', {});
    assert.equal(fixture('MemberVariable', 'Missing', owner.name, { [owner.name]: owner }).query(), null);
});
