const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');
const { spawn } = require('node:child_process');
const { pathToFileURL } = require('node:url');

const root = path.resolve(__dirname, '..');
const bundlePath = path.join(root, 'src/rider/main/resources/js/angelscript-language-server.js');
const nativeType = (extra = {}) => ({ properties: {}, methods: {}, ...extra });
const database = {
    AExampleCharacter: nativeType({ properties: { HealthComponent: ['UHealthComponent'] }, methods: { event: { name: 'NativeEvent', args: [], event: true } } }),
    UHealthComponent: nativeType({ properties: { OnDeath: ['FOnDeath'] }, methods: {
        setFloat: { name: 'SetHealth', args: [{ type: 'float', name: 'Value' }] },
        setInt: { name: 'SetHealth', args: [{ type: 'int', name: 'Value' }] },
        getter: { name: 'GetReady', return: 'bool', args: [], const: true, ufunction: true, unrealname: 'IsNativeReady' },
        setter: { name: 'SetReady', args: [{ type: 'bool', name: 'Value' }], ufunction: true, unrealname: 'SetNativeReady' },
        alias: { name: 'Reset', args: [], ufunction: true, unrealname: 'ResetNativeHealth' },
    } }),
    FOnDeath: nativeType({ isStruct: true }),
    FFixtureData: nativeType({ isStruct: true, properties: { Value: ['int'] } }),
    __EDeathState: nativeType({ isEnum: true, properties: { Alive: ['EDeathState'], None: ['EDeathState'] } }),
    __EEndPlayReason: nativeType({ isEnum: true, properties: { Destroyed: ['EEndPlayReason'] } }),
    __Math: nativeType({ methods: { lerp: { name: 'Lerp', return: 'float', args: [{ type: 'float', name: 'A' }, { type: 'float', name: 'B' }], ufunction: true, unrealname: 'FMath::Lerp' } } }),
    __ExampleActor: nativeType({ methods: { tweak: { name: 'GetExampleComponent', return: 'UHealthComponent', args: [{ type: 'AExampleCharacter', name: 'Actor' }], ufunction: true } } }),
    __NativeUtils: nativeType({ methods: { touch: { name: 'Touch', args: [], ufunction: true } } }),
    __ExtendedNative: nativeType({ methods: { touch: { name: 'NativeTouch', args: [], ufunction: true } } }),
};
const script = `enum EScriptState { Alive }
struct FScriptData { int Value; }
namespace ScriptHelpers { void OnlyScript() {} }
namespace ExtendedNative { void ScriptTouch() {} }
class APlayerCharacter : AExampleCharacter
{
    UPROPERTY(EditDefaultsOnly)
    int LocalField;
    void LocalFunction() {}
    UFUNCTION(BlueprintOverride)
    void NativeEvent() {}
    void Test(int Argument)
    {
        AExampleCharacter NativeCharacter;
        FFixtureData Data;
        EDeathState State = EDeathState::Alive;
        EEndPlayReason EndReason = EEndPlayReason::Destroyed;
        HealthComponent.OnDeath;
        HealthComponent.SetHealth(1);
        HealthComponent.Reset();
        HealthComponent.Ready = true;
        bool IsReady = HealthComponent.Ready;
        float Result = Math::Lerp(0.0f, 1.0f);
        UHealthComponent ExampleComponent = ExampleActor::GetExampleComponent(NativeCharacter);
        NativeUtils::Touch();
        ScriptHelpers::OnlyScript();
        ExtendedNative::NativeTouch();
        ExtendedNative::ScriptTouch();
        UnknownNative::Missing();
        int LocalValue = Argument;
        LocalField = LocalValue;
        LocalFunction();
        NativeEvent();
        FScriptData ScriptData;
        ScriptData.Value = LocalValue;
        EScriptState ScriptState = EScriptState::Alive;
    }
    void LocalScopes()
    {
        int Count = 1;
        { int Count = 2; int InnerCopy = Count; }
        int OuterCopy = Count;
    }
}
`;
const otherScript = `import Fixture;
class AUnrelated
{
    int LocalField;
    void LocalFunction() {}
    void Test() { LocalField = 1; LocalFunction(); }
}
void UseActor(APlayerCharacter Actor)
{
    int Copy = Actor.LocalField;
    Actor.LocalField = Copy;
    Actor.LocalFunction();
    FScriptData Data;
    Data.Value = 3;
    EScriptState State = EScriptState::Alive;
    ScriptHelpers::OnlyScript();
    // Actor.LocalField Actor.LocalFunction()
    FString Text = "LocalField LocalFunction";
}
`;

function position(fragment, token = fragment, occurrence = 0) {
    let offset = -1;
    for (let i = 0; i <= occurrence; i++) offset = script.indexOf(fragment, offset + 1);
    assert.ok(offset >= 0, `Missing fixture fragment ${fragment}`);
    offset += fragment.indexOf(token) + Math.max(1, Math.floor(token.length / 2));
    const before = script.slice(0, offset).split('\n');
    return { line: before.length - 1, character: before.at(-1).length };
}
function unrealMessage(type, json) {
    let body = Buffer.alloc(0);
    if (json !== undefined) {
        const text = Buffer.from(JSON.stringify(json) + '\0', 'utf8');
        body = Buffer.alloc(4 + text.length);
        body.writeInt32LE(text.length, 0);
        text.copy(body, 4);
    }
    // UE -> LSP framing stores payload length; the type byte is outside it.
    const header = Buffer.alloc(5);
    header.writeUInt32LE(body.length, 0);
    header[4] = type;
    return Buffer.concat([header, body]);
}

test('bundled LSP resolves real AS symbols to native identities without navigation side effects', { timeout: 20000 }, async t => {
    fs.mkdirSync(path.join(root, 'build/tmp'), { recursive: true });
    const work = fs.mkdtempSync(path.join(root, 'build/tmp/cpp-navigation-lsp-'));
    const asPath = path.join(work, 'Fixture.as');
    fs.writeFileSync(asPath, script);
    const otherPath = path.join(work, 'Uses.as');
    fs.writeFileSync(otherPath, otherScript);
    const otherUri = pathToFileURL(otherPath).href;
    const uri = pathToFileURL(asPath).href;
    const sockets = new Set();
    const sentMessageTypes = [];
    const pending = new Map();
    let child;
    let childClosed = Promise.resolve();
    let childFailure;
    let cleaningUp = false;
    let databaseSent;
    const databaseReady = new Promise(resolve => { databaseSent = resolve; });
    const server = net.createServer(socket => {
        sockets.add(socket);
        let incoming = Buffer.alloc(0);
        socket.on('data', chunk => {
            incoming = Buffer.concat([incoming, chunk]);
            while (incoming.length >= 5 && incoming.length >= incoming.readUInt32LE(0) + 4) {
                const length = incoming.readUInt32LE(0);
                const type = incoming[4];
                sentMessageTypes.push(type);
                incoming = incoming.subarray(4 + length);
                if (type === 1) {
                    socket.write(Buffer.concat([unrealMessage(2, database), unrealMessage(26)]));
                    databaseSent();
                }
            }
        });
        socket.on('close', () => sockets.delete(socket));
    });
    // Register before listening or reading the bundle: setup assertions can fail too.
    t.after(async () => {
        cleaningUp = true;
        for (const waiter of pending.values()) waiter.reject(new Error('LSP test ended'));
        pending.clear();
        if (child && child.exitCode === null && child.signalCode === null) child.kill();
        for (const socket of sockets) socket.destroy();
        await Promise.all([
            childClosed,
            server.listening ? new Promise(resolve => server.close(resolve)) : Promise.resolve(),
        ]);
    });
    await new Promise((resolve, reject) => {
        server.once('error', reject);
        server.listen(0, '127.0.0.1', resolve);
    });
    const port = server.address().port;
    const originalBundle = fs.readFileSync(bundlePath, 'utf8');
    assert.equal((originalBundle.match(/var port = 27099;/g) || []).length, 1, 'exact default-port replacement');
    const isolatedBundle = path.join(work, 'server.cjs');
    fs.writeFileSync(isolatedBundle, originalBundle.replace('var port = 27099;', `var port = ${port};`));
    child = spawn(process.execPath, [isolatedBundle], { cwd: work, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
    childClosed = new Promise(resolve => child.once('close', resolve));
    const failPending = error => {
        childFailure = error;
        for (const waiter of pending.values()) waiter.reject(error);
        pending.clear();
    };
    child.on('error', failPending);
    child.on('exit', (code, signal) => {
        if (!cleaningUp) failPending(new Error(`LSP process exited: ${signal || code}`));
    });
    let output = Buffer.alloc(0);
    let stderr = '';
    let nextId = 1;
    const send = message => {
        const body = Buffer.from(JSON.stringify(message));
        child.stdin.write(`Content-Length: ${body.length}\r\n\r\n`);
        child.stdin.write(body);
    };
    const request = (method, params) => new Promise((resolve, reject) => {
        if (childFailure) return reject(childFailure);
        const id = nextId++;
        const timeout = setTimeout(() => { pending.delete(id); reject(new Error(`${method} timed out: ${stderr}`)); }, 5000);
        pending.set(id, { resolve: result => { clearTimeout(timeout); resolve(result); }, reject: error => { clearTimeout(timeout); reject(error); } });
        send({ jsonrpc: '2.0', id, method, params });
    });
    child.stderr.on('data', chunk => { stderr += chunk; });
    child.stdout.on('data', chunk => {
        output = Buffer.concat([output, chunk]);
        while (true) {
            const end = output.indexOf('\r\n\r\n');
            if (end < 0) break;
            const length = Number(/Content-Length:\s*(\d+)/i.exec(output.subarray(0, end).toString())[1]);
            if (output.length < end + 4 + length) break;
            const message = JSON.parse(output.subarray(end + 4, end + 4 + length));
            output = output.subarray(end + 4 + length);
            if (message.method && message.id !== undefined) {
                send({ jsonrpc: '2.0', id: message.id, result: message.method === 'workspace/configuration' ? [{}] : null });
            } else if (pending.has(message.id)) {
                const waiter = pending.get(message.id);
                pending.delete(message.id);
                if (message.error) waiter.reject(new Error(JSON.stringify(message.error)));
                else waiter.resolve(message.result);
            }
        }
    });
    await request('initialize', { processId: process.pid, rootUri: pathToFileURL(work).href, rootPath: work,
        workspaceFolders: [{ uri: pathToFileURL(work).href, name: 'Fixture' }], capabilities: {} });
    send({ jsonrpc: '2.0', method: 'initialized', params: {} });
    send({ jsonrpc: '2.0', method: 'textDocument/didOpen', params: { textDocument: { uri, languageId: 'angelscript', version: 1, text: script } } });
    await Promise.race([
        databaseReady,
        childClosed.then(() => { throw childFailure || new Error('LSP exited before receiving the native database'); }),
    ]);
    const cpp = (fragment, token = fragment, occurrence = 0) => request('angelscript/getCppSymbol', { uri, position: position(fragment, token, occurrence) });
    const definition = (fragment, token = fragment) => request('textDocument/definition', { textDocument: { uri }, position: position(fragment, token) });
    const cases = [
        ['class', 'AExampleCharacter NativeCharacter', 'AExampleCharacter', 'class', '', 'AExampleCharacter'],
        ['struct', 'FFixtureData Data', 'FFixtureData', 'struct', '', 'FFixtureData'],
        ['enum type', 'EDeathState State', 'EDeathState', 'enum', '', 'EDeathState'],
        ['inherited field', 'HealthComponent.OnDeath', 'HealthComponent', 'variable', 'AExampleCharacter', 'HealthComponent'],
        ['delegate field', 'HealthComponent.OnDeath', 'OnDeath', 'variable', 'UHealthComponent', 'OnDeath'],
        ['enum value', 'EDeathState::Alive', 'Alive', 'enumValue', 'EDeathState', 'Alive'],
        ['legacy enum value', 'EEndPlayReason::Destroyed', 'Destroyed', 'enumValue', 'EEndPlayReason', 'Destroyed'],
        ['method alias', 'HealthComponent.Reset()', 'Reset', 'function', 'UHealthComponent', 'ResetNativeHealth'],
        ['property setter', 'HealthComponent.Ready = true', 'Ready', 'function', 'UHealthComponent', 'SetNativeReady'],
        ['property getter', '= HealthComponent.Ready', 'Ready', 'function', 'UHealthComponent', 'IsNativeReady'],
        ['namespace function alias', 'Math::Lerp', 'Lerp', 'namespaceFunction', 'Math', 'FMath::Lerp'],
        ['function-library namespace', 'ExampleActor::GetExampleComponent', 'ExampleActor', 'namespace', '', 'ExampleActor'],
        ['function-library function', 'ExampleActor::GetExampleComponent', 'GetExampleComponent', 'namespaceFunction', 'ExampleActor', 'GetExampleComponent'],
        ['real C++ namespace', 'NativeUtils::Touch', 'NativeUtils', 'namespace', '', 'NativeUtils'],
        ['real C++ namespace function', 'NativeUtils::Touch', 'Touch', 'namespaceFunction', 'NativeUtils', 'Touch'],
        ['native member in AS-extended namespace', 'ExtendedNative::NativeTouch', 'NativeTouch', 'namespaceFunction', 'ExtendedNative', 'NativeTouch'],
    ];
    for (const [name, fragment, token, kind, owner, nativeName] of cases) {
        await t.test(name, async () => {
            const result = await cpp(fragment, token);
            assert.ok(result, `${name} has a native identity`);
            assert.equal(result.kind, kind);
            assert.equal(result.owner, owner);
            assert.equal(result.nativeName, nativeName);
            if (kind === 'namespace' || kind === 'namespaceFunction') assert.equal(result.scriptName, token);
        });
    }
    await t.test('real database overloads survive native mapping', async () => {
        const result = await cpp('HealthComponent.SetHealth(1)', 'SetHealth');
        assert.equal(JSON.parse(result.candidates).length, 2);
    });
    for (const [name, fragment, token] of [
        ['script type', 'class APlayerCharacter', 'APlayerCharacter'],
        ['script member', 'LocalField = LocalValue', 'LocalField'],
        ['local variable', 'LocalField = LocalValue', 'LocalValue'],
        ['parameter', 'LocalValue = Argument', 'Argument'],
        ['script function', 'LocalFunction();', 'LocalFunction'],
        ['script override', 'NativeEvent();', 'NativeEvent'],
        ['script struct', 'FScriptData ScriptData', 'FScriptData'],
        ['script enum', 'EScriptState ScriptState', 'EScriptState'],
        ['script enum value', 'EScriptState::Alive', 'Alive'],
        ['script namespace', 'ScriptHelpers::OnlyScript', 'ScriptHelpers'],
        ['script namespace function', 'ScriptHelpers::OnlyScript', 'OnlyScript'],
        ['AS-extended namespace', 'ExtendedNative::NativeTouch', 'ExtendedNative'],
        ['AS member in extended namespace', 'ExtendedNative::ScriptTouch', 'ScriptTouch'],
    ]) {
        await t.test(`${name} stays in AS navigation`, async () => {
            assert.equal(await cpp(fragment, token), null);
            const result = await definition(fragment, token);
            assert.ok(result && (!Array.isArray(result) || result.length), 'AS definition resolves');
        });
    }
    await t.test('unknown namespace and function do not fabricate C++ candidates', async () => {
        assert.equal(await cpp('UnknownNative::Missing', 'UnknownNative'), null);
        assert.equal(await cpp('UnknownNative::Missing', 'Missing'), null);
    });
    await t.test('native definition query is read-only', async () => {
        await definition('HealthComponent.OnDeath', 'OnDeath');
        await new Promise(resolve => setTimeout(resolve, 25));
        assert.equal(sentMessageTypes.includes(21), false, 'no UE GoToDefinition emitted by metadata/definition queries');
    });

    const references = (fragment, token, includeDeclaration = false) => request('textDocument/references', {
        textDocument: { uri }, position: position(fragment, token), context: { includeDeclaration },
    });
    const locationKey = location => `${decodeURIComponent(location.uri).toLowerCase()}:${location.range.start.line}:${location.range.start.character}`;
    const expectedKey = (text, fileUri, fragment, token, occurrence = 0) => {
        let offset = -1;
        for (let i = 0; i <= occurrence; i++) offset = text.indexOf(fragment, offset + 1);
        assert.ok(offset >= 0, `Missing expected reference ${fragment}`);
        offset += fragment.indexOf(token);
        const before = text.slice(0, offset).split('\n');
        return `${decodeURIComponent(fileUri).toLowerCase()}:${before.length - 1}:${before.at(-1).length}`;
    };
    const here = (fragment, token, occurrence) => expectedKey(script, uri, fragment, token, occurrence);
    const there = (fragment, token, occurrence) => expectedKey(otherScript, otherUri, fragment, token, occurrence);
    const referenceCases = [
        ['UPROPERTY member across files', 'int LocalField;', 'LocalField', [
            here('LocalField = LocalValue', 'LocalField'), there('Copy = Actor.LocalField', 'LocalField'), there('Actor.LocalField = Copy', 'LocalField'),
        ]],
        ['member function across files', 'void LocalFunction()', 'LocalFunction', [
            here('LocalFunction();', 'LocalFunction'), there('Actor.LocalFunction();', 'LocalFunction'),
        ]],
        ['local variable', 'int LocalValue', 'LocalValue', [here('LocalField = LocalValue', 'LocalValue'), here('ScriptData.Value = LocalValue', 'LocalValue')]],
        ['parameter', 'int Argument', 'Argument', [here('LocalValue = Argument', 'Argument')]],
        ['outer local excludes shadowed local', 'int Count = 1', 'Count', [here('OuterCopy = Count', 'Count')]],
        ['inner local excludes enclosing local', 'int Count = 2', 'Count', [here('InnerCopy = Count', 'Count')]],
        ['class', 'class APlayerCharacter', 'APlayerCharacter', [there('APlayerCharacter Actor', 'APlayerCharacter')]],
        ['struct', 'struct FScriptData', 'FScriptData', [here('FScriptData ScriptData', 'FScriptData'), there('FScriptData Data', 'FScriptData')]],
        ['struct field', 'int Value;', 'Value', [here('ScriptData.Value =', 'Value'), there('Data.Value =', 'Value')]],
        ['enum', 'enum EScriptState', 'EScriptState', [here('EScriptState ScriptState', 'EScriptState'), here('EScriptState::Alive', 'EScriptState'), there('EScriptState State', 'EScriptState'), there('EScriptState::Alive', 'EScriptState')]],
        ['enum value', 'EScriptState { Alive', 'Alive', [here('EScriptState::Alive', 'Alive'), there('EScriptState::Alive', 'Alive')]],
        ['namespace', 'namespace ScriptHelpers', 'ScriptHelpers', [here('ScriptHelpers::OnlyScript()', 'ScriptHelpers'), there('ScriptHelpers::OnlyScript()', 'ScriptHelpers')]],
        ['namespace function', 'void OnlyScript()', 'OnlyScript', [here('ScriptHelpers::OnlyScript()', 'OnlyScript'), there('ScriptHelpers::OnlyScript()', 'OnlyScript')]],
        ['unused local', 'int OuterCopy', 'OuterCopy', []],
    ];
    for (const [name, fragment, token, expected] of referenceCases) {
        await t.test(`semantic usages: ${name}`, async () => {
            const withoutDeclaration = await references(fragment, token);
            assert.deepEqual(withoutDeclaration.map(locationKey).sort(), [...expected].sort());
            const withDeclaration = await references(fragment, token, true);
            assert.deepEqual(withDeclaration.map(locationKey).sort(), [...expected, here(fragment, token)].sort());
            // Declaration navigation compares the token start with the LSP definition location.
            const declarations = await definition(fragment, token);
            assert.ok([declarations].flat().some(location => locationKey(location) === here(fragment, token)), 'declaration resolves to its own identifier');
        });
    }
    await t.test('usage query from a reference resolves the same semantic symbol', async () => {
        assert.deepEqual(await references('LocalField = LocalValue', 'LocalField'), await references('int LocalField;', 'LocalField'));
    });
    await t.test('workspace usage queries never trigger Unreal navigation', () => {
        assert.equal(sentMessageTypes.includes(21), false);
    });
    await t.test('usage query refreshes after another open file changes', async () => {
        send({ jsonrpc: '2.0', method: 'textDocument/didOpen', params: { textDocument: { uri: otherUri, languageId: 'angelscript', version: 1, text: otherScript } } });
        const changed = otherScript.replace('int Copy = Actor.LocalField;', 'int Copy = 0;');
        send({ jsonrpc: '2.0', method: 'textDocument/didChange', params: { textDocument: { uri: otherUri, version: 2 }, contentChanges: [{ text: changed }] } });
        const result = await references('int LocalField;', 'LocalField');
        assert.deepEqual(result.map(locationKey).sort(), [here('LocalField = LocalValue', 'LocalField'), expectedKey(changed, otherUri, 'Actor.LocalField = Copy', 'LocalField')].sort());
    });
});
