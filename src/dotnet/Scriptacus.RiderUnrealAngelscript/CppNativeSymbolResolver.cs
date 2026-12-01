#if RIDER
using System;
using System.Collections.Generic;
using System.Linq;
using System.Reflection;
using JetBrains.ProjectModel;
using JetBrains.ReSharper.Psi.Cpp.Caches;
using JetBrains.ReSharper.Psi.Cpp.Symbols;

namespace Scriptacus.RiderUnrealAngelscript
{
    public sealed class NativeSymbolTarget
    {
        public string FilePath { get; }
        public int StartOffset { get; }
        public int EndOffset { get; }
        public string DisplayName { get; }
        public string QualifiedName { get; }
        public string Kind { get; }
        public string Signature { get; }

        public NativeSymbolTarget(string filePath, int startOffset, int endOffset, string displayName,
            string qualifiedName, string kind, string signature)
        {
            FilePath = filePath;
            StartOffset = startOffset;
            EndOffset = endOffset;
            DisplayName = displayName;
            QualifiedName = qualifiedName;
            Kind = kind;
            Signature = signature;
        }
    }

    public sealed class NativeSymbolResolution
    {
        public string Status { get; }
        public IReadOnlyList<NativeSymbolTarget> Targets { get; }
        public string Message { get; }

        public NativeSymbolResolution(string status, IReadOnlyList<NativeSymbolTarget> targets, string message = "")
        {
            Status = status;
            Targets = targets;
            Message = message;
        }
    }

    // Called under the solution read lock. Resolving never invokes an editor navigation action.
    public sealed class CppNativeSymbolResolver
    {
        // GetBases changed its collection return type between Rider 2025 and 2026.
        private static readonly MethodInfo GetClassBasesMethod = typeof(CppClassSymbol).GetMethod("GetBases", Type.EmptyTypes);
        private static readonly MethodInfo ClassBasesToArrayMethod = GetClassBasesMethod.ReturnType.GetMethod("ToArray", Type.EmptyTypes);
        private readonly ISolution mySolution;

        public CppNativeSymbolResolver(ISolution solution)
        {
            mySolution = solution;
        }

        public NativeSymbolResolution Resolve(string ownerQualifiedName, string nativeName, string kind,
            string signature, string action)
        {
            string owner = NormalizeName(ownerQualifiedName);
            string member = NormalizeName(nativeName);
            bool namespaceRequest = kind == "namespace";
            bool namespaceFunction = kind == "namespaceFunction";
            bool typeRequest = namespaceRequest || kind == "class" || kind == "struct" || kind == "enum" || kind == "type" || member.Length == 0;
            string requestedName = typeRequest
                ? (member.Length == 0 ? owner : member)
                : (member.Contains("::") || owner.Length == 0 ? member : owner + "::" + member);
            if (requestedName.Length == 0)
                return Empty("notFound");

            CppGlobalSymbolCache symbolCache = mySolution.GetComponent<CppGlobalSymbolCache>();
            ICppGlobalCache globalCache = mySolution.GetComponent<ICppGlobalCache>();
            if (!globalCache.IsCacheStarted.Value)
                return Empty("notReady", "Rider's C++ symbol index has not started.");

            string shortName = ShortName(requestedName);
            var candidates = new List<Candidate>();
            var aliasCandidates = new List<Candidate>();
            var aliasOwners = new HashSet<string>(StringComparer.Ordinal);
            if (namespaceRequest || (namespaceFunction && !member.Contains("::")))
            {
                string scriptNamespace = namespaceRequest ? requestedName : owner;
                foreach (ICppClassSymbol library in FindFunctionLibraries(symbolCache, scriptNamespace))
                {
                    string nativeOwner = NormalizeName(CppSymbolUtil.PresentSymbol(library));
                    aliasOwners.Add(nativeOwner);
                    if (namespaceRequest)
                        candidates.Add(new Candidate(library, nativeOwner, "class", ""));
                }
            }
            foreach (ICppSymbol symbol in symbolCache.SymbolNameCache.GetSymbolsByShortName(shortName).ToEnumerable())
            {
                if (!(symbol is ICppParserSymbol parserSymbol))
                    continue;
                string symbolKind = GetKind(parserSymbol);
                if (!MatchesKind(kind, symbolKind, typeRequest))
                    continue;
                string qualifiedName = NormalizeName(CppSymbolUtil.PresentSymbol(parserSymbol));
                bool directMatch = MatchesName(parserSymbol, qualifiedName, requestedName, owner, shortName, typeRequest);
                bool aliasMatch = namespaceFunction && aliasOwners.Any(alias => qualifiedName == alias + "::" + shortName);
                if (!directMatch && !aliasMatch)
                    continue;
                if (!CppSymbolUtil.IsSymbolValid(symbolCache, parserSymbol))
                    continue;
                string nativeSignature = parserSymbol is ICppDeclaratorSymbol declarator && declarator.IsFunction()
                    ? declarator.RawType.ToString()
                    : "";
                var candidate = new Candidate(parserSymbol, qualifiedName, symbolKind, nativeSignature);
                if (directMatch) candidates.Add(candidate);
                else aliasCandidates.Add(candidate);
            }

            // Out-of-class definitions omit 'static'; use their matching indexed declaration.
            var staticMembers = new HashSet<string>(aliasCandidates
                .Where(candidate => candidate.Symbol is ICppDeclaratorSymbol declaration &&
                    (declaration.DeclarationSpecifiers & CppDeclarationSpecifiers.Static) != 0)
                .Select(candidate => candidate.QualifiedName + "\n" + candidate.Signature), StringComparer.Ordinal);
            candidates.AddRange(aliasCandidates.Where(candidate => staticMembers.Contains(candidate.QualifiedName + "\n" + candidate.Signature)));

            // Unreal's legacy enum bindings expose Namespace::Type as Namespace in script.
            if (typeRequest && candidates.Count == 0 && (kind == "enum" || kind == "type"))
            {
                foreach (ICppSymbol symbol in symbolCache.SymbolNameCache.GetSymbolsByShortName("Type").ToEnumerable())
                {
                    if (!(symbol is ICppClassSymbol enumSymbol) || enumSymbol.Tag != CppClassTag.ENUM_TAG)
                        continue;
                    string qualifiedName = NormalizeName(CppSymbolUtil.PresentSymbol(enumSymbol));
                    if (qualifiedName == requestedName + "::Type" && CppSymbolUtil.IsSymbolValid(symbolCache, enumSymbol))
                        candidates.Add(new Candidate(enumSymbol, qualifiedName, "enum", ""));
                }
            }

            // Script signatures omit native pointer/reference and wrapper details. They cannot safely discard overloads.
            var selected = new List<Candidate>();
            foreach (IGrouping<string, Candidate> group in candidates.GroupBy(candidate => candidate.QualifiedName + "\n" + candidate.Signature))
            {
                bool preferDefinition = typeRequest || action == "implementation";
                List<Candidate> preferred = group.Where(candidate => CppSymbolUtil.IsDefinition(candidate.Symbol) == preferDefinition).ToList();
                selected.AddRange(preferred.Count > 0 ? preferred : group);
            }

            var targets = new List<NativeSymbolTarget>();
            var locations = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            foreach (Candidate candidate in selected)
            {
                CppFileLocation file = candidate.Symbol.ContainingFile;
                if (!file.IsValid() || file.IsUnrealGeneratedStubFile())
                    continue;
                var range = candidate.Symbol.LocateDocumentRange(mySolution);
                if (!range.IsValid())
                    continue;
                int startOffset = range.TextRange.StartOffset;
                int endOffset = Math.Min(range.Document.GetTextLength(), startOffset + ShortName(candidate.QualifiedName).Length);
                string location = file.FullPath + "\n" + startOffset;
                if (!locations.Add(location))
                    continue;
                string displayName = candidate.QualifiedName;
                if (candidate.Signature.Length != 0)
                    displayName += " " + candidate.Signature;
                targets.Add(new NativeSymbolTarget(file.FullPath, startOffset, endOffset, displayName,
                    candidate.QualifiedName, candidate.Kind, candidate.Signature));
            }

            targets.Sort((left, right) =>
            {
                int byName = StringComparer.Ordinal.Compare(left.DisplayName, right.DisplayName);
                if (byName != 0) return byName;
                int byPath = StringComparer.OrdinalIgnoreCase.Compare(left.FilePath, right.FilePath);
                return byPath != 0 ? byPath : left.StartOffset.CompareTo(right.StartOffset);
            });
            if (targets.Count == 0)
                return Empty(globalCache.IsInitialUpdateFinished.Value ? "notFound" : "notReady");
            return new NativeSymbolResolution(targets.Count == 1 ? "resolved" : "ambiguous", targets);
        }

        private static CppBasicBaseDescription<CppQualifiedName>[] GetClassBases(CppClassSymbol symbol)
        {
            object bases = GetClassBasesMethod.Invoke(symbol, null);
            return (CppBasicBaseDescription<CppQualifiedName>[])ClassBasesToArrayMethod.Invoke(bases, null);
        }

        private static IEnumerable<ICppClassSymbol> FindFunctionLibraries(CppGlobalSymbolCache cache, string scriptNamespace)
        {
            var pending = new Queue<string>();
            var visited = new HashSet<string>(StringComparer.Ordinal) { "UBlueprintFunctionLibrary" };
            pending.Enqueue("UBlueprintFunctionLibrary");
            while (pending.Count > 0)
            {
                string baseName = pending.Dequeue();
                foreach (CppClassSymbol library in cache.SymbolNameCache.GetDerivedClasses(baseName).ToEnumerable())
                {
                    string nativeName = NormalizeName(CppSymbolUtil.PresentSymbol(library));
                    // Reflected Unreal classes are global; an identically named C++ namespace type is unrelated.
                    if (nativeName.Contains("::") || !CppSymbolUtil.IsSymbolValid(cache, library))
                        continue;
                    bool hasBase = false;
                    foreach (var baseClass in GetClassBases(library))
                    {
                        string declaredBase = NormalizeName(CppQualifiedNameUtil.DropGlobalNamespace(baseClass.Entity()).ToString());
                        if (declaredBase == baseName) { hasBase = true; break; }
                    }
                    if (!hasBase) continue;
                    if (visited.Add(nativeName)) pending.Enqueue(nativeName);
                    if (GetDefaultScriptNamespace(nativeName) == scriptNamespace)
                        yield return library;
                }
            }
        }

        // Defaults in AngelscriptSettings.h; longest matching prefix and suffix win.
        private static string GetDefaultScriptNamespace(string nativeName)
        {
            string result = nativeName;
            bool removedPrefix = false;
            foreach (string prefix in new[] { "UBlueprint", "UKismet" })
            {
                if (!result.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) continue;
                result = result.Substring(prefix.Length);
                removedPrefix = true;
                break;
            }
            bool removedSuffix = false;
            foreach (string suffix in new[] { "BlueprintFunctionLibrary", "BlueprintLibrary", "FunctionLibrary", "Statics", "Library" })
            {
                if (!result.EndsWith(suffix, StringComparison.OrdinalIgnoreCase)) continue;
                result = result.Substring(0, result.Length - suffix.Length);
                removedSuffix = true;
                break;
            }
            if (!removedPrefix && removedSuffix && result.StartsWith("U", StringComparison.OrdinalIgnoreCase))
                result = result.Substring(1);
            return result;
        }
        private static bool MatchesName(ICppParserSymbol symbol, string qualifiedName, string requestedName,
            string owner, string shortName, bool typeRequest)
        {
            if (qualifiedName == requestedName)
                return true;
            if (typeRequest || !(symbol is CppEnumeratorSymbol) || owner.Length == 0)
                return false;
            if (qualifiedName == owner + "::Type::" + shortName)
                return true;
            ICppParserSymbol parent = CppSymbolUtil.GetStructuralParent(symbol);
            return parent is ICppClassSymbol enumSymbol && enumSymbol.Tag == CppClassTag.ENUM_TAG &&
                   NormalizeName(CppSymbolUtil.PresentSymbol(parent)) == owner &&
                   CppSymbolUtil.GetShortName(symbol) == shortName;
        }

        private static bool MatchesKind(string requestedKind, string symbolKind, bool typeRequest)
        {
            if (requestedKind == "namespace") return symbolKind == "namespace";
            if (typeRequest)
                return symbolKind == "class" || symbolKind == "struct" || symbolKind == "enum" || symbolKind == "type";
            if (requestedKind == "enumValue") return symbolKind == "enumValue";
            if (requestedKind == "function" || requestedKind == "namespaceFunction") return symbolKind == "function";
            if (requestedKind == "variable" || requestedKind == "property") return symbolKind == "variable";
            return symbolKind == "function" || symbolKind == "variable" || symbolKind == "enumValue";
        }

        private static string GetKind(ICppParserSymbol symbol)
        {
            if (symbol is ICppClassSymbol classSymbol)
            {
                if (classSymbol.Tag == CppClassTag.ENUM_TAG) return "enum";
                if (classSymbol.Tag == CppClassTag.STRUCT_TAG) return "struct";
                return "class";
            }
            if (symbol is ICppNamespaceSymbol) return "namespace";
            if (symbol is CppEnumeratorSymbol) return "enumValue";
            if (CppSymbolUtil.IsTypeSymbol(symbol)) return "type";
            if (symbol is ICppDeclaratorSymbol declarator)
                return declarator.IsFunction() ? "function" : "variable";
            return "";
        }

        private static string NormalizeName(string name)
        {
            return (name ?? "").Trim().TrimStart(':');
        }

        private static string ShortName(string name)
        {
            int separator = name.LastIndexOf("::", StringComparison.Ordinal);
            return separator < 0 ? name : name.Substring(separator + 2);
        }

        private static NativeSymbolResolution Empty(string status, string message = "")
        {
            return new NativeSymbolResolution(status, new NativeSymbolTarget[0], message);
        }

        private sealed class Candidate
        {
            public ICppParserSymbol Symbol { get; }
            public string QualifiedName { get; }
            public string Kind { get; }
            public string Signature { get; }

            public Candidate(ICppParserSymbol symbol, string qualifiedName, string kind, string signature)
            {
                Symbol = symbol;
                QualifiedName = qualifiedName;
                Kind = kind;
                Signature = signature;
            }
        }
    }
}

#endif
