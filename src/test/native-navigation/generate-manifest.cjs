const fs = require('node:fs');
const path = require('node:path');
const assert = require('node:assert/strict');

const root = __dirname;
const read = file => fs.readFileSync(path.join(root, file), 'utf8').replace(/\r\n/g, '\n');
const header = 'FixtureTypes.h';
const source = 'FixtureTypes.cpp';
const bindings = 'NamespaceBindings.h';
const implementation = 'NamespaceBindings.cpp';
function at(file, context, token, occurrence = 0) {
    const text = read(file);
    let index = -1;
    for (let i = 0; i <= occurrence; i++) index = text.indexOf(context, index + 1);
    assert.ok(index >= 0, `Missing context in ${file}: ${context}`);
    const relative = context.lastIndexOf(token);
    assert.ok(relative >= 0, `Missing token ${token} in context ${context}`);
    return index + relative;
}
function entry(name, kind, owner, nativeName, expectedFile, expectedOffsets, action = 'declaration') {
    return { name, kind, owner, nativeName, signature: '', action,
        expectedStatus: expectedOffsets.length === 0 ? 'notFound' : expectedOffsets.length > 1 ? 'ambiguous' : 'resolved',
        expectedFile, expectedOffsets };
}
const cases = [
    entry('class', 'class', 'AExampleCharacter', '', header, [at(header, 'class AExampleCharacter', 'AExampleCharacter')]),
    entry('struct', 'struct', 'FFixtureData', '', header, [at(header, 'struct FFixtureData', 'FFixtureData')]),
    entry('enum', 'enum', 'EDeathState', '', header, [at(header, 'enum class EDeathState', 'EDeathState')]),
    entry('inherited-field-owner', 'variable', 'AExampleCharacter', 'HealthComponent', header, [at(header, '* HealthComponent;', 'HealthComponent')]),
    entry('delegate-field', 'variable', 'UHealthComponent', 'OnDeath', header, [at(header, 'FOnDeath OnDeath;', 'OnDeath')]),
    entry('enum-value', 'enumValue', 'EDeathState', 'Alive', header, [at(header, 'Alive,', 'Alive')]),
    entry('enum-value-same-name-owner', 'enumValue', 'EOtherState', 'None', header, [at(header, 'enum class EOtherState\n{\n    None', 'None')]),
    entry('namespace-enum-type', 'enum', 'EEndPlayReason', '', header, [at(header, 'enum Type', 'Type')]),
    entry('namespace-enum-value', 'enumValue', 'EEndPlayReason', 'Destroyed', header, [at(header, 'Destroyed,', 'Destroyed')]),
    entry('same-line-macro-method', 'function', 'AExampleCharacter', 'Foo', header, [at(header, 'void Foo', 'Foo')]),
    entry('method-implementation', 'function', 'AExampleCharacter', 'Foo', source, [at(source, 'AExampleCharacter::Foo', 'Foo')], 'implementation'),
    entry('overloads', 'function', 'UHealthComponent', 'SetHealth', header,
        [at(header, 'void SetHealth(float', 'SetHealth'), at(header, 'void SetHealth(int', 'SetHealth')]),
    entry('qualified-native-name', 'function', 'IgnoredScriptWrapper', 'AExampleCharacter::Foo', header, [at(header, 'void Foo', 'Foo')]),
    entry('wrong-owner-rejected', 'function', 'UHealthComponent', 'Foo', '', []),
    entry('typedef-struct-alias', 'struct', 'FFixtureAlias', '', header, [at(header, 'typedef FFixtureData FFixtureAlias', 'FFixtureAlias')]),
    entry('crlf-file-frontend-offset', 'variable', 'ACrLfFixture', 'Value', 'CrLfFixture.h', [at('CrLfFixture.h', 'int Value;', 'Value')]),
    entry('generated-namespace-token', 'namespace', '', 'ExampleActor', bindings, [at(bindings, 'class UExampleActorStatics', 'UExampleActorStatics')]),
    entry('generated-namespace-function', 'namespaceFunction', 'ExampleActor', 'GetExampleComponent', bindings, [at(bindings, 'void GetExampleComponent', 'GetExampleComponent')]),
    entry('generated-namespace-implementation', 'namespaceFunction', 'ExampleActor', 'GetExampleComponent', implementation, [at(implementation, '::GetExampleComponent', 'GetExampleComponent')], 'implementation'),
    entry('shared-library-namespace', 'namespace', '', 'Shared', bindings,
        [at(bindings, 'class USharedStatics', 'USharedStatics'), at(bindings, 'class USharedLibrary', 'USharedLibrary')]),
    entry('shared-library-function', 'namespaceFunction', 'Shared', 'SharedMethod', bindings,
        [at(bindings, 'void SharedMethod', 'SharedMethod'), at(bindings, 'void SharedMethod', 'SharedMethod', 1)]),
    entry('nonlibrary-namespace-rejected', 'namespace', '', 'Unrelated', '', []),
    entry('nonlibrary-function-rejected', 'namespaceFunction', 'Unrelated', 'NotBound', '', []),
    entry('nonstatic-library-method-rejected', 'namespaceFunction', 'ExampleActor', 'NonStatic', '', []),
    entry('library-base-chain', 'namespaceFunction', 'Deep', 'DeepMethod', bindings, [at(bindings, 'void DeepMethod', 'DeepMethod')]),
    entry('library-prefix-and-suffix', 'namespace', '', 'System', bindings, [at(bindings, 'class UKismetSystemLibrary', 'UKismetSystemLibrary')]),
    entry('actual-cpp-namespace', 'namespace', '', 'NativeTools', bindings, [at(bindings, 'namespace NativeTools', 'NativeTools')]),
    entry('actual-cpp-namespace-function', 'namespaceFunction', 'NativeTools', 'Run', bindings, [at(bindings, 'void Run', 'Run')]),
    entry('explicit-qualified-native-class-function', 'namespaceFunction', 'Math', 'FMath::Lerp', bindings, [at(bindings, 'float Lerp', 'Lerp')]),
    entry('unrelated-qualified-base-rejected', 'namespace', '', 'False', '', []),
];
assert.equal(cases.length, 30);
const crlf = fs.readFileSync(path.join(root, 'CrLfFixture.h'), 'utf8');
assert.ok(crlf.includes('\r\n'), 'CrLfFixture.h must remain CRLF on disk');
assert.equal(crlf.replace(/\r\n/g, '').includes('\n'), false, 'CRLF fixture must not contain mixed line endings');
assert.equal(crlf.indexOf('Value'), 56);
assert.equal(cases.find(item => item.name === 'crlf-file-frontend-offset').expectedOffsets[0], 51);
for (const file of [header, source, bindings, implementation]) {
    assert.equal(fs.readFileSync(path.join(root, file), 'utf8').includes('\r'), false, `${file} must remain LF`);
}
const output = JSON.stringify(cases, null, 2) + '\n';
const manifest = path.join(root, 'expected-navigation.json');
if (process.argv.includes('--check')) {
    assert.equal(fs.readFileSync(manifest, 'utf8').replace(/\r\n/g, '\n'), output, 'Regenerate expected-navigation.json after editing a fixture');
    console.log('30 native navigation cases and fixture line endings verified.');
} else {
    fs.writeFileSync(manifest, output);
    console.log('Wrote 30 native navigation cases.');
}
