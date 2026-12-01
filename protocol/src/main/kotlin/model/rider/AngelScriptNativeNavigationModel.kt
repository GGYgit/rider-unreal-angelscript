package model.rider

import com.jetbrains.rd.generator.nova.*
import com.jetbrains.rd.generator.nova.PredefinedType.*
import com.jetbrains.rd.generator.nova.csharp.CSharp50Generator
import com.jetbrains.rd.generator.nova.kotlin.Kotlin11Generator
import com.jetbrains.rider.model.nova.ide.SolutionModel

/** Solution-scoped, side-effect-free C++ symbol lookup. Both sides are generated from this contract. */
@Suppress("unused")
object AngelScriptNativeNavigationModel : Ext(SolutionModel.Solution) {
    val NativeSymbolRequest = structdef {
        field("kind", string)
        field("owner", string)
        field("nativeName", string)
        field("scriptName", string)
        field("signature", string)
        field("sourcePath", string)
        field("action", string)
    }

    val NativeSymbolTarget = structdef {
        field("path", string)
        field("offset", int)
        field("endOffset", int)
        field("displayName", string)
        field("qualifiedName", string)
        field("kind", string)
        field("signature", string)
    }

    val NativeSymbolResponse = structdef {
        // resolved, ambiguous, notFound, notReady, unavailable or error.
        field("status", string)
        field("message", string)
        field("targets", array(NativeSymbolTarget))
    }

    init {
        setting(Kotlin11Generator.Namespace, "com.scriptacus.riderunrealangelscript.protocol")
        setting(CSharp50Generator.Namespace, "Scriptacus.RiderUnrealAngelscript.Protocol")
        call("resolveNativeSymbol", NativeSymbolRequest, NativeSymbolResponse).async
    }
}
