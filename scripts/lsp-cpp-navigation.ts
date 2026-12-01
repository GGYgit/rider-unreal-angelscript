/** Build native identities from the resolved AS database, without navigating. */
export function getRiderCppSymbol(module: any, position: any, db: any, kinds: any): Record<string, string> | null {
    if (!module?.resolved) return null;
    const offset = module.getOffset(position);
    const symbol = module.getSymbolAtOrBefore(offset);
    if (!symbol || offset < symbol.start || offset > symbol.end) return null;

    const sourcePath = module.uri || module.filename || "";
    const identity = (kind: string, owner: string, nativeName: string, signature = "") => ({
        kind, owner, nativeName, scriptName: symbol.symbol_name, signature, sourcePath,
        // Keep the old API shape for older consumers. Types have no member name.
        className: owner, symbolName: nativeName,
    });
    const type = db.GetTypeByName(symbol.symbol_name);
    if (symbol.type === kinds.Namespace && !type) {
        const namespace = db.LookupNamespace(null, symbol.symbol_name);
        if (!namespace || namespace.declarations?.some((declaration: any) => declaration.declaredModule)) return null;
        return identity("namespace", "", namespace.getQualifiedNamespace?.() || symbol.symbol_name);
    }
    if ([kinds.Typename, kinds.Namespace, kinds.TemplateBaseType].includes(symbol.type)) {
        // An unresolved script definition must never silently become its C++ base.
        if (!type || type.declaredModule) return null;
        return identity(type.isEnum ? "enum" : type.isStruct ? "struct" : "class", "", type.name);
    }
    if ([kinds.LocalVariable, kinds.Parameter, kinds.AccessSpecifier, kinds.UnknownError, kinds.NoSymbol].includes(symbol.type)) {
        return null;
    }

    const ownerType = db.GetTypeByName(symbol.container_type);
    const container = ownerType || db.LookupNamespace(null, symbol.container_type);
    if (!container) return null;
    const accessor = [kinds.MemberAccessor, kinds.GlobalAccessor].includes(symbol.type);
    let names = [symbol.symbol_name];
    if (accessor) {
        const stem = symbol.symbol_name.replace(/^(Get|Set)/, "");
        names = [symbol.isWriteAccess ? "Set" + stem : "Get" + stem];
    }
    const members = names.flatMap(name => container.findSymbols(name) || []).filter(Boolean);
    // The AS language server owns script declarations, including local overrides.
    if (members.some(member => member.declaredModule)) return null;
    const identities: Record<string, string>[] = [];
    for (const member of members) {
        const declaredType = member.containingType || ownerType;
        if (declaredType?.declaredModule) continue;
        const owner = declaredType?.name || symbol.container_type || "";
        const method = Array.isArray(member.args);
        const kind = method ? (!declaredType ? "namespaceFunction" : "function")
            : ownerType?.isEnum ? "enumValue" : "variable";
        const nativeName = member.unrealName || member.name;
        if (!nativeName) continue;
        const signature = method
            ? "(" + member.args.map((arg: any) => arg.typename).join(", ") + ")" + (member.isConst ? " const" : "")
            : "";
        identities.push(identity(kind, owner, nativeName, signature));
    }
    // Native enums can be represented as namespace constants in the AS database.
    if (!identities.length && ownerType?.isEnum && !ownerType.declaredModule) {
        identities.push(identity("enumValue", ownerType.name, symbol.symbol_name));
    }
    if (!identities.length) return null;
    const unique = [...new Map(identities.map(item => [JSON.stringify(item), item])).values()];
    return { ...unique[0], candidates: JSON.stringify(unique) };
}
