#if RIDER
using System;
using System.Linq;
using JetBrains.Application.Parts;
using JetBrains.Application.Threading;
using JetBrains.Lifetimes;
using JetBrains.ProjectModel;
using JetBrains.Rd.Tasks;
using JetBrains.ReSharper.Feature.Services.Protocol;
using Scriptacus.RiderUnrealAngelscript.Protocol;

namespace Scriptacus.RiderUnrealAngelscript
{
    /// <summary>Owns the query endpoint for one Rider solution; never performs editor navigation.</summary>
    [SolutionComponent(Instantiation.ContainerAsyncPrimaryThread)]
    public sealed class AngelScriptNativeNavigationHost
    {
        public AngelScriptNativeNavigationHost(Lifetime lifetime, ISolution solution, IShellLocks locks)
        {
            var resolver = new CppNativeSymbolResolver(solution);
            var model = solution.GetProtocolSolution().GetAngelScriptNativeNavigationModel();
            model.ResolveNativeSymbol.SetAsync((requestLifetime, request) =>
                locks.ExecuteOrQueueReadLockAsync(requestLifetime, "AngelScript native symbol lookup", () =>
                {
                    if (lifetime.IsNotAlive || requestLifetime.IsNotAlive)
                        throw new OperationCanceledException();

                    try
                    {
                        var result = resolver.Resolve(request.Owner, request.NativeName, request.Kind,
                            request.Signature, request.Action);
                        return new NativeSymbolResponse(result.Status, result.Message,
                            result.Targets.Select(target => new Protocol.NativeSymbolTarget(
                                target.FilePath, target.StartOffset, target.EndOffset, target.DisplayName,
                                target.QualifiedName, target.Kind, target.Signature)).ToArray());
                    }
                    catch (OperationCanceledException)
                    {
                        throw;
                    }
                    catch (Exception exception)
                    {
                        return new NativeSymbolResponse("error", exception.Message,
                            Array.Empty<Protocol.NativeSymbolTarget>());
                    }
                }));
        }
    }
}
#endif
