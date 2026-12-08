const esbuild = require('esbuild');
const path = require('path');
const fs = require('fs');

// Project root is one level up from scripts/
const projectRoot = path.join(__dirname, '..');

async function bundle() {
  try {
    // Bundle directly from TypeScript source. Upstream switched to esbuild
    // and no longer produces language-server/out/ — esbuild handles .ts natively.
    await esbuild.build({
      entryPoints: [path.join(projectRoot, 'third-party', 'vscode-unreal-angelscript', 'language-server', 'src', 'server.ts')],
      bundle: true,
      outfile: path.join(projectRoot, 'src', 'rider', 'main', 'resources', 'js', 'angelscript-language-server.js'),
      platform: 'node',
      target: 'node14',
      format: 'cjs',
      external: [],
      minify: false,
      sourcemap: false,
      logLevel: 'info',
      plugins: [{
        name: 'rider-native-navigation',
        setup(build) {
          build.onLoad({ filter: /[\\/]language-server[\\/]src[\\/]references\.ts$/ }, async (args) => {
            let source = await fs.promises.readFile(args.path, 'utf8');
            const site = '// Need to check if the symbol is within where our symbol is declared';
            if (source.split(site).length !== 2) throw new Error('Review upstream local-reference scope filtering.');
            source = source.replace(site,
              'if (asmodule.getScopeDeclaringLocalSymbol(symbol) !== declaredScope) continue;\n            ' + site);
            return { contents: source, loader: 'ts', resolveDir: path.dirname(args.path) };
          });
          build.onLoad({ filter: /[\\/]language-server[\\/]src[\\/]as_parser\.ts$/ }, async (args) => {
            let source = await fs.promises.readFile(args.path, 'utf8');
            // Dot-member symbols must retain the parser's write flag for property setters.
            const pattern = /AddIdentifierSymbol\(scope, statement, node, symType, (usedSymbol|getAccessor|setAccessor)\.containingType, \1\.name\)/g;
            const matches = source.match(pattern) || [];
            if (matches.length !== 3) {
              throw new Error(`Expected 3 member write-access sites, found ${matches.length}; review upstream parser changes.`);
            }
            source = source.replace(pattern, (match) => match.slice(0, -1) + ', parseContext.isWriteAccess)');
            return { contents: source, loader: 'ts', resolveDir: path.dirname(args.path) };
          });
          build.onLoad({ filter: /[\\/]language-server[\\/]src[\\/]server\.ts$/ }, async (args) => {
            const helper = path.join(projectRoot, 'scripts', 'lsp-cpp-navigation.ts').replace(/\\/g, '/');
            let source = await fs.promises.readFile(args.path, 'utf8');
            const referencesHelper = path.join(projectRoot, 'scripts', 'lsp-references.ts').replace(/\\/g, '/');
            // vscode-uri lowercases Windows drive letters in fsPath; didOpen and roots may retain them.
            // Different module names for the same file break imports, definitions and cross-file references.
            const moduleRoot = /if \(modulename\.startsWith\(rootUri\)\) \{\s*modulename = modulename\.replace\(rootUri, ""\);/g;
            if ((source.match(moduleRoot) || []).length !== 1) throw new Error('Review upstream module-root matching.');
            source = source.replace(moduleRoot, `const comparableUri = process.platform === 'win32' ? modulename.toLowerCase() : modulename;
        const comparableRoot = process.platform === 'win32' ? rootUri.toLowerCase() : rootUri;
        if (comparableUri.startsWith(comparableRoot.endsWith('/') ? comparableRoot : comparableRoot + '/')) {
            modulename = modulename.slice(rootUri.length);`);
            const referencesHandler = /connection\.onReferences\([\s\S]+?\r?\n\}\);/g;
            if ((source.match(referencesHandler) || []).length !== 1) throw new Error('Review upstream references handler.');
            source = source.replace(referencesHandler, `connection.onReferences((params, token) => {
  if (!CanResolveModules() || LoadQueue.length !== 0) return null;
  return findRiderReferences(params, token, scriptfiles, scriptsymbols, scriptreferences);
});`);
            // Inject before bundling so esbuild resolves all imports and renamed symbols.
            // Patching flattened JS identifiers previously produced ReferenceErrors.
            const navigation = `
import { getRiderCppSymbol } from ${JSON.stringify(helper)};
import { findRiderReferences } from ${JSON.stringify(referencesHelper)};
connection.onRequest("angelscript/getCppSymbol", (params) => {
  const module = GetAndParseModule(params.uri);
  return getRiderCppSymbol(module, params.position, typedb, scriptfiles.ASSymbolType);
});
connection.onRequest("angelscript/navigateToCpp", (params) => {
  const module = GetAndParseModule(params.uri);
  if (!module || !module.resolved || !unreal) return false;
  const symbol = scriptsymbols.GetCppSymbol(module, params.position);
  if (!symbol) return false;
  unreal.write(buildGoTo(symbol[0], symbol[1]));
  return true;
});
`;
            return { contents: source + navigation, loader: 'ts', resolveDir: path.dirname(args.path) };
          });
        },
      }],
    });

    // Patch the bundled file to use stdin/stdout instead of IPC
    const bundledPath = path.join(projectRoot, 'src', 'rider', 'main', 'resources', 'js', 'angelscript-language-server.js');
    let content = fs.readFileSync(bundledPath, 'utf8');
    
    // Replace the createConnection call to use stdin/stdout
    // The bundled code uses (0, node_1.createConnection) pattern
    content = content.replace(
      /node_1\.IPCMessageReader\(process\)/g,
      'node_1.StreamMessageReader(process.stdin)'
    );
    content = content.replace(
      /node_1\.IPCMessageWriter\(process\)/g,
      'node_1.StreamMessageWriter(process.stdout)'
    );
    
    // Also handle non-namespaced version just in case
    content = content.replace(
      /IPCMessageReader\(process\)/g,
      'StreamMessageReader(process.stdin)'
    );
    content = content.replace(
      /IPCMessageWriter\(process\)/g,
      'StreamMessageWriter(process.stdout)'
    );

    // Patch NotifyDiagnostics to normalize drive letter before sending to client
    // This ensures diagnostics from ALL sources (UpdateCompileDiagnostics, UpdateScriptModuleDiagnostics, etc.)
    // are normalized to lowercase drive letters before being sent to the LSP client.
    //
    // IMPORTANT: We only normalize the drive letter (D: -> d:), NOT the entire path.
    // The server's NormalizeUri() lowercases everything, which breaks case-sensitive paths.
    //
    // Original code:
    //   if (notifyEmpty || allDiagnostics.length != 0) {
    //     for (let func of NotifyFunctions)
    //       func(uri, allDiagnostics);
    //   }
    //
    // Patched code:
    //   if (notifyEmpty || allDiagnostics.length != 0) {
    //     let notifyUri = uri.replace(/^(file:\/\/\/)([A-Z])(:)/, (m, p, d, c) => p + d.toLowerCase() + c);
    //     for (let func of NotifyFunctions)
    //       func(notifyUri, allDiagnostics);
    //   }

    const notifyDiagnosticsPattern = /if \(notifyEmpty \|\| allDiagnostics\.length != 0\) \{\s*for \(let func of NotifyFunctions\)\s*func\(uri, allDiagnostics\);/;
    const notifyDiagnosticsReplacement =
      'if (notifyEmpty || allDiagnostics.length != 0) {\n        let notifyUri = uri.replace(/^(file:\\/\\/\\/)([A-Z])(:)/, (m, p, d, c) => p + d.toLowerCase() + c);\n        for (let func of NotifyFunctions)\n          func(notifyUri, allDiagnostics);';

    if (notifyDiagnosticsPattern.test(content)) {
      content = content.replace(notifyDiagnosticsPattern, notifyDiagnosticsReplacement);
      console.log('✓ Patched NotifyDiagnostics to normalize drive letters before notification');
    } else {
      console.warn('⚠ Warning: Could not find NotifyDiagnostics pattern to patch');
    }

    // Keep upstream's immediate connection to the default Unreal port (27099).
    // Rider configuration is delivered asynchronously and LSP4IJ may restart an
    // inactive server. Deferring the connection until didChangeConfiguration
    // therefore leaves a restarted server permanently disconnected from Unreal.
    // When a custom port is configured, the server's existing configuration
    // handler reconnects to that port after the notification arrives.

    fs.writeFileSync(bundledPath, content);
    console.log('✓ Language server bundled and patched for stdio communication!');
  } catch (error) {
    console.error('✗ Bundling failed:', error);
    process.exit(1);
  }
}

bundle();
