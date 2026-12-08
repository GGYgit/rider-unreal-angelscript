/** Adapt upstream's semantic reference search to LSP's includeDeclaration contract. */
export async function findRiderReferences(params: any, token: any, files: any, symbols: any, references: any) {
    const search = references.FindReferences(params.textDocument.uri, params.position);
    let locations: any[] = [];
    try {
        while (!token?.isCancellationRequested) {
            const step = search.next();
            if (step.done) {
                locations = step.value || [];
                break;
            }
            await new Promise(resolve => setImmediate(resolve));
        }
    } finally {
        search.return?.([]);
    }
    const result: any[] = [];
    const seen = new Set<string>();
    for (let index = 0; index < locations.length; index++) {
        if (index % 100 === 0) {
            await new Promise(resolve => setImmediate(resolve));
            if (token?.isCancellationRequested) return [];
        }
        const location = locations[index];
        const module = files.GetModuleByUri(location.uri);
        if (!module) continue;
        const start = module.getOffset(location.range.start);
        const end = module.getOffset(location.range.end);
        if (!params.context?.includeDeclaration) {
            const symbol = module.getSymbolAt(start);
            const declarations = symbol ? symbols.GetSymbolDefinition(module, symbol) || [] : [];
            if (declarations.some((declaration: any) => declaration.module === module &&
                module.getOffset(declaration.location.range.start) >= start &&
                module.getOffset(declaration.location.range.start) <= Math.max(start, end - 1))) continue;
        }
        const key = `${module.uri}:${start}:${end}`;
        if (seen.has(key)) continue;
        seen.add(key);
        result.push(location);
    }
    return result;
}
